package dev.openfreellm.router

import dev.openfreellm.router.data.model.*
import dev.openfreellm.router.engine.BanditScorer
import dev.openfreellm.router.engine.CooldownTracker
import dev.openfreellm.router.engine.PromptCompressor
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneOffset

class BanditAndCompressionTest {

    @Test
    fun decisionClassifierDistinguishesCodeAndShortChat() {
        val codeMsgs = listOf(ChatMessage(id = "1", role = "user", content = "Please debug this Kotlin coroutine stacktrace:\n```kotlin\nval x = 1\n```"))
        assertEquals(RoutingStrategy.SMARTEST, BanditScorer.classifyPromptStrategy(codeMsgs))

        val quickMsgs = listOf(ChatMessage(id = "2", role = "user", content = "What is the capital of New Zealand?"))
        assertEquals(RoutingStrategy.FASTEST, BanditScorer.classifyPromptStrategy(quickMsgs))
    }

    @Test
    fun peakHoursShiftsMixedPresetsButExemptsFastestAndReliable() {
        val peak = PeakHoursConfig(enabled = true, startHour = 18, endHour = 6, timezoneId = "UTC")
        val peakTime = ZonedDateTime.of(2026, 12, 30, 21, 0, 0, 0, ZoneOffset.UTC)
        assertTrue(BanditScorer.isInPeakHours(peak, peakTime))

        val balanced = BanditScorer.presetWeights(RoutingStrategy.BALANCED)!!
        val shifted = BanditScorer.peakAdjustedWeights(balanced, RoutingStrategy.BALANCED, peak, peakTime)
        assertTrue("Reliability weight should increase during peak", shifted.reliability > balanced.reliability)
        assertTrue("Speed weight should decrease during peak", shifted.speed < balanced.speed)

        val fastest = BanditScorer.presetWeights(RoutingStrategy.FASTEST)!!
        val fastestAfter = BanditScorer.peakAdjustedWeights(fastest, RoutingStrategy.FASTEST, peak, peakTime)
        assertEquals(fastest.speed, fastestAfter.speed, 1e-6)
    }

    @Test
    fun headroomGuardrailDemotesNearlyExhaustedModels() {
        val model = LlmModel(platform = "groq", modelId = "llama-3.3-70b", displayName = "Llama 70B", rpdLimit = 100)
        val freshStats = ModelStats(modelFullKey = model.fullKey, requestsToday = 10)
        val nearlyOutStats = ModelStats(modelFullKey = model.fullKey, requestsToday = 98)

        val freshFactor = BanditScorer.computeHeadroomFactor(model, freshStats)
        val lowFactor = BanditScorer.computeHeadroomFactor(model, nearlyOutStats)

        assertEquals(1.0, freshFactor, 1e-6)
        assertTrue("Nearly exhausted model must be demoted", lowFactor < 0.4)
    }

    @Test
    fun cooldownTrackerBacksOffAndClearsOnSuccess() {
        val tracker = CooldownTracker()
        val now = 1_000_000L
        tracker.recordFailure(keyId = 1L, modelFullKey = "groq/m1", statusCode = 429, nowMs = now)
        assertTrue(tracker.isCoolingDown(1L, "groq/m1", now + 5_000L))
        assertFalse(tracker.isCoolingDown(1L, "groq/m1", now + 40_000L))

        tracker.recordFailure(keyId = 1L, modelFullKey = "groq/m1", statusCode = 429, nowMs = now)
        tracker.recordSuccess(1L, "groq/m1")
        assertFalse(tracker.isCoolingDown(1L, "groq/m1", now + 1000L))
    }

    @Test
    fun promptCompressorDeduplicatesLinesAndPreservesCodeFences() {
        val repeatedLogs = (1..12).joinToString("\n") { "INFO 2026-12-30 connection timeout waiting for upstream socket" }
        val text = "Hello    world\n\n\n\n```python\ndef   keep_spaces():\n    return   42\n```\n$repeatedLogs"
        val result = PromptCompressor.compress(listOf(ChatMessage(id = "u1", role = "user", content = text)))

        assertTrue("Should save tokens", result.savedTokens > 0)
        val out = result.messages.first().content
        assertTrue("Code fence interior must be preserved verbatim", out.contains("def   keep_spaces():\n    return   42"))
        assertTrue("Repeated lines should be collapsed", out.contains("repeated"))
    }
}
