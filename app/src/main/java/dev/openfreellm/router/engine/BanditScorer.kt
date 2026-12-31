package dev.openfreellm.router.engine

import dev.openfreellm.router.data.model.*
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Port of FreeLLMAPI's normalized convex bandit router (`server/src/services/scoring.ts`).
 *
 *   base = w_rel * reliability + w_speed * speed + w_intel * intelligence
 *   effective = base * headroomFactor * rateLimitFactor
 */
object BanditScorer {

    private const val PEAK_SPEED_TO_RELIABILITY = 0.6
    private const val HEADROOM_RAMP_START = 0.20
    private const val HEADROOM_FLOOR = 0.15

    fun presetWeights(strategy: RoutingStrategy, custom: RoutingWeights = RoutingWeights()): RoutingWeights? {
        return when (strategy) {
            RoutingStrategy.PRIORITY -> null
            RoutingStrategy.BALANCED -> RoutingWeights(0.50, 0.25, 0.25)
            RoutingStrategy.SMARTEST -> RoutingWeights(0.35, 0.10, 0.55)
            RoutingStrategy.FASTEST -> RoutingWeights(0.35, 0.55, 0.10)
            RoutingStrategy.RELIABLE -> RoutingWeights(0.70, 0.15, 0.15)
            RoutingStrategy.CUSTOM -> custom.normalized()
            RoutingStrategy.DECISION -> RoutingWeights(0.50, 0.25, 0.25)
        }
    }

    /**
     * Heuristic decision classifier for the `decision` strategy:
     * picks SMARTEST for coding/reasoning/long prompts, FASTEST for brief quick lookups,
     * and BALANCED for general chat.
     */
    fun classifyPromptStrategy(messages: List<ChatMessage>): RoutingStrategy {
        val lastUser = messages.lastOrNull { it.role == "user" }?.content.orEmpty()
        val lower = lastUser.lowercase()
        val codeSignals = listOf(
            "```", "function ", "class ", "kotlin", "python", "typescript", "sql",
            "algorithm", "debug", "refactor", "stacktrace", "exception", "compile",
            "regex", "architecture", "prove", "derive", "analyze", "step by step"
        )
        if (lastUser.length > 600 || codeSignals.any { it in lower }) {
            return RoutingStrategy.SMARTEST
        }
        if (lastUser.length < 80 && messages.size <= 3) {
            return RoutingStrategy.FASTEST
        }
        return RoutingStrategy.BALANCED
    }

    fun isInPeakHours(config: PeakHoursConfig, now: ZonedDateTime = ZonedDateTime.now()): Boolean {
        if (!config.enabled) return false
        val zone = runCatching { ZoneId.of(config.timezoneId) }.getOrDefault(ZoneId.of("UTC"))
        val hour = now.withZoneSameInstant(zone).hour
        val start = config.startHour.coerceIn(0, 23)
        val end = config.endHour.coerceIn(0, 23)
        return if (start <= end) {
            hour in start until end
        } else {
            hour >= start || hour < end
        }
    }

    fun peakAdjustedWeights(
        weights: RoutingWeights,
        strategy: RoutingStrategy,
        peakHours: PeakHoursConfig,
        now: ZonedDateTime = ZonedDateTime.now()
    ): RoutingWeights {
        if (strategy == RoutingStrategy.FASTEST || strategy == RoutingStrategy.RELIABLE) return weights
        if (!isInPeakHours(peakHours, now)) return weights
        val shifted = weights.speed * PEAK_SPEED_TO_RELIABILITY
        return RoutingWeights(
            reliability = weights.reliability + shifted,
            speed = weights.speed - shifted,
            intelligence = weights.intelligence
        ).normalized()
    }

    fun scoreModel(
        model: LlmModel,
        stats: ModelStats?,
        strategy: RoutingStrategy,
        customWeights: RoutingWeights,
        peakHours: PeakHoursConfig,
        explore: Boolean = true,
        random: Random = Random.Default
    ): Double {
        val rawWeights = presetWeights(strategy, customWeights)
            ?: return (1000.0 - model.priority).coerceAtLeast(1.0) / 1000.0

        val weights = peakAdjustedWeights(rawWeights, strategy, peakHours)

        // 1. Reliability score via Beta posterior (Thompson sampling if explore=true)
        val alpha = 4.0 + (stats?.successes ?: 0)
        val failures = (stats?.totalRequests ?: 0) - (stats?.successes ?: 0)
        val beta = 1.0 + failures.coerceAtLeast(0)
        val reliability = if (explore) {
            sampleBeta(alpha, beta, random)
        } else {
            alpha / (alpha + beta)
        }

        // 2. Speed score normalized [0, 1] from live latency + static speedRank
        val staticSpeed = (1.0 - ((model.speedRank.coerceIn(1, 15) - 1) / 14.0)).coerceIn(0.1, 1.0)
        val speed = if (stats != null && stats.totalRequests >= 2) {
            val latScore = (1.0 / (1.0 + (stats.avgLatencyMs / 4000.0))).coerceIn(0.05, 1.0)
            0.65 * latScore + 0.35 * staticSpeed
        } else {
            staticSpeed
        }

        // 3. Intelligence score normalized [0, 1] from intelligenceRank (1 = strongest)
        val intelligence = (1.0 - ((model.intelligenceRank.coerceIn(1, 15) - 1) / 14.0)).coerceIn(0.1, 1.0)

        val base = weights.reliability * reliability +
            weights.speed * speed +
            weights.intelligence * intelligence

        // 4. Headroom guardrail (protects models nearing RPM/RPD/TPM/TPD limits)
        val headroomFactor = computeHeadroomFactor(model, stats)

        // 5. Rate-limit guardrail (demotes models actively hitting 429s)
        val rateLimitFactor = if (stats != null && stats.totalRequests > 0) {
            val rlRate = stats.rateLimitHits.toDouble() / stats.totalRequests.toDouble()
            (1.0 - 0.7 * rlRate).coerceIn(0.2, 1.0)
        } else {
            1.0
        }

        return (base * headroomFactor * rateLimitFactor).coerceIn(0.0, 1.0)
    }

