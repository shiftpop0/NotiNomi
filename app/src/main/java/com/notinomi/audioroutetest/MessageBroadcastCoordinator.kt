package com.notinomi.audioroutetest

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Non-blocking handoff from the system notification listener to the playback pipeline.
 */
interface MessageBroadcastCoordinator {
    fun enqueue(message: NotificationMessage): Boolean
    fun cancel(notificationKey: String, postedAtMillis: Long) = Unit
}

object MessageBroadcastCoordinatorRegistry : MessageBroadcastCoordinator {
    @Volatile
    private var delegate: MessageBroadcastCoordinator? = null

    override fun enqueue(message: NotificationMessage): Boolean =
        delegate?.enqueue(message) ?: false

    override fun cancel(notificationKey: String, postedAtMillis: Long) {
        delegate?.cancel(notificationKey, postedAtMillis)
    }

    fun install(coordinator: MessageBroadcastCoordinator) {
        delegate = coordinator
    }

    fun uninstall(coordinator: MessageBroadcastCoordinator) {
        if (delegate === coordinator) delegate = null
    }
}

/**
 * Owns the process-wide TTS/SCO queue. Both the system-bound notification listener and the
 * product UI initialize the same instance, so a sample and a real message take an identical path.
 */
object MessageBroadcastManager : MessageBroadcastCoordinator {
    enum class EngineState {
        NOT_INITIALIZED,
        INITIALIZING,
        READY,
        UNAVAILABLE,
    }

    private val _engineState = MutableStateFlow(EngineState.NOT_INITIALIZED)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    @Volatile
    private var announcer: BluetoothMessageAnnouncer? = null

    @Synchronized
    fun initialize(context: Context) {
        if (announcer != null) return
        _engineState.value = EngineState.INITIALIZING
        val created = BluetoothMessageAnnouncer(
            context = context.applicationContext,
            log = AppRuntime.log,
            onEngineStateChanged = { _engineState.value = it },
        )
        announcer = created
        MessageBroadcastCoordinatorRegistry.install(this)
    }

    override fun enqueue(message: NotificationMessage): Boolean =
        announcer?.enqueue(message) ?: false

    override fun cancel(notificationKey: String, postedAtMillis: Long) {
        announcer?.cancel(notificationKey, postedAtMillis)
    }

    @Synchronized
    fun shutdown() {
        val current = announcer ?: return
        announcer = null
        MessageBroadcastCoordinatorRegistry.uninstall(this)
        current.close()
        _engineState.value = EngineState.NOT_INITIALIZED
    }
}
