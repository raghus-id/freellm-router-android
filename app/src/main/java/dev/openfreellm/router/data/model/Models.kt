package dev.openfreellm.router.data.model

import kotlinx.serialization.Serializable

enum class ProviderProtocol {
    OPENAI_COMPAT,
    GOOGLE_GEMINI,
    CLOUDFLARE_WORKERS_AI,
    COHERE_COMPAT
}

data class ProviderSpec(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPAT,
    val keyless: Boolean = false,
    val signupUrl: String = "",
    val freeTierSummary: String = "",
    val monthlyTokenEstimateMillions: Long = 0L,
    val extraHeaders: Map<String, String> = emptyMap(),
    val timeoutMs: Long = 60_000L,
    val keyPrefixHints: List<String> = emptyList(),
    val validateUrl: String? = null
)

enum class ModelSource {
    CATALOG,
    DISCOVERED,
    CUSTOM
}

@Serializable
data class LlmModel(
    val id: Long = 0L,
    val platform: String,
    val modelId: String,
    val displayName: String,
    val intelligenceRank: Int = 5,
    val speedRank: Int = 5,
    val sizeLabel: String = "Large",
    val rpmLimit: Int? = null,
    val rpdLimit: Int? = null,
    val tpmLimit: Int? = null,
    val tpdLimit: Int? = null,
    val monthlyTokenBudget: String = "~10M",
    val contextWindow: Int = 128_000,
    val enabled: Boolean = true,
    val supportsVision: Boolean = false,
    val supportsTools: Boolean = true,
    val supportsReasoning: Boolean = false,
    val priority: Int = 100,
    val source: ModelSource = ModelSource.CATALOG
) {
    val fullKey: String get() = "$platform/$modelId"
}

enum class KeyStatus {
    HEALTHY,
    RATE_LIMITED,
    INVALID,
    ERROR,
    UNKNOWN
}

data class ApiKeyRecord(
    val id: Long = 0L,
    val platform: String,
    val label: String,
    val encryptedKey: String,
    val maskedKey: String,
    val baseUrl: String? = null,
    val status: KeyStatus = KeyStatus.UNKNOWN,
    val enabled: Boolean = true,
    val keyless: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastCheckedAtMs: Long? = null,
    val lastError: String? = null,
    val monthlyRequestCap: Int = 0,
    val monthlyTokenCap: Long = 0L,
    val dailyRequestCap: Int = 0,
    val dailyTokenCap: Long = 0L
)

@Serializable
enum class RoutingStrategy(val id: String, val label: String, val description: String) {
    BALANCED("balanced", "Balanced", "50% Reliability · 25% Speed · 25% Intelligence"),
    SMARTEST("smartest", "Smartest", "55% Intelligence · 35% Reliability · 10% Speed"),
    FASTEST("fastest", "Fastest", "55% Speed · 35% Reliability · 10% Intelligence"),
    RELIABLE("reliable", "Reliable", "70% Reliability · 15% Speed · 15% Intelligence"),
    PRIORITY("priority", "Manual Chain", "Strict user-ordered fallback priority"),
    CUSTOM("custom", "Custom Weights", "Your own custom Reliability / Speed / Intelligence mix"),
    DECISION("decision", "Auto-Decision", "Inspects prompt intent (code/reasoning/chat) per request");

    companion object {
        fun fromId(raw: String): RoutingStrategy =
            entries.firstOrNull { it.id.equals(raw.trim(), ignoreCase = true) } ?: BALANCED
    }
}

@Serializable
enum class KeySelectionStrategy(val id: String, val label: String) {
    AUTO("auto", "Smart (Bandit)"),
    ROUND_ROBIN("round-robin", "Round Robin"),
    LEAST_REMAINING("least-remaining", "Quota-Aware");

    companion object {
        fun fromId(raw: String): KeySelectionStrategy =
            entries.firstOrNull { it.id.equals(raw.trim(), ignoreCase = true) } ?: AUTO
    }
}

@Serializable
data class RoutingWeights(
    val reliability: Double = 0.50,
    val speed: Double = 0.25,
    val intelligence: Double = 0.25
) {
    fun normalized(): RoutingWeights {
        val sum = (reliability + speed + intelligence).coerceAtLeast(0.0001)
        return RoutingWeights(
            reliability = reliability / sum,
            speed = speed / sum,
            intelligence = intelligence / sum
        )
    }
}

