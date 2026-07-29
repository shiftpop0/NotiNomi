package com.notinomi.audioroutetest

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCancellationTrackerTest {
    @Test
    fun removedInstanceIsCancelled() {
        val tracker = NotificationCancellationTracker()

        tracker.markRemoved(KEY, postedAtMillis = 100L)

        assertTrue(tracker.isRemoved(KEY, postedAtMillis = 100L))
        assertTrue(tracker.isRemoved(KEY, postedAtMillis = 99L))
    }

    @Test
    fun laterNotificationReusingSameKeyIsNotCancelled() {
        val tracker = NotificationCancellationTracker()
        tracker.markRemoved(KEY, postedAtMillis = 100L)

        assertFalse(tracker.isRemoved(KEY, postedAtMillis = 101L))
        assertFalse(tracker.isRemoved(KEY, postedAtMillis = 200L))
    }

    @Test
    fun delayedOlderRemovalDoesNotCancelNewerGeneration() {
        val tracker = NotificationCancellationTracker()

        tracker.markRemoved(KEY, postedAtMillis = 100L)

        assertFalse(tracker.isRemoved(KEY, postedAtMillis = 200L))
    }

    @Test
    fun cutoffNeverMovesBackwards() {
        val tracker = NotificationCancellationTracker()
        tracker.markRemoved(KEY, postedAtMillis = 300L)
        tracker.markRemoved(KEY, postedAtMillis = 100L)

        assertTrue(tracker.isRemoved(KEY, postedAtMillis = 250L))
        assertFalse(tracker.isRemoved(KEY, postedAtMillis = 301L))
    }

    @Test
    fun invalidRemovalCannotPoisonAKey() {
        val tracker = NotificationCancellationTracker()

        tracker.markRemoved(KEY, postedAtMillis = 0L)
        tracker.markRemoved("", postedAtMillis = 100L)

        assertFalse(tracker.isRemoved(KEY, postedAtMillis = 1L))
    }

    @Test
    fun oldestCutoffIsEvictedAtCapacity() {
        val tracker = NotificationCancellationTracker(maxEntries = 2)
        tracker.markRemoved("first", postedAtMillis = 100L)
        tracker.markRemoved("second", postedAtMillis = 100L)
        tracker.markRemoved("third", postedAtMillis = 100L)

        assertFalse(tracker.isRemoved("first", postedAtMillis = 100L))
        assertTrue(tracker.isRemoved("second", postedAtMillis = 100L))
        assertTrue(tracker.isRemoved("third", postedAtMillis = 100L))
    }

    private companion object {
        const val KEY = "0|com.tencent.mm|100|conversation|user"
    }
}
