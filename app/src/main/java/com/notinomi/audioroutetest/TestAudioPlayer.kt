package com.notinomi.audioroutetest

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TestAudioPlayer(
    context: Context,
    private val audioManager: AudioManager,
    private val log: TestLog,
) {
    enum class Profile {
        MEDIA,
        VOICE_COMMUNICATION,
        NAVIGATION_DUCK,
        ASSISTANT_DUCK,
        NOTIFICATION_DUCK,
    }

    private val appContext = context.applicationContext
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null

    fun requestFocus(profile: Profile, tag: String): Boolean {
        abandonFocus(tag)
        val attributes = attributesFor(profile)
        val gain = when (profile) {
            Profile.VOICE_COMMUNICATION -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            else -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        }
        val request = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                log.add(tag, "AUDIO_FOCUS_CHANGED value=$change")
            }
            .build()
        focusRequest = request
        val result = audioManager.requestAudioFocus(request)
        log.add(tag, "AUDIO_FOCUS_REQUEST result=${focusResultName(result)}($result)")
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    suspend fun play(profile: Profile, tag: String) {
        stop(tag)
        suspendCancellableCoroutine { continuation ->
            val finished = AtomicBoolean(false)
            val mediaPlayer = MediaPlayer()
            player = mediaPlayer

            fun releasePlayer() {
                if (finished.compareAndSet(false, true)) {
                    if (player === mediaPlayer) player = null
                    runCatching { mediaPlayer.reset() }
                    runCatching { mediaPlayer.release() }
                }
            }

            try {
                val descriptor = appContext.resources.openRawResourceFd(R.raw.test_prompt)
                    ?: error("无法打开固定测试音频")
                descriptor.use {
                    mediaPlayer.setAudioAttributes(attributesFor(profile))
                    mediaPlayer.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                mediaPlayer.setOnCompletionListener {
                    logRoutedDevices(mediaPlayer, tag)
                    log.add(tag, "PLAYBACK_COMPLETED")
                    releasePlayer()
                    if (continuation.isActive) continuation.resume(Unit)
                }
                mediaPlayer.setOnErrorListener { _, what, extra ->
                    val error = IllegalStateException("MediaPlayer error what=$what extra=$extra")
                    log.exception(tag, "PLAYBACK_ERROR", error)
                    releasePlayer()
                    if (continuation.isActive) continuation.resumeWithException(error)
                    true
                }
                mediaPlayer.prepare()
                log.add(tag, "PLAYBACK_START durationMs=${mediaPlayer.duration} profile=$profile")
                mediaPlayer.start()
                logRoutedDevices(mediaPlayer, tag)
            } catch (throwable: Throwable) {
                releasePlayer()
                if (continuation.isActive) continuation.resumeWithException(throwable)
            }

            continuation.invokeOnCancellation {
                log.add(tag, "PLAYBACK_CANCELLED")
                releasePlayer()
            }
        }
    }

    @Synchronized
    fun stop(tag: String) {
        val current = player ?: return
        player = null
        runCatching {
            if (current.isPlaying) current.stop()
        }.onFailure { log.exception(tag, "PLAYER_STOP_FAILED", it) }
        runCatching { current.reset() }
        runCatching { current.release() }
        log.add(tag, "PLAYER_RELEASED")
    }

    fun abandonFocus(tag: String) {
        val request = focusRequest ?: return
        focusRequest = null
        runCatching { audioManager.abandonAudioFocusRequest(request) }
            .onSuccess { log.add(tag, "AUDIO_FOCUS_ABANDONED result=$it") }
            .onFailure { log.exception(tag, "AUDIO_FOCUS_ABANDON_FAILED", it) }
    }

    private fun attributesFor(profile: Profile): AudioAttributes = when (profile) {
        Profile.MEDIA -> AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        Profile.VOICE_COMMUNICATION -> AudioAttributes.Builder()
            .setLegacyStreamType(AudioManager.STREAM_VOICE_CALL)
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        Profile.NAVIGATION_DUCK -> AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        Profile.ASSISTANT_DUCK -> AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        Profile.NOTIFICATION_DUCK -> AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private fun logRoutedDevices(mediaPlayer: MediaPlayer, tag: String) {
        val devices = runCatching {
            if (Build.VERSION.SDK_INT >= 36) {
                mediaPlayer.routedDevices
            } else {
                listOfNotNull(mediaPlayer.routedDevice)
            }
        }.getOrDefault(emptyList())
        log.add(
            tag,
            "PLAYBACK_ROUTED_DEVICES " +
                if (devices.isEmpty()) {
                    "none"
                } else {
                    devices.joinToString { DeviceSnapshot.run { it.description() } }
                },
        )
    }

    private fun focusResultName(result: Int): String = when (result) {
        AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "GRANTED"
        AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "DELAYED"
        AudioManager.AUDIOFOCUS_REQUEST_FAILED -> "FAILED"
        else -> "UNKNOWN"
    }
}
