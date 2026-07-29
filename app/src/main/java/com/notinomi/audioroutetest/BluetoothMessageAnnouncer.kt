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
import java.util.concurrent.ConcurrentHashMap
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val queue = Channel<NotificationMessage>(capacity = QUEUE_CAPACITY)
    private val cancelledNotificationKeys = ConcurrentHashMap.newKeySet<String>()
    private val ttsReady = CompletableDeferred<Boolean>()

    @Volatile
    private var textToSpeech: TextToSpeech? = null

    @Volatile
    private var currentUtterance: CompletableDeferred<Boolean>? = null

    @Volatile
    private var currentUtteranceId: String? = null

    @Volatile
    private var currentNotificationKey: String? = null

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
            for (message in queue) {
                AppAudioSession.mutex.withLock {
                    announce(message)
                }
            }
        }
    }

    override fun enqueue(message: NotificationMessage): Boolean {
        val result = queue.trySend(message)
        log.add(
            "BROADCAST",
            "MESSAGE_QUEUED accepted=${result.isSuccess} package=${message.packageName} " +
                "redacted=${message.redacted} queueCapacity=$QUEUE_CAPACITY",
        )
        return result.isSuccess
    }

    override fun cancel(notificationKey: String) {
        if (cancelledNotificationKeys.size >= MAX_CANCELLED_KEYS) {
            cancelledNotificationKeys.clear()
        }
        cancelledNotificationKeys += notificationKey
        if (notificationKey == currentNotificationKey) textToSpeech?.stop()
    }

    fun close() {
        queue.close()
        scope.cancel()
        currentUtterance?.complete(false)
        runCatching { textToSpeech?.stop() }
        runCatching { textToSpeech?.shutdown() }
        textToSpeech = null
        cleanupActiveAudioRoute()
        cancelledNotificationKeys.clear()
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

    private suspend fun announce(message: NotificationMessage) {
        val isSample = message.packageName == appContext.packageName
        if (!isSample && System.currentTimeMillis() - message.postedAtMillis > MAX_MESSAGE_AGE_MS) {
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=message_too_old")
            return
        }
        val snapshot = preferences.snapshot()
        if (!isSample && !snapshot.allows(message.packageName)) {
            log.add(
                "BROADCAST",
                "MESSAGE_SKIPPED reason=no_longer_allowed package=${message.packageName}",
            )
            return
        }
        if (message.notificationKey in cancelledNotificationKeys) {
            cancelledNotificationKeys.remove(message.notificationKey)
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=notification_removed")
            return
        }
        if (
            !isSample &&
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
        if (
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

        val device = selectBluetoothCommunicationDevice()
        if (device == null) {
            log.add("BROADCAST", "MESSAGE_SKIPPED reason=no_bluetooth_communication_device")
            return
        }

        val previousMode = audioManager.mode
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(VOICE_ATTRIBUTES)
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
                "ROUTE_CONFIRMED ${DeviceSnapshot.run { device.description() }}",
            )

            currentNotificationKey = message.notificationKey
            val spoken = speak(message.speechText)
            check(spoken) { "TTS utterance failed" }
            AppRuntime.setRecentMessage(message, appName(message.packageName))
            log.add(
                "BROADCAST",
                "MESSAGE_COMPLETED package=${message.packageName} " +
                    "elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
            )
            delay(POST_SPEECH_HOLD_MS)
        } catch (throwable: Throwable) {
            log.exception("BROADCAST", "MESSAGE_FAILED package=${message.packageName}", throwable)
        } finally {
            runCatching { textToSpeech?.stop() }
            currentNotificationKey = null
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
        const val MAX_CANCELLED_KEYS = 256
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
    }
}