@Serializable
data class PeakHoursConfig(
    val enabled: Boolean = false,
    val startHour: Int = 18,
    val endHour: Int = 6,
    val timezoneId: String = "UTC"
)

@Serializable
data class RoutingProfile(
    val id: Long = 0L,
    val name: String,
    val description: String = "",
    val strategyOverride: RoutingStrategy? = null,
    val modelKeys: List<String> = emptyList(),
    val requireVision: Boolean = false,
    val requireTools: Boolean = false
)

data class ModelStats(
    val modelFullKey: String,
    val totalRequests: Int = 0,
    val successes: Int = 0,
    val rateLimitHits: Int = 0,
    val avgLatencyMs: Double = 1500.0,
    val avgTtftMs: Double = 600.0,
    val tokensUsedToday: Long = 0L,
    val requestsToday: Int = 0,
    val requestsLastMinute: Int = 0,
    val tokensLastMinute: Long = 0L
) {
    val successRate: Double
        get() = if (totalRequests == 0) 0.85 else successes.toDouble() / totalRequests.toDouble()
}

data class RequestLogEntry(
    val id: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis(),
    val platform: String,
    val modelId: String,
    val displayName: String,
    val keyLabel: String = "",
    val statusCode: Int = 200,
    val success: Boolean = true,
    val latencyMs: Long = 0L,
    val ttftMs: Long = 0L,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val compressionSavedTokens: Int = 0,
    val strategyUsed: String = "balanced",
    val failoverCount: Int = 0,
    val errorMessage: String? = null,
    val clientSurface: String = "playground"
)

@Serializable
data class ChatAttachment(
    val name: String,
    val mimeType: String,
    val isImage: Boolean,
    val contentOrBase64: String
)

@Serializable
data class FusionDraft(
    val platform: String,
    val modelId: String,
    val displayName: String,
    val content: String,
    val latencyMs: Long,
    val error: String? = null
)

@Serializable
data class ChatMessage(
    val id: String,
    val role: String, // system, user, assistant
    val content: String,
    val reasoningContent: String? = null,
    val attachments: List<ChatAttachment> = emptyList(),
    val routedVia: String? = null,
    val latencyMs: Long? = null,
    val ttftMs: Long? = null,
    val totalTokens: Int? = null,
    val compressionSavedTokens: Int? = null,
    val fusionDrafts: List<FusionDraft> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
)

data class ChatConversation(
    val id: String,
    val title: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val stickyModelKey: String? = null,
    val stickyExpiresAtMs: Long = 0L
)

data class RouterSettings(
    val strategy: RoutingStrategy = RoutingStrategy.BALANCED,
    val customWeights: RoutingWeights = RoutingWeights(),
    val keySelection: KeySelectionStrategy = KeySelectionStrategy.AUTO,
    val peakHours: PeakHoursConfig = PeakHoursConfig(),
    val exploreEnabled: Boolean = true,
    val compressionEnabled: Boolean = true,
    val fusionEnabled: Boolean = false,
    val fusionPanelSize: Int = 3,
    val stickySessionMinutes: Int = 30,
    val contextHandoffEnabled: Boolean = true,
    val gatewayPort: Int = 3001,
    val gatewayBindLan: Boolean = false,
    val gatewayWakeLock: Boolean = true,
    val unifiedApiKey: String = "freellmapi-android-local",
    val remoteServerMode: Boolean = false,
    val remoteServerUrl: String = "http://192.168.1.100:3001",
    val remoteApiKey: String = "",
    val customCatalogFeedUrl: String = "https://api.freellmapi.co/v1/latest",
    val lastCatalogSyncMs: Long = 0L,
    val lastCatalogVersion: String = "2026.12.bundled",
    val themeMode: String = "light" // light, dark, system
)

data class CompressionResult(
    val messages: List<ChatMessage>,
    val originalEstimatedTokens: Int,
    val compressedEstimatedTokens: Int,
    val appliedPasses: List<String>
) {
    val savedTokens: Int get() = (originalEstimatedTokens - compressedEstimatedTokens).coerceAtLeast(0)
    val savedPercent: Int
        get() = if (originalEstimatedTokens <= 0) 0 else ((savedTokens * 100.0) / originalEstimatedTokens).toInt()
}
