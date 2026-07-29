package com.notinomi.audioroutetest

/**
 * A normalized notification message safe to pass to the announcement pipeline.
 *
 * Notification content remains in memory. Callers must not include [content], [sender],
 * [conversation], or [speechText] in normal diagnostic logs.
 */
data class NotificationMessage(
    val packageName: String,
    val notificationKey: String,
    val notificationId: Int,
    val notificationTag: String?,
    val postedAtMillis: Long,
    val messageAtMillis: Long?,
    val sender: String?,
    val conversation: String?,
    val content: String,
    val speechText: String,
    val dedupeKey: String,
    val source: Source,
    val aggregateCount: Int? = null,
    val redacted: Boolean = false,
) {
    enum class Source {
        MESSAGING_STYLE,
        EXTRAS,
    }

    fun redactedForLockScreen(appDisplayName: String): NotificationMessage = copy(
        sender = null,
        conversation = null,
        content = "",
        speechText = "收到一条${appDisplayName}消息",
        redacted = true,
    )
}
