package com.notinomi.audioroutetest

object AnnouncementPrivacyPolicy {
    fun apply(
        message: NotificationMessage,
        snapshot: NotificationPreferences.Snapshot,
        appName: String,
    ): NotificationMessage {
        if (!snapshot.privacyModeEnabled || message.redacted) return message
        val announceSender = snapshot.announceSenderInPrivacyMode
        val announceContent = snapshot.announceContentInPrivacyMode
        if (announceSender && announceContent) return message

        val sender = (message.sender ?: message.conversation).takeIf { announceSender }
        val content = message.content.takeIf { announceContent }.orEmpty()
        val speechText = when {
            announceSender && announceContent -> message.speechText
            announceSender && sender != null -> "${appName}收到来自${sender}的消息"
            announceContent -> "${appName}消息：${NotificationMessageParser.contentForSpeech(content)}"
            else -> "${appName}收到一条消息"
        }
        return message.copy(
            sender = sender,
            conversation = null,
            content = content,
            speechText = speechText,
            redacted = true,
        )
    }

    fun countOnlySpeech(
        messages: List<NotificationMessage>,
        appName: String,
    ): String? {
        if (messages.isEmpty() || messages.any { !it.redacted || it.content.isNotBlank() }) {
            return null
        }
        val count = messages.sumOf { it.aggregateCount?.coerceAtLeast(1) ?: 1 }
        val sender = messages.mapNotNull { it.sender }.distinct().singleOrNull()
        return if (sender != null) {
            "${appName}收到来自${sender}的${count}条消息"
        } else {
            "${appName}收到${count}条消息"
        }
    }
}
