package com.notinomi.audioroutetest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MessageBatchAccumulatorTest {
    @Test
    fun closesAt_usesQuietDeadlineWhenConversationStops() {
        val timing = MessageBatchAccumulator.Timing(
            quietWaitMillis = 2_000L,
            maxWaitMillis = 5_000L,
        )

        assertEquals(3_000L, timing.closesAt(firstAtMillis = 0L, lastAtMillis = 1_000L))
    }

    @Test
    fun closesAt_capsContinuouslyUpdatedConversationAtMaximumWait() {
        val timing = MessageBatchAccumulator.Timing(
            quietWaitMillis = 2_000L,
            maxWaitMillis = 5_000L,
        )

        assertEquals(5_000L, timing.closesAt(firstAtMillis = 0L, lastAtMillis = 4_500L))
    }

    @Test
    fun timing_rejectsMaximumShorterThanQuietWait() {
        assertThrows(IllegalArgumentException::class.java) {
            MessageBatchAccumulator.Timing(
                quietWaitMillis = 5_000L,
                maxWaitMillis = 2_000L,
            )
        }
    }
}
