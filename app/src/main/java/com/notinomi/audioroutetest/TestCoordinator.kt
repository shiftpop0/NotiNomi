package com.notinomi.audioroutetest

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.UUID

class TestCoordinator(
    context: Context,
    val log: TestLog,
) {
    enum class State(val label: String) {
        IDLE("空闲"),
        PREPARING("准备中"),
        REQUESTING_ROUTE("请求路由"),
        WAITING_ROUTE("等待车机"),
        PLAYING("播放中"),
        RECORDING("接收麦克风"),
        CLEANING("清理中"),
        FAILED("失败"),
    }

    enum class TestKind(val number: Int) {
        MEDIA(1),
        COMMUNICATION(2),
        DUCK(3),
        DIRECT_DUPLEX(4),
        TELECOM_DUPLEX(5),
    }

    enum class DuckProfile(
        val label: String,
        val audioProfile: TestAudioPlayer.Profile,
    ) {
        MEDIA(
            "普通媒体",
            TestAudioPlayer.Profile.MEDIA,
        ),
        NAVIGATION(
            "导航提示",
            TestAudioPlayer.Profile.NAVIGATION_DUCK,
        ),
        ASSISTANT(
            "语音助手",
            TestAudioPlayer.Profile.ASSISTANT_DUCK,
        ),
        NOTIFICATION(
            "通知事件",
            TestAudioPlayer.Profile.NOTIFICATION_DUCK,
        ),
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runMutex = Mutex()
    private val cleanupMutex = Mutex()
    private val player = TestAudioPlayer(appContext, audioManager, log)
    private val communication = CommunicationAudioController(appContext, audioManager, log)
    private val capture = AudioCaptureController(appContext, audioManager, log)
    private val telecom = TelecomTestController(appContext, log) { reason ->
        forceCleanup(reason)
    }
    private val _state = MutableStateFlow(State.IDLE)
    private var runningJob: Job? = null
    private var activeTag = "SYSTEM"
    private val stopCallback: (String) -> Unit = { reason -> forceCleanup(reason) }

    val state: StateFlow<State> = _state.asStateFlow()
    val captureState: StateFlow<CaptureUiState> = capture.state

    init {
        StopTestRegistry.register(stopCallback)
        log.add("SYSTEM", "APP_STARTED defensiveCleanup=true")
        scope.launch { communication.cleanup("SYSTEM") }
        TestCallForegroundService.stop(appContext)
        log.add("SYSTEM", DeviceSnapshot.environmentText(audioManager).replace("\n", " | "))
    }

    fun environmentText(): String = DeviceSnapshot.environmentText(audioManager)

    fun start(
        kind: TestKind,
        selectedDevice: AudioDeviceInfo?,
        rtiEnabled: Boolean,
        duckProfile: DuckProfile = DuckProfile.NAVIGATION,
    ): Boolean {
        if (runningJob?.isActive == true || state.value != State.IDLE) {
            log.add("SYSTEM", "START_REJECTED reason=test_already_running")
            return false
        }
        runningJob = scope.launch {
            runMutex.withLock {
                AppAudioSession.mutex.withLock {
                    execute(kind, selectedDevice, rtiEnabled, duckProfile)
                }
            }
        }
        return true
    }

    fun forceCleanup(reason: String) {
        val tag = activeTag
        log.add(tag, "FORCE_CLEANUP_REQUESTED reason=$reason")
        player.stop(tag)
        capture.stop(tag)
        capture.stopPlayback(tag)
        val job = runningJob
        scope.launch {
            if (job != null && job !== coroutineContext[Job]) {
                job.cancelAndJoin()
            } else {
                cleanup(tag)
            }
        }
    }

    fun close() {
        player.stop(activeTag)
        capture.stop(activeTag)
        capture.stopPlayback(activeTag)
        val job = runningJob
        scope.launch {
            if (job != null) {
                job.cancelAndJoin()
            } else {
                cleanup(activeTag)
            }
            StopTestRegistry.clear(stopCallback)
            telecom.close()
            scope.cancel()
        }
    }

    private suspend fun execute(
        kind: TestKind,
        selectedDevice: AudioDeviceInfo?,
        rtiEnabled: Boolean,
        duckProfile: DuckProfile,
    ) {
        val sessionId = UUID.randomUUID().toString().substring(0, 8)
        val tag = "TEST-${kind.number}:$sessionId"
        activeTag = tag
        _state.value = State.PREPARING
        capture.stopPlayback(tag)
        log.add(
            tag,
            "SESSION_START rti=$rtiEnabled kind=$kind duckProfile=${duckProfile.name}",
        )
        DeviceSnapshot.log(audioManager, log, tag)

        try {
            withTimeout(TEST_TIMEOUT_MS) {
                when (kind) {
                    TestKind.MEDIA -> runMedia(tag)
                    TestKind.COMMUNICATION -> runCommunication(selectedDevice, tag)
                    TestKind.DUCK -> runDuck(duckProfile, tag)
                    TestKind.DIRECT_DUPLEX -> runDirectDuplex(selectedDevice, tag)
                    TestKind.TELECOM_DUPLEX -> runTelecomDuplex(tag)
                }
            }
            log.add(tag, "SESSION_SUCCESS")
        } catch (cancelled: CancellationException) {
            log.add(tag, "SESSION_CANCELLED reason=${cancelled.message.orEmpty()}")
            throw cancelled
        } catch (throwable: Throwable) {
            _state.value = State.FAILED
            log.exception(tag, "SESSION_FAILED", throwable)
            delay(600L)
        } finally {
            withContext(NonCancellable) { cleanup(tag) }
            log.add(tag, "SESSION_END")
            activeTag = "SYSTEM"
            runningJob = null
        }
    }

    private suspend fun runMedia(tag: String) {
        _state.value = State.REQUESTING_ROUTE
        check(player.requestFocus(TestAudioPlayer.Profile.MEDIA, tag)) {
            "无法取得短暂媒体音频焦点"
        }
        _state.value = State.WAITING_ROUTE
        log.add(tag, "MEDIA_ROUTE no mode/device changes; waiting=300ms")
        delay(300L)
        _state.value = State.PLAYING
        player.play(TestAudioPlayer.Profile.MEDIA, tag)
        delay(POST_PLAY_DELAY_MS)
    }

    private suspend fun runCommunication(device: AudioDeviceInfo?, tag: String) {
        val selected = requireNotNull(device) { "无可用蓝牙通信端点" }
        check(
            audioManager.mode != AudioManager.MODE_IN_CALL &&
                audioManager.mode != AudioManager.MODE_IN_COMMUNICATION,
        ) { "系统当前处于真实或应用通话模式，请先结束通话" }
        _state.value = State.REQUESTING_ROUTE
        check(player.requestFocus(TestAudioPlayer.Profile.VOICE_COMMUNICATION, tag)) {
            "无法取得通信音频焦点"
        }
        _state.value = State.WAITING_ROUTE
        communication.request(selected, tag)
        _state.value = State.PLAYING
        player.play(TestAudioPlayer.Profile.VOICE_COMMUNICATION, tag)
        delay(POST_PLAY_DELAY_MS)
    }

    private suspend fun runDuck(profile: DuckProfile, tag: String) {
        _state.value = State.REQUESTING_ROUTE
        check(player.requestFocus(profile.audioProfile, tag)) {
            "无法取得 MAY_DUCK 音频焦点"
        }
        log.add(
            tag,
            "DUCK_EXPERIMENT profile=${profile.name} usage=${profile.audioProfile}",
        )
        _state.value = State.WAITING_ROUTE
        delay(300L)
        _state.value = State.PLAYING
        player.play(profile.audioProfile, tag)
        delay(POST_PLAY_DELAY_MS)
    }

    private suspend fun runDirectDuplex(device: AudioDeviceInfo?, tag: String) {
        val selected = requireNotNull(device) { "无可用蓝牙通信端点" }
        check(
            audioManager.mode != AudioManager.MODE_IN_CALL &&
                audioManager.mode != AudioManager.MODE_IN_COMMUNICATION,
        ) { "系统当前处于真实或应用通话模式，请先结束通话" }
        _state.value = State.REQUESTING_ROUTE
        check(player.requestFocus(TestAudioPlayer.Profile.VOICE_COMMUNICATION, tag)) {
            "无法取得通信音频焦点"
        }
        _state.value = State.WAITING_ROUTE
        communication.request(selected, tag)
        val preferredInput = capture.findBluetoothInput(selected, tag)
        check(preferredInput != null) { "未发现车机蓝牙麦克风输入端点" }
        runDuplexCapture(preferredInput, tag)
    }

    private suspend fun runTelecomDuplex(tag: String) {
        check(
            audioManager.mode != AudioManager.MODE_IN_CALL &&
                audioManager.mode != AudioManager.MODE_IN_COMMUNICATION,
        ) { "系统当前处于真实或应用通话模式，请先结束通话" }
        _state.value = State.REQUESTING_ROUTE
        _state.value = State.WAITING_ROUTE
        telecom.startAndRouteBluetooth(tag)
        runDuplexCapture(preferredInput = null, tag = tag)
    }

    private suspend fun runDuplexCapture(
        preferredInput: AudioDeviceInfo?,
        tag: String,
    ) = coroutineScope {
        val started = CompletableDeferred<Unit>()
        val captureDeferred = async {
            capture.capture(
                preferredInput = preferredInput,
                durationMs = CAPTURE_DURATION_MS,
                started = started,
                tag = tag,
            )
        }
        withTimeout(CAPTURE_START_TIMEOUT_MS) { started.await() }
        delay(CAPTURE_ROUTE_SETTLE_MS)
        _state.value = State.PLAYING
        player.play(TestAudioPlayer.Profile.VOICE_COMMUNICATION, tag)
        _state.value = State.RECORDING
        val result = captureDeferred.await()
        check(result.bytesCaptured > 0L) { "没有采集到 PCM 数据" }
        check(result.bluetoothConfirmed) {
            "实际麦克风输入不是蓝牙通信设备，请查看录音路由日志"
        }
        delay(POST_PLAY_DELAY_MS)
    }

    private suspend fun cleanup(tag: String) {
        cleanupMutex.withLock {
            _state.value = State.CLEANING
            log.add(tag, "CLEANUP_BEGIN")
            player.stop(tag)
            capture.stop(tag)
            capture.stopPlayback(tag)
            runCatching { telecom.cleanup(tag) }
                .onFailure { log.exception(tag, "TELECOM_CLEANUP_FAILED", it) }
            try {
                communication.cleanup(tag)
            } catch (throwable: Throwable) {
                log.exception(tag, "COMMUNICATION_CLEANUP_FAILED", throwable)
            }
            player.abandonFocus(tag)
            DeviceSnapshot.log(audioManager, log, tag)
            _state.value = State.IDLE
            log.add(tag, "CLEANUP_COMPLETE state=IDLE")
        }
    }

    fun playLastCapture(): Boolean {
        if (state.value != State.IDLE) return false
        return capture.playLastCapture("SYSTEM")
    }

    fun deleteLastCapture(): Boolean {
        if (state.value != State.IDLE) return false
        return capture.deleteLastCapture("SYSTEM")
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 20_000L
        const val POST_PLAY_DELAY_MS = 500L
        const val CAPTURE_DURATION_MS = 10_000L
        const val CAPTURE_START_TIMEOUT_MS = 3_000L
        const val CAPTURE_ROUTE_SETTLE_MS = 350L
    }
}
