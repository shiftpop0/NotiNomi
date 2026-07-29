package com.notinomi.audioroutetest

import android.app.Notification
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.LinkedHashMap

class NotificationMessageParser {
    fun parse(statusBarNotification: StatusBarNotification): NotificationMessage? {
        val notification = statusBarNotification.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null

        val packageName = statusBarNotification.packageName
        val parsed = parseMessagingStyle(notification)
            ?: parseExtras(packageName, notification).takeIf {
                packageName == NotificationPreferences.WECHAT_PACKAGE ||
                    notification.category == Notification.CATEGORY_MESSAGE
            }
            ?: return null

        val eventTime = parsed.messageAtMillis
            ?.takeIf { it > 0L }
            ?: statusBarNotification.postTime
        val dedupeKey = createDedupeKey(
            packageName = statusBarNotification.packageName,
            conversation = parsed.conversation,
            sender = parsed.sender,
            content = parsed.content,
            eventTimeMillis = eventTime,
        )

        return NotificationMessage(
            packageName = statusBarNotification.packageName,
            notificationKey = statusBarNotification.key,
            notificationId = statusBarNotification.id,
            notificationTag = statusBarNotification.tag,
            postedAtMillis = statusBarNotification.postTime,
            messageAtMillis = parsed.messageAtMillis,
            sender = parsed.sender,
            conversation = parsed.conversation,
            content = parsed.content,
            speechText = buildSpeechText(
                sender = parsed.sender,
                conversation = parsed.conversation,
                content = parsed.content,
            ),
            dedupeKey = dedupeKey,
            source = parsed.source,
        )
    }

    private fun parseMessagingStyle(notification: Notification): ParsedFields? {
        val style = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.getOrNull() ?: return null

        val latest = style.messages
            .asReversed()
            .firstOrNull { normalizeText(it.text) != null }
            ?: return null
        val content = normalizeText(latest.text) ?: return null
        val sender = normalizeText(latest.person?.name)
        val conversation = normalizeText(style.conversationTitle)
            ?.takeUnless { it == sender }

        return ParsedFields(
            sender = sender,
            conversation = conversation,
            content = content,
            messageAtMillis = latest.timestamp.takeIf { it > 0L },
            source = NotificationMessage.Source.MESSAGING_STYLE,
        )
    }

    private fun parseExtras(
        packageName: String,
        notification: Notification,
    ): ParsedFields? {
        val extras = notification.extras ?: return null
        val title = normalizeText(
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
                ?: extras.getCharSequence(Notification.EXTRA_TITLE),
        )
        val text = normalizeText(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                    ?.lastOrNull(),
        ) ?: return null

        if (
            packageName == NotificationPreferences.WECHAT_PACKAGE &&
            isLikelyWeChatSummary(title, text)
        ) {
            return null
        }

        val senderAndContent = if (packageName == NotificationPreferences.WECHAT_PACKAGE) {
            splitLeadingSender(text)
        } else {
            null
        }

        return if (senderAndContent != null) {
            ParsedFields(
                sender = senderAndContent.first,
                conversation = title?.takeUnless { it == senderAndContent.first },
                content = senderAndContent.second,
                messageAtMillis = null,
                source = NotificationMessage.Source.EXTRAS,
            )
        } else {
            ParsedFields(
                sender = title,
                conversation = null,
                content = text,
                messageAtMillis = null,
                source = NotificationMessage.Source.EXTRAS,
            )
        }
    }

    private data class ParsedFields(
        val sender: String?,
        val conversation: String?,
        val content: String,
        val messageAtMillis: Long?,
        val source: NotificationMessage.Source,
    )

    companion object {
        private const val MAX_NORMALIZED_TEXT_LENGTH = 1_000
        private const val MAX_SPEECH_CONTENT_LENGTH = 320
        private const val MAX_SENDER_PREFIX_LENGTH = 32
        private val WHITESPACE = Regex("\\s+")
        private val INVISIBLE_FORMAT_CHARS = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060\\uFEFF]")
        private val WECHAT_MULTI_CONTACT_SUMMARY =
            Regex(""".*\d+\s*个联系人.*\d+\s*条消息.*""")
        private val WECHAT_MESSAGE_COUNT_SUMMARY =
            Regex(""".*(?:收到|收到了)\s*\d+\s*条消息.*""")

        @JvmStatic
        fun normalizeText(value: CharSequence?): String? {
            val normalized = value
                ?.toString()
                ?.replace(INVISIBLE_FORMAT_CHARS, "")
                ?.replace(WHITESPACE, " ")
                ?.trim()
                ?.take(MAX_NORMALIZED_TEXT_LENGTH)
                .orEmpty()
            return normalized.ifEmpty { null }
        }

