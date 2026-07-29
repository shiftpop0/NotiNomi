package com.notinomi.audioroutetest

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class CommunicationAudioController(
    context: Context,
    private val audioManager: AudioManager,
    private val log: TestLog,
) {
    private val executor = ContextCompat.getMainExecutor(context)
    private var previousMode: Int? = null
    private var routeRequested = false
    private var requestedDeviceId: Int? = null
    private var routeWaiter: CompletableDeferred<AudioDeviceInfo>? = null
    private var listener: AudioManager.OnCommunicationDeviceChangedListener? = null

    suspend fun request(device: AudioDeviceInfo, tag: String) {
        require(
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET,
        ) { "选择的端点不是蓝牙通话端点" }
        check(audioManager.mode == AudioManager.MODE_NORMAL) {
            "系统当前处于 ${DeviceSnapshot.modeName(audioManager.mode)}，请先结束真实或应用通话"
        }

        previousMode = audioManager.mode
        log.add(tag, "MODE_BEFORE=${DeviceSnapshot.modeName(previousMode!!)}")
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        log.add(tag, "MODE_SET=${DeviceSnapshot.modeName(audioManager.mode)}")

        val waiter = CompletableDeferred<AudioDeviceInfo>()
        routeWaiter = waiter
        val routeListener = AudioManager.OnCommunicationDeviceChangedListener { changed ->
            log.add(
                tag,
                "COMMUNICATION_DEVICE_CALLBACK ${changed?.let { DeviceSnapshot.run { it.description() } } ?: "none"}",
            )
            if (changed?.id == device.id && !waiter.isCompleted) waiter.complete(changed)
        }
        listener = routeListener
        audioManager.addOnCommunicationDeviceChangedListener(executor, routeListener)

        val accepted = audioManager.setCommunicationDevice(device)
        routeRequested = accepted
        requestedDeviceId = device.id.takeIf { accepted }
        log.add(tag, "SET_COMMUNICATION_DEVICE returned=$accepted")
        check(accepted) { "setCommunicationDevice() 立即返回 false" }

        if (audioManager.communicationDevice?.id == device.id) {
            log.add(tag, "ROUTE_CONFIRMED_IMMEDIATELY ${DeviceSnapshot.run { device.description() }}")
            return
        }

        val confirmed = withTimeout(ROUTE_TIMEOUT_MS) { waiter.await() }
        log.add(tag, "ROUTE_CONFIRMED ${DeviceSnapshot.run { confirmed.description() }}")
    }

    suspend fun cleanup(tag: String) {
        routeWaiter?.cancel()
        routeWaiter = null
        if (routeRequested) {
            runCatching { audioManager.clearCommunicationDevice() }
                .onSuccess { log.add(tag, "COMMUNICATION_DEVICE_CLEARED") }
                .onFailure { log.exception(tag, "COMMUNICATION_DEVICE_CLEAR_FAILED", it) }
            val released = withTimeoutOrNull(RELEASE_TIMEOUT_MS) {
                while (audioManager.communicationDevice?.id == requestedDeviceId) {
                    delay(RELEASE_POLL_MS)
                }
                audioManager.communicationDevice
            }
            if (released != null || audioManager.communicationDevice?.id != requestedDeviceId) {
                log.add(
                    tag,
                    "ROUTE_RELEASE_CONFIRMED " +
                        (released?.let { DeviceSnapshot.run { it.description() } } ?: "device=none"),
                )
            } else {
                log.add(
                    tag,
                    "ROUTE_RELEASE_TIMEOUT current=" +
                        (audioManager.communicationDevice?.let {
                            DeviceSnapshot.run { it.description() }
                        } ?: "none"),
                )
            }
        }
        routeRequested = false
        requestedDeviceId = null

        listener?.let { activeListener ->
            runCatching {
                audioManager.removeOnCommunicationDeviceChangedListener(activeListener)
            }.onSuccess { log.add(tag, "COMMUNICATION_LISTENER_REMOVED") }
                .onFailure { log.exception(tag, "COMMUNICATION_LISTENER_REMOVE_FAILED", it) }
        }
        listener = null

        previousMode?.let { mode ->
            runCatching { audioManager.mode = mode }
                .onSuccess {
                    log.add(tag, "MODE_RESTORED=${DeviceSnapshot.modeName(audioManager.mode)}")
                }
                .onFailure { log.exception(tag, "MODE_RESTORE_FAILED", it) }
        }
        previousMode = null
    }

    private companion object {
        const val ROUTE_TIMEOUT_MS = 8_000L
        const val RELEASE_TIMEOUT_MS = 1_500L
        const val RELEASE_POLL_MS = 50L
    }
}
