package dev.openfreellm.router.engine

import dev.openfreellm.router.data.model.ChatMessage
import dev.openfreellm.router.data.model.CompressionResult
import java.util.UUID

/**
 * Opt-in fail-open prompt compression pipeline inspired by FreeLLMAPI's compression engine.
 * Preserves code blocks, system prompts, and recent turns while deduplicating repeated lines,
 * compacting verbose JSON/whitespace, and trimming stale history to stretch free-tier token quotas.
 */
object PromptCompressor {

    fun estimateTokens(text: String): Int = ((text.length + 3) / 4).coerceAtLeast(1)

    fun estimateMessagesTokens(messages: List<ChatMessage>): Int =
        messages.sumOf { estimateTokens(it.content) + 4 }

    fun compress(
        messages: List<ChatMessage>,
        maxHistoryMessages: Int = 18,
        targetTokenBudget: Int = 12_000
    ): CompressionResult {
        if (messages.isEmpty()) {
            return CompressionResult(messages, 0, 0, emptyList())
        }
        val originalTokens = estimateMessagesTokens(messages)
        val appliedPasses = mutableListOf<String>()
        var current = messages

        // Pass 1: Normalize redundant whitespace outside fenced code blocks
        val wsCompacted = current.map { msg ->
            if (msg.attachments.isNotEmpty() || msg.content.length < 120) msg
            else {
                val next = compactOutsideCodeFences(msg.content)
                if (next.length < msg.content.length) msg.copy(content = next) else msg
            }
        }
        if (estimateMessagesTokens(wsCompacted) < estimateMessagesTokens(current)) {
            appliedPasses += "whitespace-compact"
            current = wsCompacted
        }

        // Pass 2: Deduplicate repeated consecutive lines (common in logs/stacktraces/tool output)
        val deduped = current.map { msg ->
            val next = deduplicateRepeatedLines(msg.content)
            if (next.length < msg.content.length) msg.copy(content = next) else msg
        }
        if (estimateMessagesTokens(deduped) < estimateMessagesTokens(current)) {
            appliedPasses += "line-dedup"
            current = deduped
        }

        // Pass 3: Trim stale middle turns while preserving system prompts and recent context
        val afterPass2Tokens = estimateMessagesTokens(current)
        if (current.size > maxHistoryMessages || afterPass2Tokens > targetTokenBudget) {
            val systemMsgs = current.filter { it.role == "system" }
            val nonSystem = current.filter { it.role != "system" }
            val keepRecent = 8.coerceAtMost(nonSystem.size)
            if (nonSystem.size > keepRecent) {
                val dropped = nonSystem.dropLast(keepRecent)
                val recent = nonSystem.takeLast(keepRecent)
                val summaryLines = dropped.takeLast(6).map { m ->
                    val snippet = m.content.replace("\n", " ").trim().take(120)
                    "- ${m.role}: $snippet"
                }
                val handoffMsg = ChatMessage(
                    id = "compressed-${UUID.randomUUID()}",
                    role = "system",
                    content = "[Compressed earlier context (${dropped.size} turns omitted):\n${summaryLines.joinToString("\n")}\n]"
                )
                val trimmed = systemMsgs + handoffMsg + recent
                if (estimateMessagesTokens(trimmed) < afterPass2Tokens) {
                    appliedPasses += "stale-context-trim"
                    current = trimmed
                }
            }
        }

        val finalTokens = estimateMessagesTokens(current)
        return CompressionResult(
            messages = current,
            originalEstimatedTokens = originalTokens,
            compressedEstimatedTokens = finalTokens,
            appliedPasses = appliedPasses
        )
    }

    private fun compactOutsideCodeFences(text: String): String {
        val parts = text.split("```")
        if (parts.size == 1) {
            return compactProse(text)
        }
        return parts.mapIndexed { idx, segment ->
            if (idx % 2 == 0) compactProse(segment) else segment
        }.joinToString("```")
    }

    private fun compactProse(text: String): String {
        return text
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .trim()
    }

    private fun deduplicateRepeatedLines(text: String): String {
        val lines = text.lines()
        if (lines.size < 6) return text
        val out = mutableListOf<String>()
        var prev: String? = null
        var repeatCount = 0

        fun flushRepeat() {
            if (repeatCount > 1) {
                out += "[... previous line repeated $repeatCount more times ...]"
            }
            repeatCount = 0
        }

        for (line in lines) {
            val normalized = line.trim()
            if (normalized.length >= 16 && normalized == prev) {
                repeatCount++
            } else {
                flushRepeat()
                out += line
                prev = normalized
            }
        }
        flushRepeat()
        return out.joinToString("\n")
    }
}
