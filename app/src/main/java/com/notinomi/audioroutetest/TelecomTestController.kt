package com.notinomi.audioroutetest

import android.content.Context
import android.telecom.DisconnectCause
import androidx.core.net.toUri
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallsManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class TelecomTestController(
    context: Context,
    private val log: TestLog,
    private val onRemoteStop: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val callsManager = CallsManager(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sessionJob: Job? = null

    @Volatile
    private var activeCall: CallControlScope? = null

    @Volatile
    private var localDisconnectInProgress = false

    suspend fun startAndRouteBluetooth(tag: String) {
        check(sessionJob?.isActive != true) { "已有 Core-Telecom 测试会话" }
        callsManager.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
        log.add(tag, "TELECOM_REGISTER success capability=BASELINE")
        TestCallForegroundService.start(appContext)
        log.add(tag, "CALL_NOTIFICATION_SERVICE_STARTED")

        val ready = CompletableDeferred<CallControlScope>()
        val availableEndpointState = MutableStateFlow<List<CallEndpointCompat>>(emptyList())
        val currentEndpointState = MutableStateFlow<CallEndpointCompat?>(null)
        val callAttributes = CallAttributesCompat(
            displayName = "NotiNomi 通知播报",
            address = "notinomi:test".toUri(),
            direction = CallAttributesCompat.DIRECTION_OUTGOING,
            callType = CallAttributesCompat.CALL_TYPE_AUDIO_CALL,
        )

        sessionJob = scope.launch {
            try {
                log.add(tag, "TELECOM_ADD_CALL begin addressScheme=notinomi")
                callsManager.addCall(
                    callAttributes = callAttributes,
                    onAnswer = { callType ->
                        log.add(tag, "TELECOM_REMOTE_ANSWER callType=$callType")
                    },
                    onDisconnect = { cause ->
                        log.add(tag, "TELECOM_REMOTE_DISCONNECT code=${cause.code}")
                        if (!localDisconnectInProgress) onRemoteStop("telecom_remote_disconnect")
                    },
                    onSetActive = {
                        log.add(tag, "TELECOM_REMOTE_SET_ACTIVE")
                    },
                    onSetInactive = {
                        log.add(tag, "TELECOM_REMOTE_SET_INACTIVE")
                        if (!localDisconnectInProgress) onRemoteStop("telecom_remote_inactive")
                    },
                ) {
                    activeCall = this
                    log.add(tag, "TELECOM_CALL_SCOPE_READY callId=${getCallId()}")
                    if (!ready.isCompleted) ready.complete(this)
                    launch {
                        availableEndpoints.collect { endpoints ->
                            availableEndpointState.value = endpoints
                            log.add(
                                tag,
                                "TELECOM_AVAILABLE_ENDPOINTS " +
                                    endpoints.joinToString { it.logDescription() },
                            )
                        }
                    }
                    launch {
                        currentCallEndpoint.collect { endpoint ->
                            currentEndpointState.value = endpoint
                            log.add(tag, "TELECOM_CURRENT_ENDPOINT ${endpoint.logDescription()}")
                        }
                    }
                }
                log.add(tag, "TELECOM_ADD_CALL ended")
            } catch (cancelled: CancellationException) {
                if (!ready.isCompleted) ready.cancel(cancelled)
                log.add(tag, "TELECOM_SESSION_CANCELLED reason=${cancelled.message.orEmpty()}")
                throw cancelled
            } catch (throwable: Throwable) {
                if (!ready.isCompleted) ready.completeExceptionally(throwable)
                log.exception(tag, "TELECOM_SESSION_FAILED", throwable)
            } finally {
                activeCall = null
                TestCallForegroundService.stop(appContext)
                log.add(tag, "CALL_NOTIFICATION_SERVICE_STOPPED")
            }
        }

        val call = withTimeout(CALL_SETUP_TIMEOUT_MS) { ready.await() }
        val activeResult = call.setActive()
        log.add(tag, "TELECOM_SET_ACTIVE result=${activeResult.logDescription()}")
        check(activeResult is CallControlResult.Success) {
            "Core-Telecom 无法把测试通话设为 active：${activeResult.logDescription()}"
        }

        val bluetoothEndpoint = withTimeout(ROUTE_TIMEOUT_MS) {
            availableEndpointState.first { endpoints ->
                endpoints.any { it.type == CallEndpointCompat.TYPE_BLUETOOTH }
            }.first { it.type == CallEndpointCompat.TYPE_BLUETOOTH }
        }
        log.add(tag, "TELECOM_BLUETOOTH_SELECTED ${bluetoothEndpoint.logDescription()}")

        val current = currentEndpointState.value
        if (
            current == null ||
            current.identifier != bluetoothEndpoint.identifier ||
            current.type != CallEndpointCompat.TYPE_BLUETOOTH
        ) {
            val routeResult = call.requestEndpointChange(bluetoothEndpoint)
            log.add(tag, "TELECOM_REQUEST_ENDPOINT result=${routeResult.logDescription()}")
            check(routeResult is CallControlResult.Success) {
                "Core-Telecom 蓝牙端点切换请求失败：${routeResult.logDescription()}"
            }
        } else {
            log.add(tag, "TELECOM_REQUEST_ENDPOINT skipped=already_bluetooth")
        }

        val confirmed = withTimeout(ROUTE_TIMEOUT_MS) {
            currentEndpointState.first {
                it?.identifier == bluetoothEndpoint.identifier &&
                    it.type == CallEndpointCompat.TYPE_BLUETOOTH
            }!!
        }
        log.add(tag, "TELECOM_ROUTE_CONFIRMED ${confirmed.logDescription()}")
    }

    suspend fun cleanup(tag: String) {
        val call = activeCall
        if (call != null) {
            localDisconnectInProgress = true
            runCatching { call.disconnect(DisconnectCause(DisconnectCause.LOCAL)) }
                .onSuccess { log.add(tag, "TELECOM_DISCONNECT result=${it.logDescription()}") }
                .onFailure { log.exception(tag, "TELECOM_DISCONNECT_FAILED", it) }
        }
        withTimeoutOrNull(1_500L) { sessionJob?.join() }
        sessionJob?.cancel()
        sessionJob = null
        activeCall = null
        localDisconnectInProgress = false
        TestCallForegroundService.stop(appContext)
        log.add(tag, "TELECOM_CLEANUP_COMPLETE")
    }

    fun close() {
        scope.cancel()
    }

    private fun CallEndpointCompat.logDescription(): String =
        "name=${name.toString().ifBlank { "未命名" }} type=${endpointTypeName(type)} id=$identifier"

    private fun CallControlResult.logDescription(): String = when (this) {
        is CallControlResult.Success -> "SUCCESS"
        is CallControlResult.Error -> "ERROR code=$errorCode"
    }

    private fun endpointTypeName(type: Int): String = when (type) {
        CallEndpointCompat.TYPE_BLUETOOTH -> "BLUETOOTH"
        CallEndpointCompat.TYPE_EARPIECE -> "EARPIECE"
        CallEndpointCompat.TYPE_SPEAKER -> "SPEAKER"
        CallEndpointCompat.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        CallEndpointCompat.TYPE_STREAMING -> "STREAMING"
        else -> "UNKNOWN($type)"
    }

    private companion object {
        const val CALL_SETUP_TIMEOUT_MS = 6_000L
        const val ROUTE_TIMEOUT_MS = 8_000L
    }
}
