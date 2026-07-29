package com.notinomi.audioroutetest

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-local state shared by the product UI, notification listener and diagnostics screen.
 *
 * Notification content and logs intentionally stay in memory until the user explicitly exports
 * the log. This avoids creating an implicit message archive on disk.
 */
object AppRuntime {
    data class RecentMessage(
        val appName: String,
        val sender: String?,
        val content: String,
        val completedAtMillis: Long,
    )

    val log: TestLog = TestLog()
    private val _recentMessage = MutableStateFlow<RecentMessage?>(null)
    val recentMessage: StateFlow<RecentMessage?> = _recentMessage.asStateFlow()
    private val _notificationListenerConnected = MutableStateFlow(false)
    val notificationListenerConnected: StateFlow<Boolean> =
        _notificationListenerConnected.asStateFlow()

    fun setRecentMessage(message: NotificationMessage, appName: String) {
        _recentMessage.value = RecentMessage(
            appName = appName,
            sender = message.sender ?: message.conversation,
            content = message.content,
            completedAtMillis = System.currentTimeMillis(),
        )
    }

    fun clearRecentMessage() {
        _recentMessage.value = null
    }

    fun setNotificationListenerConnected(connected: Boolean) {
        _notificationListenerConnected.value = connected
    }
}
