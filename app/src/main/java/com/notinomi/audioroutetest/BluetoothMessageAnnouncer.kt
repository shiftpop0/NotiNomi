package com.notinomi.audioroutetest

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Serializes dynamic notification speech over the same SCO route proven by Test 4.
 *
 * Message text is never written to the diagnostic log. The persisted "recent message" is only
 * used by the local UI and can be removed later without changing the announcement pipeline.
 */
class BluetoothMessageAnnouncer(
    context: Context,
    private val log: TestLog,
    private val onEngineStateChanged: (MessageBroadcastManager.EngineState) -> Unit,
) : MessageBroadcastCoordinator {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val keyguardManager = appContext.getSystemService(KeyguardManager::class.java)
    private val preferences = NotificationPreferences(appContext)
    private val summarizer = DeepSeekSummarizer(appContext, log)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val queue = Channel<AnnouncementBatch>(capacity = QUEUE_CAPACITY)
    private val cancellationTracker = NotificationCancellationTracker()
    private val ttsReady = CompletableDeferred<Boolean>()
    private val accumulator = MessageBatchAccumulator(
        scope = scope,
        timingProvider = {
            val snapshot = preferences.snapshot()
            MessageBatchAccumulator.Timing(
                quietWaitMillis = snapshot.quietWaitMillis,
                maxWaitMillis = snapshot.maxWaitMillis,
            )
        },
        onBatchReady = { batch ->
            val result = queue.trySend(batch)
            if (result.isFailure) {
                scope.launch {
                    runCatching { queue.send(batch) }
                        .onSuccess {
                            log.add(
                                "BROADCAST",
                                "MESSAGE_BATCH_BACKPRESSURE_RESOLVED messageCount=${batch.messages.size}",
                            )
                        }
                }
            }
            log.add(
                "BROADCAST",
                "MESSAGE_BATCH_SEALED accepted=${result.isSuccess} " +
                    "messageCount=${batch.messages.size} reason=${batch.sealedReason} " +
                    "queueCapacity=$QUEUE_CAPACITY",
            )
        },
    )

    @Volatile
    private var textToSpeech: TextToSpeech? = null

    @Volatile
    private var currentUtterance: CompletableDeferred<Boolean>? = null

    @Volatile
    private var currentUtteranceId: String? = null

    @Volatile
    private var currentNotificationInstances: List<NotificationMessage> = emptyList()

    @Volatile
    private var activeDeviceId: Int? = null

    @Volatile
    private var activePreviousMode: Int? = null

    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    init {
        runCatching { initializeTts() }
            .onFailure {
                onEngineStateChanged(MessageBroadcastManager.EngineState.UNAVAILABLE)
                if (!ttsReady.isCompleted) ttsReady.complete(false)
                log.exception("BROADCAST", "TTS_INITIALIZATION_FAILED", it)
            }
        scope.launch {
            val pending = mutableListOf<AnnouncementBatch>()
            var preferredGroup: String? = null
            var preferredStreak = 0
            while (true) {
                if (pending.isEmpty()) {
                    val next = queue.receiveCatching().getOrNull() ?: break
                    pending += next
                }
                while (true) {
                    val ready = queue.tryReceive().getOrNull() ?: break
                    pending += ready
                }
                val hasOtherGroup = pending.any { it.groupKey != preferredGroup }
                val preferredIndex = pending.indexOfFirst { it.groupKey == preferredGroup }
                val selectedIndex = if (
                    preferredIndex >= 0 &&
                    (!hasOtherGroup || preferredStreak < MAX_PREFERRED_GROUP_BATCHES)
                ) {
                    preferredIndex
                } else {
                    pending.indexOfFirst { it.groupKey != preferredGroup }
                        .takeIf { it >= 0 }
                        ?: 0
                }
                val batch = pending.removeAt(selectedIndex)
                if (batch.groupKey == preferredGroup) {
                    preferredStreak += 1
                } else {
                    preferredGroup = batch.groupKey
                    preferredStreak = 1
                }
                AppAudioSession.mutex.withLock {
                    announce(batch)
                }
            }
        }
    }

    override fun enqueue(message: NotificationMessage): Boolean {
        val isSample = message.packageName == appContext.packageName
        if (!isSample && System.currentTimeMillis() - message.postedAtMillis > MAX_MESSAGE_AGE_MS) {
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=message_too_old_at_ingress")
            return false
        }
        accumulator.submit(message)
        log.add(
            "BROADCAST",
            "MESSAGE_QUEUED accepted=true package=${message.packageName} " +
                "redacted=${message.redacted} queueCapacity=$QUEUE_CAPACITY",
        )
        return true
    }

    override fun cancel(notificationKey: String, postedAtMillis: Long) {
        cancellationTracker.markRemoved(notificationKey, postedAtMillis)
        if (
            currentNotificationInstances.any {
                it.notificationKey == notificationKey &&
                    it.postedAtMillis <= postedAtMillis
            }
        ) {
            textToSpeech?.stop()
        }
        log.add(
            "BROADCAST",
            "NOTIFICATION_CANCELLED postAgeMs=" +
                "${(System.currentTimeMillis() - postedAtMillis).coerceAtLeast(0L)} " +
                "trackedKeys=${cancellationTracker.size()}",
        )
    }

    fun close() {
        accumulator.close()
        queue.close()
        scope.cancel()
        currentUtterance?.complete(false)
        runCatching { textToSpeech?.stop() }
        runCatching { textToSpeech?.shutdown() }
        textToSpeech = null
        cleanupActiveAudioRoute()
        cancellationTracker.clear()
        log.add("BROADCAST", "ANNOUNCER_CLOSED")
    }

    private fun initializeTts() {
        onEngineStateChanged(MessageBroadcastManager.EngineState.INITIALIZING)
        textToSpeech = TextToSpeech(appContext) { status ->
            val engine = textToSpeech
            val languageResult = if (status == TextToSpeech.SUCCESS && engine != null) {
                engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
            } else {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            val ready = status == TextToSpeech.SUCCESS &&
                languageResult != TextToSpeech.LANG_MISSING_DATA &&
                languageResult != TextToSpeech.LANG_NOT_SUPPORTED
            if (ready) {
                engine?.setSpeechRate(0.96f)
                engine?.setPitch(1.04f)
                engine?.setAudioAttributes(VOICE_ATTRIBUTES)
                engine?.setOnUtteranceProgressListener(utteranceListener)
                onEngineStateChanged(MessageBroadcastManager.EngineState.READY)
                log.add(
                    "BROADCAST",
                    "TTS_READY language=${engine?.voice?.locale?.toLanguageTag().orEmpty()}",
                )
            } else {
                onEngineStateChanged(MessageBroadcastManager.EngineState.UNAVAILABLE)
                log.add(
                    "BROADCAST",
                    "TTS_UNAVAILABLE initStatus=$status languageResult=$languageResult",
                )
            }
            if (!ttsReady.isCompleted) ttsReady.complete(ready)
        }
    }

    private suspend fun announce(batch: AnnouncementBatch) {
        val snapshot = preferences.snapshot()
        val rawMessages = batch.messages.filter { message ->
            val isSample = message.packageName == appContext.packageName
            val allowed = isSample || snapshot.allows(message.packageName)
            val notCancelled = !cancellationTracker.isRemoved(message)
            allowed && notCancelled
        }
        if (rawMessages.isEmpty()) {
            log.add(
                "BROADCAST",
                "MESSAGE_SKIPPED reason=batch_empty_after_policy " +
                    "inputCount=${batch.messages.size} " +
                    "cancelledCount=${batch.messages.count(cancellationTracker::isRemoved)}",
            )
            return
        }
        val messages = rawMessages.map { message ->
            if (message.packageName == appContext.packageName) {
                message
            } else {
                AnnouncementPrivacyPolicy.apply(
                    message = message,
                    snapshot = snapshot,
                    appName = appName(message.packageName),
                )
            }
        }
        val message = messages.last()
        if (
            message.packageName != appContext.packageName &&
            keyguardManager.isDeviceLocked &&
            snapshot.lockScreenPolicy == NotificationPreferences.LockScreenPolicy.SKIP
        ) {
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=device_locked")
            return
        }
        val ready = runCatching { withTimeout(TTS_INIT_TIMEOUT_MS) { ttsReady.await() } }
            .getOrDefault(false)
        if (!ready) {
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=tts_unavailable")
            return
        }
        val outputMode = snapshot.outputMode
        if (
            outputMode == NotificationPreferences.OutputMode.CAR &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=bluetooth_permission_missing")
            return
        }
        if (audioManager.mode != AudioManager.MODE_NORMAL) {
            log.add(
                "BROADCAST",
                "MESSAGE_SKIPPED reason=audio_session_active mode=${audioManager.mode}",
            )
            return
        }
        val localSpeech = AnnouncementPrivacyPolicy.countOnlySpeech(
            messages = messages,
            appName = appName(message.packageName),
        )
        val speechText = localSpeech ?: summarizer.summarizeOrFallback(
            messages = messages,
            fallback = buildBatchSpeechText(messages),
        )
        if (messages.any(cancellationTracker::isRemoved)) {
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=notification_removed_during_prepare")
            return
        }

        val device = if (outputMode == NotificationPreferences.OutputMode.CAR) {
            selectBluetoothCommunicationDevice()
        } else {
            selectPhoneSpeaker()
        }
        if (device == null) {
            log.add(
                "BROADCAST",
                "MESSAGE_SKIPPED reason=no_output_device mode=${outputMode.name}",
            )
            return
        }

        val routeAttributes = if (outputMode == NotificationPreferences.OutputMode.CAR) {
            VOICE_ATTRIBUTES
        } else {
            PHONE_ATTRIBUTES
        }
        textToSpeech?.setAudioAttributes(routeAttributes)
        val previousMode = audioManager.mode
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(routeAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                log.add("BROADCAST", "AUDIO_FOCUS_CHANGED value=$change")
                if (change < 0) textToSpeech?.stop()
            }
            .build()
        var routeRequested = false
        val startedAt = SystemClock.elapsedRealtime()
        try {
            val focusResult = audioManager.requestAudioFocus(focusRequest)
            check(focusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                "Audio focus request failed: $focusResult"
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            routeRequested = audioManager.setCommunicationDevice(device)
            check(routeRequested) { "setCommunicationDevice returned false" }
            activePreviousMode = previousMode
            activeDeviceId = device.id
            activeFocusRequest = focusRequest
            withTimeout(ROUTE_TIMEOUT_MS) {
                while (audioManager.communicationDevice?.id != device.id) delay(50L)
            }
            log.add(
                "BROADCAST",
                "ROUTE_CONFIRMED mode=${outputMode.name} " +
                    DeviceSnapshot.run { device.description() },
            )

            currentNotificationInstances = messages
            if (messages.any(cancellationTracker::isRemoved)) {
                log.add("BROADCAST", "MESSAGE_SKIPPED reason=notification_removed_before_speech")
                return
            }
            val spoken = speak(speechText)
            if (!spoken && messages.any(cancellationTracker::isRemoved)) {
                log.add("BROADCAST", "MESSAGE_SKIPPED reason=notification_removed_during_speech")
                return
            }
            check(spoken) { "TTS utterance failed" }
            val recentMessage = if (
                snapshot.privacyModeEnabled &&
                message.packageName != appContext.packageName
            ) {
                message.copy(
                    sender = null,
                    conversation = null,
                    content = speechText,
                    speechText = speechText,
                )
            } else {
                message
            }
            AppRuntime.setRecentMessage(recentMessage, appName(message.packageName))
            log.add(
                "BROADCAST",
                "MESSAGE_COMPLETED package=${message.packageName} messageCount=${messages.size} " +
                    "elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
            )
            delay(POST_SPEECH_HOLD_MS)
        } catch (throwable: Throwable) {
            log.exception("BROADCAST", "MESSAGE_FAILED package=${message.packageName}", throwable)
        } finally {
            runCatching { textToSpeech?.stop() }
            currentNotificationInstances = emptyList()
            currentUtteranceId = null
            currentUtterance = null
            if (routeRequested && audioManager.communicationDevice?.id == device.id) {
                runCatching { audioManager.clearCommunicationDevice() }
                    .onSuccess { log.add("BROADCAST", "COMMUNICATION_DEVICE_CLEARED") }
                    .onFailure { log.exception("BROADCAST", "ROUTE_CLEAR_FAILED", it) }
            }
            if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION) {
                runCatching { audioManager.mode = previousMode }
                    .onFailure { log.exception("BROADCAST", "MODE_RESTORE_FAILED", it) }
            }
            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
                .onFailure { log.exception("BROADCAST", "FOCUS_ABANDON_FAILED", it) }
            activeDeviceId = null
            activePreviousMode = null
            activeFocusRequest = null
        }
    }

    private suspend fun speak(text: String): Boolean {
        val engine = textToSpeech ?: return false
        val utteranceId = UUID.randomUUID().toString()
        val completion = CompletableDeferred<Boolean>()
        currentUtteranceId = utteranceId
        currentUtterance = completion
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result != TextToSpeech.SUCCESS) return false
        return withTimeout(SPEECH_TIMEOUT_MS) { completion.await() }
    }

    private fun selectBluetoothCommunicationDevice(): AudioDeviceInfo? =
        runCatching {
            val devices = audioManager.availableCommunicationDevices.filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            val selectedName = preferences.snapshot().targetDeviceName
            if (selectedName != null) {
                devices.firstOrNull { it.productName?.toString() == selectedName }
            } else {
                devices.singleOrNull()
            }
        }.onFailure {
            log.exception("BROADCAST", "DEVICE_ENUMERATION_FAILED", it)
        }.getOrNull()

    private fun selectPhoneSpeaker(): AudioDeviceInfo? =
        runCatching {
            audioManager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
        }.onFailure {
            log.exception("BROADCAST", "PHONE_SPEAKER_ENUMERATION_FAILED", it)
        }.getOrNull()

    private fun buildBatchSpeechText(messages: List<NotificationMessage>): String {
        if (messages.size == 1) return messages.single().speechText
        val conversation = messages.mapNotNull { it.conversation }.distinct().singleOrNull()
        val sender = messages.mapNotNull { it.sender }.distinct().singleOrNull()
        val contents = messages.joinToString("。") {
            NotificationMessageParser.contentForSpeech(it.content)
        }
        return when {
            sender != null && conversation != null ->
                "$conversation，$sender 连续发来 ${messages.size} 条消息：$contents"

            sender != null ->
                "$sender 连续发来 ${messages.size} 条消息：$contents"

            conversation != null ->
                "$conversation 有 ${messages.size} 条新消息。" +
                    messages.joinToString("。") {
                        listOfNotNull(
                            it.sender?.let { name -> "$name 说" },
                            NotificationMessageParser.contentForSpeech(it.content),
                        ).joinToString("，")
                    }

            else -> messages.joinToString("。") { it.speechText }
        }
    }

    private fun cleanupActiveAudioRoute() {
        val deviceId = activeDeviceId
        if (deviceId != null && audioManager.communicationDevice?.id == deviceId) {
            runCatching { audioManager.clearCommunicationDevice() }
        }
        val previousMode = activePreviousMode
        if (
            previousMode != null &&
            audioManager.mode == AudioManager.MODE_IN_COMMUNICATION
        ) {
            runCatching { audioManager.mode = previousMode }
        }
        activeFocusRequest?.let { request ->
            runCatching { audioManager.abandonAudioFocusRequest(request) }
        }
        activeDeviceId = null
        activePreviousMode = null
        activeFocusRequest = null
    }

    private fun appName(packageName: String): String =
        runCatching {
            val applicationInfo = appContext.packageManager.getApplicationInfo(packageName, 0)
            appContext.packageManager.getApplicationLabel(applicationInfo).toString()
        }.getOrDefault(
            if (packageName == NotificationPreferences.WECHAT_PACKAGE) "微信" else "应用",
        )

    private val utteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            if (utteranceId == currentUtteranceId) {
                log.add("BROADCAST", "TTS_STARTED")
            }
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId == currentUtteranceId) currentUtterance?.complete(true)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            onError(utteranceId, TextToSpeech.ERROR)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (utteranceId == currentUtteranceId) {
                log.add("BROADCAST", "TTS_ERROR code=$errorCode")
                currentUtterance?.complete(false)
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            if (utteranceId == currentUtteranceId) currentUtterance?.complete(false)
        }
    }

    private companion object {
        const val QUEUE_CAPACITY = 20
        const val MAX_PREFERRED_GROUP_BATCHES = 2
        const val TTS_INIT_TIMEOUT_MS = 8_000L
        const val ROUTE_TIMEOUT_MS = 8_000L
        const val SPEECH_TIMEOUT_MS = 45_000L
        const val POST_SPEECH_HOLD_MS = 350L
        const val MAX_MESSAGE_AGE_MS = 60_000L
        val VOICE_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setLegacyStreamType(AudioManager.STREAM_VOICE_CALL)
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val PHONE_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setLegacyStreamType(AudioManager.STREAM_VOICE_CALL)
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
