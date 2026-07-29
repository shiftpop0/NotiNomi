package com.notinomi.audioroutetest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TestLogTest {
    @Test
    fun logUsesRequiredTimestampAndTagShape() {
        val log = TestLog()

        log.add("TEST-2", "ROUTE_CONFIRMED device=NIO")

        val line = log.lines.value.single()
        assertTrue(line.matches(Regex("""\d{2}:\d{2}:\d{2}\.\d{3} \[TEST-2] .+""")))
        assertTrue(line.endsWith("ROUTE_CONFIRMED device=NIO"))
    }

    @Test
    fun clearRemovesAllLines() {
        val log = TestLog()
        log.add("SYSTEM", "one")
        log.add("SYSTEM", "two")

        log.clear()

        assertEquals(emptyList<String>(), log.lines.value)
    }
}