        @JvmStatic
        fun splitLeadingSender(text: String): Pair<String, String>? {
            if ("://" in text) return null
            val separator = text.indexOfFirst { it == ':' || it == '：' }
            if (separator !in 1..MAX_SENDER_PREFIX_LENGTH) return null
            val sender = normalizeText(text.substring(0, separator)) ?: return null
            val content = normalizeText(text.substring(separator + 1)) ?: return null
            return sender to content
        }

        @JvmStatic
        fun buildSpeechText(
            sender: String?,
            conversation: String?,
            content: String,
        ): String {
            val normalizedContent = normalizeText(content)
                ?.take(MAX_SPEECH_CONTENT_LENGTH)
                .orEmpty()
            val normalizedSender = normalizeText(sender)
            val normalizedConversation = normalizeText(conversation)

            return when {
                normalizedConversation != null && normalizedSender != null ->
                    "${normalizedConversation}，${normalizedSender}说，$normalizedContent"

                normalizedSender != null ->
                    "${normalizedSender}说，$normalizedContent"

                normalizedConversation != null ->
                    "${normalizedConversation}，$normalizedContent"

                else -> normalizedContent
            }
        }

        @JvmStatic
        fun createDedupeKey(
            packageName: String,
            conversation: String?,
            sender: String?,
            content: String,
            eventTimeMillis: Long,
        ): String {
            val canonical = listOf(
                packageName.trim().lowercase(),
                normalizeText(conversation).orEmpty(),
                normalizeText(sender).orEmpty(),
                normalizeText(content).orEmpty(),
                eventTimeMillis.toString(),
            ).joinToString(separator = "\u001F")
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(StandardCharsets.UTF_8))
            return digest.take(16).joinToString(separator = "") { "%02x".format(it) }
        }

        @JvmStatic
        fun isLikelyWeChatSummary(title: String?, text: String): Boolean {
            val normalizedTitle = normalizeText(title).orEmpty()
            val normalizedText = normalizeText(text).orEmpty()
            if (normalizedTitle != "微信") return false
            return WECHAT_MULTI_CONTACT_SUMMARY.matches(normalizedText) ||
                WECHAT_MESSAGE_COUNT_SUMMARY.matches(normalizedText)
        }
    }
}

/**
 * In-memory protection against notification reposts and short-lived duplicate surfaces.
 *
 * The notification key map handles updates to the same system notification. The global
 * TTL map handles the same parsed event briefly appearing under more than one key.
 */
class NotificationMessageDeduplicator(
    private val crossKeyWindowMillis: Long = 2_500L,
    private val maxEntries: Int = 256,
) {
    private val lastDedupeKeyByNotificationKey = LinkedHashMap<String, String>()
    private val lastSeenByDedupeKey = LinkedHashMap<String, Long>()

    @Synchronized
    fun shouldDeliver(
        notificationKey: String,
        dedupeKey: String,
        nowMillis: Long,
    ): Boolean {
        if (lastDedupeKeyByNotificationKey[notificationKey] == dedupeKey) return false
        lastDedupeKeyByNotificationKey[notificationKey] = dedupeKey

        removeExpired(nowMillis)
        val previouslySeenAt = lastSeenByDedupeKey[dedupeKey]
        lastSeenByDedupeKey[dedupeKey] = nowMillis
        trim()
        return previouslySeenAt == null ||
            nowMillis - previouslySeenAt > crossKeyWindowMillis
    }

    @Synchronized
    fun forgetNotification(notificationKey: String) {
        lastDedupeKeyByNotificationKey.remove(notificationKey)
    }

    @Synchronized
    fun clear() {
        lastDedupeKeyByNotificationKey.clear()
        lastSeenByDedupeKey.clear()
    }

    private fun removeExpired(nowMillis: Long) {
        val iterator = lastSeenByDedupeKey.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMillis - entry.value > crossKeyWindowMillis) iterator.remove()
        }
    }

    private fun trim() {
        while (lastDedupeKeyByNotificationKey.size > maxEntries) {
            val first = lastDedupeKeyByNotificationKey.keys.firstOrNull() ?: break
            lastDedupeKeyByNotificationKey.remove(first)
        }
        while (lastSeenByDedupeKey.size > maxEntries) {
            val first = lastSeenByDedupeKey.keys.firstOrNull() ?: break
            lastSeenByDedupeKey.remove(first)
        }
    }
}
