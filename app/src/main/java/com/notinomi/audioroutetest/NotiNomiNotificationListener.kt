package com.notinomi.audioroutetest

import android.app.KeyguardManager
import android.content.ComponentName
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * System notification entry point.
 *
 * This class intentionally performs no synthesis, file I/O, audio routing, or service
 * startup. Notification callbacks run on the main thread on supported Android versions,
 * so accepted messages are handed to an already-running coordinator immediately.
 */
class NotiNomiNotificationListener : NotificationListenerService() {
    private lateinit var preferences: NotificationPreferences
    private lateinit var keyguardManager: KeyguardManager
    private val parser = NotificationMessageParser()
    private val deduplicator = NotificationMessageDeduplicator()

    override fun onCreate() {
        super.onCreate()
        preferences = NotificationPreferences(applicationContext)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        AppRuntime.log.add(TAG, "LISTENER_CREATED")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        AppRuntime.setNotificationListenerConnected(true)
        AppRuntime.log.add(TAG, "LISTENER_CONNECTED")
    }

    override fun onListenerDisconnected() {
        AppRuntime.setNotificationListenerConnected(false)
        AppRuntime.log.add(TAG, "LISTENER_DISCONNECTED")
        requestRebind(ComponentName(this, NotiNomiNotificationListener::class.java))
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(statusBarNotification: StatusBarNotification) {
        if (!::preferences.isInitialized) return
        val snapshot = preferences.snapshot()
        val packageName = statusBarNotification.packageName
        if (!snapshot.allows(packageName)) return

        val message = runCatching { parser.parse(statusBarNotification) }
            .onFailure {
                AppRuntime.log.add(
                    TAG,
                    "PARSE_FAILED package=$packageName type=${it.javaClass.simpleName}",
                )
            }
            .getOrNull()
            ?: return

        if (
            !deduplicator.shouldDeliver(
                notificationKey = message.notificationKey,
                dedupeKey = message.dedupeKey,
                nowMillis = SystemClock.elapsedRealtime(),
            )
        ) {
            AppRuntime.log.add(TAG, "DUPLICATE_IGNORED package=$packageName")
            return
        }

        val deliverable = when {
            !keyguardManager.isDeviceLocked -> message
            snapshot.lockScreenPolicy == NotificationPreferences.LockScreenPolicy.SKIP -> {
                AppRuntime.log.add(TAG, "LOCKED_NOTIFICATION_SKIPPED package=$packageName")
                return
            }

            snapshot.lockScreenPolicy ==
                NotificationPreferences.LockScreenPolicy.ANNOUNCE_APP_ONLY -> {
                message.redactedForLockScreen(appDisplayName(packageName))
            }

            else -> message
        }

        val accepted = MessageBroadcastCoordinatorRegistry.enqueue(deliverable)
        AppRuntime.log.add(
            TAG,
            "NOTIFICATION_HANDOFF package=$packageName accepted=$accepted " +
                "source=${message.source} redacted=${deliverable.redacted}",
        )
    }

    override fun onNotificationRemoved(statusBarNotification: StatusBarNotification) {
        if (
            !::preferences.isInitialized ||
            !preferences.snapshot().allows(statusBarNotification.packageName)
        ) {
            return
        }
        deduplicator.forgetNotification(statusBarNotification.key)
        MessageBroadcastCoordinatorRegistry.cancel(
            notificationKey = statusBarNotification.key,
            postedAtMillis = statusBarNotification.postTime,
        )
        AppRuntime.log.add(
            TAG,
            "NOTIFICATION_REMOVED package=${statusBarNotification.packageName} " +
                "postAgeMs=${(System.currentTimeMillis() - statusBarNotification.postTime)
                    .coerceAtLeast(0L)}",
        )
    }

    override fun onDestroy() {
        AppRuntime.setNotificationListenerConnected(false)
        super.onDestroy()
    }

    private fun appDisplayName(packageName: String): String = when (packageName) {
        NotificationPreferences.WECHAT_PACKAGE -> "微信"
        else -> "应用"
    }

    private companion object {
        const val TAG = "NotiNomiListener"
    }
}
