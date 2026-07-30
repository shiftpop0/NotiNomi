package com.notinomi.audioroutetest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AnnouncementPrivacyPolicyTest {
    @Test
    fun hidesSenderAndContentWithoutSayingPrivacy() {
        val result = AnnouncementPrivacyPolicy.apply(
            message = message(),
            snapshot = snapshot(announceSender = false, announceContent = false),
            appName = "微信",
        )

        assertNull(result.sender)
        assertEquals("", result.content)
        assertEquals("微信收到一条消息", result.speechText)
        assertFalse(result.speechText.contains("隐私"))
    }

    @Test
    fun senderAndContentCanBeControlledIndependently() {
        val senderOnly = AnnouncementPrivacyPolicy.apply(
            message(),
            snapshot(announceSender = true, announceContent = false),
            "微信",
        )
        val contentOnly = AnnouncementPrivacyPolicy.apply(
            message(),
            snapshot(announceSender = false, announceContent = true),
            "微信",
        )

        assertEquals("小明", senderOnly.sender)
        assertEquals("", senderOnly.content)
        assertEquals(null, contentOnly.sender)
        assertEquals("明天九点开会", contentOnly.content)
    }

    @Test
    fun countOnlyBatchUsesNeutralWording() {
        val privateMessage = AnnouncementPrivacyPolicy.apply(
            message(),
            snapshot(announceSender = false, announceContent = false),
            "微信",
        )

        assertEquals(
            "微信收到2条消息",
            AnnouncementPrivacyPolicy.countOnlySpeech(
                listOf(privateMessage, privateMessage.copy(notificationKey = "key-2")),
                "微信",
            ),
        )
    }

    private fun snapshot(
        announceSender: Boolean,
        announceContent: Boolean,
    ) = NotificationPreferences.Snapshot(
        enabled = true,
        lockScreenPolicy = NotificationPreferences.LockScreenPolicy.SKIP,
        allowedPackages = setOf(NotificationPreferences.WECHAT_PACKAGE),
        targetDeviceName = null,
        quietWaitMillis = 2_000,
        maxWaitMillis = 5_000,
        outputMode = NotificationPreferences.OutputMode.CAR,
        replayMissedOnReconnect = false,
        privacyModeEnabled = true,
        announceSenderInPrivacyMode = announceSender,
        announceContentInPrivacyMode = announceContent,
    )

    private fun message() = NotificationMessage(
        packageName = NotificationPreferences.WECHAT_PACKAGE,
        notificationKey = "key",
        notificationId = 1,
        notificationTag = null,
        postedAtMillis = 1,
        messageAtMillis = 1,
        sender = "小明",
        conversation = null,
        content = "明天九点开会",
        speechText = "小明说：明天九点开会",
        dedupeKey = "dedupe",
        source = NotificationMessage.Source.EXTRAS,
    )
}
