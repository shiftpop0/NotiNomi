package com.notinomi.audioroutetest

import android.app.KeyguardManager
import android.app.Notification
import android.content.ComponentName
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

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
    private var lastBackfillSignature: String? = null

    override fun onCreate() {
        super.onCreate()
        preferences = NotificationPreferences(applicationContext)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        AppRuntime.log.add(TAG, "LISTENER_CREATED")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        AppRuntime.setNotificationListenerConnected(true)
        NotificationBackfillCoordinator.install(this, ::announceActiveNotificationSummary)
        AppRuntime.log.add(TAG, "LISTENER_CONNECTED")
    }

    override fun onListenerDisconnected() {
        NotificationBackfillCoordinator.uninstall(this)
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
        NotificationBackfillCoordinator.uninstall(this)
        AppRuntime.setNotificationListenerConnected(false)
        super.onDestroy()
    }

    private fun appDisplayName(packageName: String): String = when (packageName) {
        NotificationPreferences.WECHAT_PACKAGE -> "微信"
        else -> runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault("应用")
    }

    private fun announceActiveNotificationSummary() {
        val snapshot = preferences.snapshot()
        if (
            !snapshot.enabled ||
            !snapshot.replayMissedOnReconnect ||
            snapshot.outputMode != NotificationPreferences.OutputMode.CAR
        ) {
            return
        }
        val active = runCatching { activeNotifications.orEmpty().toList() }
            .onFailure {
                AppRuntime.log.add(TAG, "BACKFILL_QUERY_FAILED type=${it.javaClass.simpleName}")
            }
            .getOrDefault(emptyList())
            .filter { notification ->
                notification.packageName in snapshot.allowedPackages &&
                    notification.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
            }
        if (active.isEmpty()) {
            AppRuntime.log.add(TAG, "BACKFILL_SKIPPED reason=no_active_notifications")
            return
        }
        val signature = active
            .sortedBy { it.key }
            .joinToString("|") { "${it.key}:${it.postTime}:${estimateMessageCount(it)}" }
        if (signature == lastBackfillSignature) {
            AppRuntime.log.add(TAG, "BACKFILL_SKIPPED reason=unchanged_notifications")
            return
        }
        val counts = active
            .groupBy(StatusBarNotification::getPackageName)
            .map { (packageName, notifications) ->
                appDisplayName(packageName) to notifications.sumOf(::estimateMessageCount)
            }
            .sortedBy { it.first }
        val summary = BackfillSummaryFormatter.format(counts)
        if (summary.isBlank()) return

        val now = System.currentTimeMillis()
        val message = NotificationMessage(
            packageName = packageName,
            notificationKey = "backfill-$now",
            notificationId = 0,
            notificationTag = "backfill",
            postedAtMillis = now,
            messageAtMillis = now,
            sender = null,
            conversation = null,
            content = summary,
            speechText = summary,
            dedupeKey = "backfill-$now",
            source = NotificationMessage.Source.EXTRAS,
        )
        val accepted = MessageBroadcastCoordinatorRegistry.enqueue(message)
        if (accepted) lastBackfillSignature = signature
        AppRuntime.log.add(
            TAG,
            "BACKFILL_HANDOFF accepted=$accepted appCount=${counts.size} " +
                "messageCount=${counts.sumOf { it.second }}",
        )
    }

    private fun estimateMessageCount(notification: StatusBarNotification): Int {
        val aggregateCount = runCatching { parser.parse(notification)?.aggregateCount }
            .getOrNull()
            ?: 0
        val messagingCount = runCatching {
            NotificationCompat.MessagingStyle
                .extractMessagingStyleFromNotification(notification.notification)
                ?.messages
                ?.size
                ?: 0
        }.getOrDefault(0)
        return maxOf(
            1,
            notification.notification.number,
            aggregateCount,
            messagingCount,
        )
    }

    private companion object {
        const val TAG = "NotiNomiListener"
    }
}
