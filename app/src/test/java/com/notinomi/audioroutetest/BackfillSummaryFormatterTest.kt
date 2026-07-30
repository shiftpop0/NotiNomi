package com.notinomi.audioroutetest

import org.junit.Assert.assertEquals
import org.junit.Test

class BackfillSummaryFormatterTest {
    @Test
    fun summarizesUnreadCountWithoutMessageContent() {
        assertEquals(
            "微信有3条未看消息，钉钉有2条未看消息",
            BackfillSummaryFormatter.format(listOf("微信" to 3, "钉钉" to 2)),
        )
    }

    @Test
    fun ignoresEmptyCounts() {
        assertEquals(
            "微信有1条未看消息",
            BackfillSummaryFormatter.format(listOf("微信" to 1, "邮件" to 0)),
        )
    }
}
