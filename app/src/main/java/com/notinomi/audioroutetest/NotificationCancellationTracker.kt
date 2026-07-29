package com.notinomi.audioroutetest

import java.util.LinkedHashMap

/**
 * Cancels notification instances without permanently poisoning a reusable Android notification
 * key. A removal only applies through the removed StatusBarNotification's post time.
 */
class NotificationCancellationTracker(
    private val maxEntries: Int = 512,
) {
    private val removedThroughByKey = LinkedHashMap<String, Long>()

    init {
        require(maxEntries > 0)
    }

    @Synchronized
    fun markRemoved(notificationKey: String, postedAtMillis: Long) {
        if (notificationKey.isBlank() || postedAtMillis <= 0L) return
        val previousCutoff = removedThroughByKey.remove(notificationKey)
        removedThroughByKey[notificationKey] =
            maxOf(previousCutoff ?: Long.MIN_VALUE, postedAtMillis)
        trim()
    }

    @Synchronized
    fun isRemoved(notificationKey: String, postedAtMillis: Long): Boolean {
        val cutoff = removedThroughByKey[notificationKey] ?: return false
        return postedAtMillis > 0L && postedAtMillis <= cutoff
    }

    fun isRemoved(message: NotificationMessage): Boolean =
        isRemoved(message.notificationKey, message.postedAtMillis)

    @Synchronized
    fun clear() {
        removedThroughByKey.clear()
    }

    @Synchronized
    fun size(): Int = removedThroughByKey.size

    private fun trim() {
        while (removedThroughByKey.size > maxEntries) {
            val oldestKey = removedThroughByKey.keys.firstOrNull() ?: return
            removedThroughByKey.remove(oldestKey)
        }
    }
}
