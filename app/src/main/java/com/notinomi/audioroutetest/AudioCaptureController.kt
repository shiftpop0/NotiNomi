package com.notinomi.audioroutetest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.log10

data class CaptureUiState(
    val recording: Boolean = false,
    val levelDb: Float = MIN_LEVEL_DB,
    val bytesCaptured: Long = 0L,
    val preferredInput: String = "未选择",
    val actualInput: String = "未路由",
    val bluetoothConfirmed: Boolean = false,
    val inputActivityDetected: Boolean = false,
    val hasRecording: Boolean = false,
    val status: String = "未录音",
) {
    companion object {
        const val MIN_LEVEL_DB = -90f
    }
}

data class CaptureResult(
    val file: File,
    val bytesCaptured: Long,
    val actualInput: AudioDeviceInfo?,
    val bluetoothConfirmed: Boolean,
    val inputActivityDetected: Boolean,
)

class AudioCaptureController(
    context: Context,
    private val audioManager: AudioManager,
    private val log: TestLog,
) {
    private val appContext = context.applicationContext
    private val captureDirectory = File(appContext.cacheDir, "notinomi_recordings")
    private val stopRequested = AtomicBoolean(false)
    private val _state = MutableStateFlow(CaptureUiState())

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var playback: MediaPlayer? = null

    @Volatile
    private var lastCapture: File? = null

    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    fun findBluetoothInput(selectedOutput: AudioDeviceInfo?, tag: String): AudioDeviceInfo? {
        val inputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()
        }.getOrElse {
            log.exception(tag, "INPUT_DEVICE_ENUMERATION_FAILED", it)
            emptyList()
        }
        inputs.forEach {
            log.add(tag, "AVAILABLE_INPUT_DEVICE ${DeviceSnapshot.run { it.description() }}")
        }
        val bluetoothInputs = inputs.filter { it.isBluetoothCommunicationDevice() && it.isSource }
        val outputName = selectedOutput?.productName?.toString()
        return bluetoothInputs.firstOrNull {
            outputName != null && it.productName?.toString() == outputName
        } ?: bluetoothInputs.firstOrNull()
    }

    suspend fun capture(
        preferredInput: AudioDeviceInfo?,
        durationMs: Long,
        started: CompletableDeferred<Unit>,
        tag: String,
    ): CaptureResult = withContext(Dispatchers.IO) {
        stop(tag)
        stopRequested.set(false)
        captureDirectory.mkdirs()
        val output = File(captureDirectory, LAST_CAPTURE_FILE)
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0) { "AudioRecord 不支持 16 kHz 单声道 PCM" }
        check(
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED,
        ) { "缺少麦克风权限，无法开始双向通信录音" }
        val bufferBytes = maxOf(minBuffer * 2, SAMPLE_RATE / 2)
        val record = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(bufferBytes)
            .setPrivacySensitive(true)
            .build()
        check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord 初始化失败" }
        audioRecord = record

        val preferredDescription = preferredInput?.let {
            DeviceSnapshot.run { it.description() }
        } ?: "system_default"
        val preferredAccepted = preferredInput?.let(record::setPreferredDevice)
        log.add(
            tag,
            "PREFERRED_INPUT_DEVICE device=$preferredDescription accepted=${preferredAccepted ?: "not_requested"}",
        )
        _state.value = CaptureUiState(
            recording = true,
            preferredInput = preferredDescription,
            status = "正在等待麦克风输入",
        )

        var bytesCaptured = 0L
        var actualInput: AudioDeviceInfo? = null
        var bluetoothConfirmed = false
        var inputActivityDetected = false
        val shorts = ShortArray(bufferBytes / 2)
        val byteBuffer = ByteBuffer.allocate(bufferBytes).order(ByteOrder.LITTLE_ENDIAN)
        val randomAccess = RandomAccessFile(output, "rw")
        try {
            randomAccess.setLength(0)
            writeWaveHeader(randomAccess, 0L)
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "AudioRecord 未进入录音状态"
            }
            log.add(tag, "AUDIO_CAPTURE_STARTED sampleRate=$SAMPLE_RATE bufferBytes=$bufferBytes")
            started.complete(Unit)
            val startedAt = System.nanoTime()
            var lastRouteLogId: Int? = null

            while (
                !stopRequested.get() &&
                (System.nanoTime() - startedAt) / 1_000_000L < durationMs
            ) {
                coroutineContext.ensureActive()
                val read = record.read(
                    shorts,
                    0,
                    shorts.size,
                    AudioRecord.READ_BLOCKING,
                )
                if (read <= 0) {
                    log.add(tag, "AUDIO_CAPTURE_READ_ERROR code=$read")
                    continue
                }

                byteBuffer.clear()
                var peak = 0
                repeat(read) { index ->
                    val sample = shorts[index]
                    byteBuffer.putShort(sample)
                    val absolute = kotlin.math.abs(sample.toInt())
                    if (absolute > peak) peak = absolute
                }
                randomAccess.write(byteBuffer.array(), 0, read * 2)
                bytesCaptured += read * 2L

                val routed = record.currentRoutedInput()
                if (routed != null) {
                    actualInput = routed
                    bluetoothConfirmed = routed.isBluetoothCommunicationDevice()
                    if (lastRouteLogId != routed.id) {
                        lastRouteLogId = routed.id
                        log.add(
                            tag,
                            "ACTUAL_INPUT_DEVICE ${DeviceSnapshot.run { routed.description() }}",
                        )
                    }
                }
                if (peak >= ACTIVITY_THRESHOLD) inputActivityDetected = true
                val levelDb = if (peak == 0) {
                    CaptureUiState.MIN_LEVEL_DB
                } else {
                    (20.0 * log10(peak / 32767.0))
                        .toFloat()
                        .coerceIn(CaptureUiState.MIN_LEVEL_DB, 0f)
                }
                _state.value = CaptureUiState(
                    recording = true,
                    levelDb = levelDb,
                    bytesCaptured = bytesCaptured,
                    preferredInput = preferredDescription,
                    actualInput = actualInput?.let {
                        DeviceSnapshot.run { it.description() }
                    } ?: "等待路由",
                    bluetoothConfirmed = bluetoothConfirmed,
                    inputActivityDetected = inputActivityDetected,
                    status = if (bluetoothConfirmed) {
                        "蓝牙麦克风已确认，请在车内讲话"
                    } else {
                        "正在确认实际麦克风路由"
                    },
                )
            }
        } catch (throwable: Throwable) {
            if (!started.isCompleted) started.completeExceptionally(throwable)
            throw throwable
        } finally {
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            }.onFailure { log.exception(tag, "AUDIO_CAPTURE_STOP_FAILED", it) }
            if (audioRecord === record) audioRecord = null
            runCatching { record.release() }
            runCatching { writeWaveHeader(randomAccess, bytesCaptured) }
                .onFailure { log.exception(tag, "AUDIO_CAPTURE_FILE_FINALIZE_FAILED", it) }
            runCatching { randomAccess.close() }
                .onFailure { log.exception(tag, "AUDIO_CAPTURE_FILE_CLOSE_FAILED", it) }
            lastCapture = output.takeIf { bytesCaptured > 0L }
            log.add(tag, "BLUETOOTH_INPUT_CONFIRMED value=$bluetoothConfirmed")
            log.add(tag, "PCM_BYTES_CAPTURED value=$bytesCaptured")
            log.add(tag, "INPUT_ACTIVITY_DETECTED value=$inputActivityDetected")
            log.add(
                tag,
                "AUDIO_CAPTURE_FINALIZED requestedDurationMs=$durationMs " +
                    "stopped=${stopRequested.get()} file=${output.name}",
            )
            _state.value = CaptureUiState(
                recording = false,
                bytesCaptured = bytesCaptured,
                preferredInput = preferredDescription,
                actualInput = actualInput?.let {
                    DeviceSnapshot.run { it.description() }
                } ?: "未获得实际路由",
                bluetoothConfirmed = bluetoothConfirmed,
                inputActivityDetected = inputActivityDetected,
                hasRecording = bytesCaptured > 0L,
                status = when {
                    stopRequested.get() -> "录音已停止"
                    bluetoothConfirmed -> "录音完成：蓝牙麦克风路由已确认"
                    else -> "录音完成：未确认蓝牙麦克风"
                },
            )
        }

        CaptureResult(
            file = output,
            bytesCaptured = bytesCaptured,
            actualInput = actualInput,
            bluetoothConfirmed = bluetoothConfirmed,
            inputActivityDetected = inputActivityDetected,
        )
    }

    @Synchronized
    fun stop(tag: String) {
        stopRequested.set(true)
        val record = audioRecord ?: return
        audioRecord = null
        runCatching {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
        }.onSuccess { log.add(tag, "AUDIO_CAPTURE_STOP_REQUESTED") }
            .onFailure { log.exception(tag, "AUDIO_CAPTURE_STOP_FAILED", it) }
        runCatching { record.release() }
    }

    @Synchronized
    fun playLastCapture(tag: String): Boolean {
        val file = lastCapture?.takeIf(File::exists) ?: return false
        stopPlayback(tag)
        val mediaPlayer = MediaPlayer()
        playback = mediaPlayer
        return runCatching {
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.setOnCompletionListener {
                log.add(tag, "CAPTURE_PLAYBACK_COMPLETED")
                stopPlayback(tag)
            }
            mediaPlayer.prepare()
            mediaPlayer.start()
            log.add(tag, "CAPTURE_PLAYBACK_STARTED file=${file.name}")
            true
        }.getOrElse {
            log.exception(tag, "CAPTURE_PLAYBACK_FAILED", it)
            stopPlayback(tag)
            false
        }
    }

    @Synchronized
    fun stopPlayback(tag: String) {
        val current = playback ?: return
        playback = null
        runCatching { if (current.isPlaying) current.stop() }
        runCatching { current.release() }
        log.add(tag, "CAPTURE_PLAYBACK_RELEASED")
    }

    @Synchronized
    fun deleteLastCapture(tag: String): Boolean {
        stopPlayback(tag)
        val file = lastCapture ?: return false
        val deleted = !file.exists() || file.delete()
        if (deleted) lastCapture = null
        _state.value = CaptureUiState(status = if (deleted) "最近录音已删除" else "录音删除失败")
        log.add(tag, "CAPTURE_DELETED result=$deleted")
        return deleted
    }

    private fun AudioRecord.currentRoutedInput(): AudioDeviceInfo? =
        if (Build.VERSION.SDK_INT >= 36) {
            routedDevices.firstOrNull { it.isSource } ?: routedDevice
        } else {
            routedDevice
        }

    private fun AudioDeviceInfo.isBluetoothCommunicationDevice(): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET

    private fun writeWaveHeader(file: RandomAccessFile, dataSize: Long) {
        val byteRate = SAMPLE_RATE * CHANNEL_COUNT * BITS_PER_SAMPLE / 8
        val header = ByteBuffer.allocate(WAVE_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((dataSize + 36L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(CHANNEL_COUNT.toShort())
        header.putInt(SAMPLE_RATE)
        header.putInt(byteRate)
        header.putShort((CHANNEL_COUNT * BITS_PER_SAMPLE / 8).toShort())
        header.putShort(BITS_PER_SAMPLE.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        file.seek(0)
        file.write(header.array())
        file.seek(WAVE_HEADER_SIZE.toLong() + dataSize)
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNEL_COUNT = 1
        const val BITS_PER_SAMPLE = 16
        const val WAVE_HEADER_SIZE = 44
        const val ACTIVITY_THRESHOLD = 500
        const val LAST_CAPTURE_FILE = "last_duplex_capture.wav"
    }
}
