package com.notinomi.audioroutetest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationMessageParserTest {
    @Test
    fun normalizeText_collapsesWhitespaceAndRemovesInvisibleFormatting() {
        val result = NotificationMessageParser.normalizeText(
            "  张三\u200B\n\t发来   一条消息  ",
        )

        assertEquals("张三 发来 一条消息", result)
    }

    @Test
    fun normalizeText_returnsNullForBlankInput() {
        assertNull(NotificationMessageParser.normalizeText(" \n\t "))
        assertNull(NotificationMessageParser.normalizeText(null))
    }

    @Test
    fun splitLeadingSender_supportsChineseAndAsciiColon() {
        assertEquals(
            "小明" to "今晚见",
            NotificationMessageParser.splitLeadingSender("小明： 今晚见"),
        )
        assertEquals(
            "Alice" to "hello",
            NotificationMessageParser.splitLeadingSender("Alice: hello"),
        )
    }

    @Test
    fun splitLeadingSender_doesNotTreatUrlAsSender() {
        assertNull(
            NotificationMessageParser.splitLeadingSender(
                "https://example.com/path",
            ),
        )
    }

    @Test
    fun unwrapWeChatAggregate_removesCountBeforeSenderParsing() {
        assertEquals(
            2 to "July: test多条",
            NotificationMessageParser.unwrapWeChatAggregate("[2条]July: test多条"),
        )
        assertEquals(
            12 to "小明：收到",
            NotificationMessageParser.unwrapWeChatAggregate("【 12 条 】 小明：收到"),
        )
        assertEquals(
            null to "单条消息",
            NotificationMessageParser.unwrapWeChatAggregate("单条消息"),
        )
    }

    @Test
    fun buildSpeechText_includesConversationAndSenderWithoutDuplicatingThem() {
        assertEquals(
            "周末出游群，小明说，今晚七点出发",
            NotificationMessageParser.buildSpeechText(
                sender = "小明",
                conversation = "周末出游群",
                content = "今晚七点出发",
            ),
        )
        assertEquals(
            "小明说，收到",
            NotificationMessageParser.buildSpeechText(
                sender = "小明",
                conversation = null,
                content = "收到",
            ),
        )
    }

    @Test
    fun buildSpeechText_makesPureDigitsExplicit() {
        assertEquals(
            "好友1发来消息，内容是数字一",
            NotificationMessageParser.buildSpeechText(
                sender = "好友1",
                conversation = null,
                content = "1",
            ),
        )
        assertEquals(
            "好友发来消息，内容是数字一、二、三",
            NotificationMessageParser.buildSpeechText(
                sender = "好友",
                conversation = null,
                content = "123",
            ),
        )
    }

    @Test
    fun createDedupeKey_isStableForEquivalentWhitespace() {
        val first = NotificationMessageParser.createDedupeKey(
            packageName = "com.tencent.mm",
            conversation = "测试群",
            sender = "小明",
            content = "你好  世界",
            eventTimeMillis = 1234L,
        )
        val second = NotificationMessageParser.createDedupeKey(
            packageName = " COM.TENCENT.MM ",
            conversation = "测试群",
            sender = "小明",
            content = "你好\n世界",
            eventTimeMillis = 1234L,
        )

        assertEquals(first, second)
        assertEquals(32, first.length)
    }

    @Test
    fun createDedupeKey_changesForAnotherMessageTimestamp() {
        val first = NotificationMessageParser.createDedupeKey(
            "com.tencent.mm",
            null,
            "小明",
            "收到",
            100L,
        )
        val second = NotificationMessageParser.createDedupeKey(
            "com.tencent.mm",
            null,
            "小明",
            "收到",
            101L,
        )

        assertNotEquals(first, second)
    }

    @Test
    fun weChatSummaryDetection_onlyRejectsKnownAggregateShape() {
        assertTrue(
            NotificationMessageParser.isLikelyWeChatSummary(
                title = "微信",
                text = "2个联系人发来3条消息",
            ),
        )
        assertFalse(
            NotificationMessageParser.isLikelyWeChatSummary(
                title = "张三",
                text = "2个联系人发来3条消息",
            ),
        )
        assertFalse(
            NotificationMessageParser.isLikelyWeChatSummary(
                title = "微信",
                text = "晚上好",
            ),
        )
    }

    @Test
    fun deduplicator_rejectsSameNotificationUpdateAndBriefCrossKeyDuplicate() {
        val deduplicator = NotificationMessageDeduplicator(
            crossKeyWindowMillis = 2_500L,
        )

        assertTrue(deduplicator.shouldDeliver("key-1", "event-a", 1_000L))
        assertFalse(deduplicator.shouldDeliver("key-1", "event-a", 1_100L))
        assertFalse(deduplicator.shouldDeliver("key-2", "event-a", 1_200L))
        assertTrue(deduplicator.shouldDeliver("key-2", "event-b", 1_300L))
    }

    @Test
    fun deduplicator_allowsEventAfterWindowOrRemoval() {
        val deduplicator = NotificationMessageDeduplicator(
            crossKeyWindowMillis = 100L,
        )

        assertTrue(deduplicator.shouldDeliver("key-1", "event-a", 1_000L))
        assertTrue(deduplicator.shouldDeliver("key-2", "event-a", 1_101L))

        deduplicator.forgetNotification("key-1")
        assertTrue(deduplicator.shouldDeliver("key-1", "event-b", 1_102L))
    }
}
