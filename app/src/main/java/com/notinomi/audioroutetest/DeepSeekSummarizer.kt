package com.notinomi.audioroutetest

import android.content.Context
import kotlinx.coroutines.withTimeoutOrNull

class DeepSeekSummarizer(
    context: Context,
    private val log: TestLog,
    private val client: DeepSeekClient = DeepSeekClient(),
) {
    private val settings = DeepSeekSettings(context.applicationContext)

    suspend fun summarizeOrFallback(
        messages: List<NotificationMessage>,
        fallback: String,
    ): String {
        val snapshot = settings.snapshot()
        val shouldSummarize = messages.size >= 2 ||
            messages.any { it.content.length >= snapshot.longMessageThreshold }
        if (!snapshot.enabled || !snapshot.hasApiKey || !shouldSummarize) return fallback
        val apiKey = settings.readApiKey() ?: return fallback
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
            client.summarize(
                apiKey = apiKey,
                messages = messages,
                systemPrompt = AiPromptPolicy.systemPrompt(
                    style = snapshot.summaryStyle,
                    customInstruction = snapshot.customInstruction,
                ),
            )
        } ?: run {
            log.add("AI", "SUMMARY_FALLBACK reason=timeout messageCount=${messages.size}")
            return fallback
        }
        return result.fold(
            onSuccess = { summary ->
                log.add(
                    "AI",
                    "SUMMARY_COMPLETED model=${DeepSeekSettings.MODEL} " +
                        "messageCount=${messages.size} outputChars=${summary.length} " +
                        "elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}",
                )
                summary
            },
            onFailure = { error ->
                log.add(
                    "AI",
                    "SUMMARY_FALLBACK reason=${error.javaClass.simpleName} " +
                        "messageCount=${messages.size}",
                )
                fallback
            },
        )
    }

    private companion object {
        const val REQUEST_TIMEOUT_MS = 6_500L
    }
}
