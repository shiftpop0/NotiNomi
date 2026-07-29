package com.notinomi.audioroutetest

import android.os.SystemClock
import java.util.LinkedHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class AnnouncementBatch(
    val groupKey: String,
    val messages: List<NotificationMessage>,
    val sealedReason: String,
)

/**
 * Collects messages per conversation. The quiet timer restarts on every message while the maximum
 * timer always runs from the first message, so a busy conversation can never wait indefinitely.
 */
class MessageBatchAccumulator(
    private val scope: CoroutineScope,
    private val timingProvider: () -> Timing,
    private val onBatchReady: (AnnouncementBatch) -> Unit,
) {
    data class Timing(
        val quietWaitMillis: Long,
        val maxWaitMillis: Long,
    ) {
        init {
            require(quietWaitMillis >= 0L)
            require(maxWaitMillis >= quietWaitMillis)
        }

        fun closesAt(firstAtMillis: Long, lastAtMillis: Long): Long =
            minOf(lastAtMillis + quietWaitMillis, firstAtMillis + maxWaitMillis)
    }

    private data class OpenGroup(
        val key: String,
        val firstAtMillis: Long,
        val messages: MutableList<NotificationMessage>,
        var quietJob: Job? = null,
        var maximumJob: Job? = null,
    )

    private val groups = LinkedHashMap<String, OpenGroup>()
    private var closed = false

    fun submit(message: NotificationMessage) {
        if (closed) return
        val key = groupKey(message)
        val now = SystemClock.elapsedRealtime()
        val timing = timingProvider()
        val group = groups[key] ?: OpenGroup(
            key = key,
            firstAtMillis = now,
            messages = mutableListOf(),
        ).also { created ->
            groups[key] = created
            created.maximumJob = scope.launch {
                delay(timing.maxWaitMillis)
                seal(key, "maximum_wait")
            }
        }
        group.messages += message
        group.quietJob?.cancel()
        group.quietJob = scope.launch {
            delay(timing.quietWaitMillis)
            seal(key, "quiet_wait")
        }
        if (group.messages.size >= MAX_MESSAGES_PER_BATCH) {
            seal(key, "message_limit")
        }
    }

    fun close() {
        closed = true
        groups.values.forEach {
            it.quietJob?.cancel()
            it.maximumJob?.cancel()
        }
        groups.clear()
    }

    private fun seal(key: String, reason: String) {
        val group = groups.remove(key) ?: return
        group.quietJob?.cancel()
        group.maximumJob?.cancel()
        if (group.messages.isNotEmpty()) {
            onBatchReady(
                AnnouncementBatch(
                    groupKey = group.key,
                    messages = group.messages.toList(),
                    sealedReason = reason,
                ),
            )
        }
    }

    companion object {
        const val MAX_MESSAGES_PER_BATCH = 10

        fun groupKey(message: NotificationMessage): String = listOf(
            message.packageName,
            message.conversation ?: message.sender ?: message.notificationKey,
        ).joinToString("\u001F")
    }
}