    fun computeHeadroomFactor(model: LlmModel, stats: ModelStats?): Double {
        if (stats == null) return 1.0
        var minRemainingRatio = 1.0
        model.rpmLimit?.takeIf { it > 0 }?.let { limit ->
            val rem = ((limit - stats.requestsLastMinute).toDouble() / limit).coerceIn(0.0, 1.0)
            if (rem < minRemainingRatio) minRemainingRatio = rem
        }
        model.rpdLimit?.takeIf { it > 0 }?.let { limit ->
            val rem = ((limit - stats.requestsToday).toDouble() / limit).coerceIn(0.0, 1.0)
            if (rem < minRemainingRatio) minRemainingRatio = rem
        }
        model.tpmLimit?.takeIf { it > 0 }?.let { limit ->
            val rem = ((limit - stats.tokensLastMinute).toDouble() / limit).coerceIn(0.0, 1.0)
            if (rem < minRemainingRatio) minRemainingRatio = rem
        }
        model.tpdLimit?.takeIf { it > 0 }?.let { limit ->
            val rem = ((limit - stats.tokensUsedToday).toDouble() / limit).coerceIn(0.0, 1.0)
            if (rem < minRemainingRatio) minRemainingRatio = rem
        }
        if (minRemainingRatio >= HEADROOM_RAMP_START) return 1.0
        val frac = (minRemainingRatio / HEADROOM_RAMP_START).coerceIn(0.0, 1.0)
        return HEADROOM_FLOOR + (1.0 - HEADROOM_FLOOR) * frac
    }

    /** Marsaglia-Tsang Gamma sampler for Beta(alpha, beta) Thompson Sampling. */
    internal fun sampleBeta(alpha: Double, beta: Double, random: Random): Double {
        val x = sampleGamma(alpha.coerceAtLeast(0.5), random)
        val y = sampleGamma(beta.coerceAtLeast(0.5), random)
        return if (x + y <= 0.0) 0.5 else (x / (x + y)).coerceIn(0.0, 1.0)
    }

    private fun sampleGamma(shape: Double, random: Random): Double {
        if (shape < 1.0) {
            val u = random.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)
            return sampleGamma(shape + 1.0, random) * u.pow(1.0 / shape)
        }
        val d = shape - 1.0 / 3.0
        val c = 1.0 / sqrt(9.0 * d)
        while (true) {
            val z = nextGaussian(random)
            val v = (1.0 + c * z).let { it * it * it }
            if (v <= 0.0) continue
            val u = random.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)
            if (u < 1.0 - 0.0331 * z * z * z * z) return d * v
            if (ln(u) < 0.5 * z * z + d * (1.0 - v + ln(v))) return d * v
        }
    }

    private fun nextGaussian(random: Random): Double {
        val u1 = random.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)
        val u2 = random.nextDouble()
        return sqrt(-2.0 * ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)
    }
}

/**
 * In-memory cooldown tracker implementing exponential backoff on 429/5xx failures
 * per (keyId, modelFullKey) pair.
 */
class CooldownTracker {
    data class CooldownState(
        val expiresAtMs: Long,
        val strikeCount: Int,
        val reason: String
    )

    private val cooldowns = ConcurrentHashMap<String, CooldownState>()

    private fun key(keyId: Long, modelFullKey: String) = "$keyId::$modelFullKey"

    fun isCoolingDown(keyId: Long, modelFullKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val state = cooldowns[key(keyId, modelFullKey)] ?: return false
        if (nowMs >= state.expiresAtMs) {
            cooldowns.remove(key(keyId, modelFullKey))
            return false
        }
        return true
    }

    fun remainingMs(keyId: Long, modelFullKey: String, nowMs: Long = System.currentTimeMillis()): Long {
        val state = cooldowns[key(keyId, modelFullKey)] ?: return 0L
        return (state.expiresAtMs - nowMs).coerceAtLeast(0L)
    }

    fun recordFailure(
        keyId: Long,
        modelFullKey: String,
        statusCode: Int,
        retryAfterSec: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val k = key(keyId, modelFullKey)
        val prev = cooldowns[k]
        val strikes = (prev?.strikeCount ?: 0) + 1
        val durationMs = when {
            retryAfterSec != null && retryAfterSec > 0 -> (retryAfterSec * 1000L).coerceAtMost(3_600_000L)
            statusCode == 429 -> (30_000L * (1L shl (strikes - 1).coerceAtMost(5))).coerceAtMost(1_800_000L)
            statusCode in 500..599 -> (15_000L * (1L shl (strikes - 1).coerceAtMost(4))).coerceAtMost(300_000L)
            statusCode == 401 || statusCode == 403 -> 600_000L
            else -> 20_000L
        }
        cooldowns[k] = CooldownState(
            expiresAtMs = nowMs + durationMs,
            strikeCount = strikes,
            reason = "HTTP $statusCode"
        )
    }

    fun recordSuccess(keyId: Long, modelFullKey: String) {
        cooldowns.remove(key(keyId, modelFullKey))
    }

    fun activeCooldowns(nowMs: Long = System.currentTimeMillis()): Map<String, CooldownState> {
        return cooldowns.filterValues { it.expiresAtMs > nowMs }
    }

    fun clearAll() = cooldowns.clear()
}
