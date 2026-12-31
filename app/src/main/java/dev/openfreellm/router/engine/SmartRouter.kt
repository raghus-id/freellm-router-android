package dev.openfreellm.router.engine

import dev.openfreellm.router.data.FreeLlmStore
import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class RouteRequest(
    val modelSpec: String = "auto",
    val messages: List<ChatMessage>,
    val temperature: Double = 0.7,
    val maxTokens: Int? = null,
    val stream: Boolean = false,
    val conversationId: String? = null,
    val clientSurface: String = "playground",
    val forceCompression: Boolean? = null,
    val forceFusion: Boolean? = null
)

data class RouteResult(
    val content: String,
    val reasoningContent: String? = null,
    val routedPlatform: String,
    val routedModelId: String,
    val routedDisplayName: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
    val latencyMs: Long,
    val ttftMs: Long,
    val strategyUsed: String,
    val failoverCount: Int,
    val compressionSavedTokens: Int = 0,
    val fusionDrafts: List<FusionDraft> = emptyList()
) {
    val routedVia: String get() = "$routedPlatform/$routedModelId"
}

/**
 * Core FreeLLMAPI routing engine:
 * - Bandit scoring across 7 strategies + named profiles
 * - Multi-key rotation (auto / round-robin / quota-aware)
 * - Automatic 429/5xx failover with cooldowns
 * - Sticky sessions & mid-conversation context handoff
 * - Opt-in prompt compression
 * - Fusion multi-model parallel synthesis + judge model
 */
class SmartRouter(
    private val store: FreeLlmStore,
    private val providerClient: LlmProviderClient = OkHttpProviderClient(),
    val cooldownTracker: CooldownTracker = CooldownTracker()
) {
    private val roundRobinCounters = ConcurrentHashMap<String, AtomicInteger>()
    private val stickySessions = ConcurrentHashMap<String, Pair<String, Long>>() // convId -> (modelFullKey, expiresAtMs)

    suspend fun routeChat(
        req: RouteRequest,
        onStreamDelta: (suspend (contentDelta: String, reasoningDelta: String?) -> Unit)? = null
    ): RouteResult {
        val settings = store.settings.value

        // Optional Remote FreeLLMAPI Server Companion Mode
        if (settings.remoteServerMode && settings.remoteServerUrl.isNotBlank() && req.clientSurface == "playground") {
            return routeViaRemoteServer(settings, req, onStreamDelta)
        }

        // 1. Prompt Compression (opt-in)
        val useCompression = req.forceCompression ?: settings.compressionEnabled
        val compression = if (useCompression) {
            PromptCompressor.compress(req.messages)
        } else {
            val orig = PromptCompressor.estimateMessagesTokens(req.messages)
            CompressionResult(req.messages, orig, orig, emptyList())
        }

        // 2. Fusion Multi-Model Synthesis Mode
        val isFusion = req.forceFusion == true || req.modelSpec.equals("fusion", ignoreCase = true)
        if (isFusion) {
            return executeFusion(req.copy(messages = compression.messages), compression.savedTokens, onStreamDelta)
        }

        // 3. Resolve strategy, profile, and candidate chain
        val (effectiveStrategy, candidates) = resolveCandidates(
            modelSpec = req.modelSpec,
            messages = compression.messages,
            conversationId = req.conversationId
        )

        if (candidates.isEmpty()) {
            throw IllegalStateException(
                "No enabled models with configured keys match '${req.modelSpec}'. Add a provider key in Vault or enable a keyless provider."
            )
        }

        // 4. Attempt chain with automatic failover & multi-key rotation
        var failoverCount = 0
        var lastError: Throwable? = null
        val previousStickyKey = req.conversationId?.let { stickySessions[it]?.first }

        for ((model, keyList) in candidates) {
            val orderedKeys = orderKeysForModel(model, keyList, settings.keySelection)
            for (keyRecord in orderedKeys) {
                if (cooldownTracker.isCoolingDown(keyRecord.id, model.fullKey)) continue

                val provider = resolveProviderSpec(model.platform, keyRecord.baseUrl) ?: continue
                val rawKey = store.decryptKey(keyRecord)

                // Inject compact context handoff note if a sticky conversation had to fail over to a new model
                val finalMessages = if (
                    settings.contextHandoffEnabled &&
                    previousStickyKey != null &&
                    previousStickyKey != model.fullKey &&
                    compression.messages.size >= 4
                ) {
                    injectContextHandoff(compression.messages, previousStickyKey)
                } else {
                    compression.messages
                }

                try {
                    val callResp = providerClient.complete(
                        provider = provider,
                        model = model,
                        apiKey = rawKey,
                        customBaseUrl = keyRecord.baseUrl,
                        request = ProviderCallRequest(
                            messages = finalMessages,
                            temperature = req.temperature,
                            maxTokens = req.maxTokens,
                            stream = req.stream
                        ),
                        onStreamDelta = onStreamDelta
                    )

                    cooldownTracker.recordSuccess(keyRecord.id, model.fullKey)
                    store.updateKeyStatus(keyRecord.id, KeyStatus.HEALTHY, null)

                    // Update sticky session
                    if (req.conversationId != null && settings.stickySessionMinutes > 0) {
                        val expires = System.currentTimeMillis() + settings.stickySessionMinutes * 60_000L
                        stickySessions[req.conversationId] = model.fullKey to expires
                    }

                    store.recordLog(
                        RequestLogEntry(
                            platform = model.platform,
                            modelId = model.modelId,
                            displayName = model.displayName,
                            keyLabel = keyRecord.label,
                            statusCode = 200,
                            success = true,
                            latencyMs = callResp.latencyMs,
                            ttftMs = callResp.ttftMs,
                            promptTokens = callResp.promptTokens,
                            completionTokens = callResp.completionTokens,
                            totalTokens = callResp.totalTokens,
                            compressionSavedTokens = compression.savedTokens,
                            strategyUsed = effectiveStrategy.id,
                            failoverCount = failoverCount,
                            clientSurface = req.clientSurface
                        )
                    )

                    return RouteResult(
                        content = callResp.content,
                        reasoningContent = callResp.reasoningContent,
                        routedPlatform = model.platform,
                        routedModelId = model.modelId,
                        routedDisplayName = model.displayName,
                        promptTokens = callResp.promptTokens,
                        completionTokens = callResp.completionTokens,
                        totalTokens = callResp.totalTokens,
                        latencyMs = callResp.latencyMs,
                        ttftMs = callResp.ttftMs,
                        strategyUsed = effectiveStrategy.id,
                        failoverCount = failoverCount,
                        compressionSavedTokens = compression.savedTokens
                    )
                } catch (e: Throwable) {
                    lastError = e
                    failoverCount++
                    val statusCode = (e as? ProviderHttpException)?.statusCode ?: 500
                    val retryAfter = (e as? ProviderHttpException)?.retryAfterSeconds
                    cooldownTracker.recordFailure(keyRecord.id, model.fullKey, statusCode, retryAfter)

                    val nextKeyStatus = when (statusCode) {
                        401, 403 -> KeyStatus.INVALID
                        429 -> KeyStatus.RATE_LIMITED
                        else -> KeyStatus.ERROR
                    }
                    store.updateKeyStatus(keyRecord.id, nextKeyStatus, e.message?.take(200))

                    store.recordLog(
                        RequestLogEntry(
                            platform = model.platform,
                            modelId = model.modelId,
                            displayName = model.displayName,
                            keyLabel = keyRecord.label,
                            statusCode = statusCode,
                            success = false,
                            latencyMs = 0L,
                            strategyUsed = effectiveStrategy.id,
                            failoverCount = failoverCount,
                            errorMessage = e.message?.take(240),
                            clientSurface = req.clientSurface
                        )
                    )
                }
            }
        }

        throw IllegalStateException(
            "All candidate providers failed after $failoverCount attempt(s). Last error: ${lastError?.message ?: "No healthy keys available"}"
        )
    }

    /**
     * Fusion Mode: fans the prompt out to 2-4 diverse models in parallel, collects drafts,
     * then asks the strongest available judge model to synthesize one cohesive final answer.
     */
    private suspend fun executeFusion(
        req: RouteRequest,
        compressionSavedTokens: Int,
        onStreamDelta: (suspend (String, String?) -> Unit)?
    ): RouteResult = coroutineScope {
        val settings = store.settings.value
        val panelSize = settings.fusionPanelSize.coerceIn(2, 4)
        val (_, ranked) = resolveCandidates("auto:smartest", req.messages, null, explore = false)

        // Pick diverse panelists (prefer distinct platforms first)
        val distinctPlatform = ranked.distinctBy { it.first.platform }
        val panel = (distinctPlatform + ranked).distinctBy { it.first.fullKey }.take(panelSize)
        if (panel.isEmpty()) {
            throw IllegalStateException("Fusion requires at least 1 configured model/key.")
        }

        val startMs = System.currentTimeMillis()
        val draftJobs = panel.map { (model, keys) ->
            async {
                val key = keys.first()
                val provider = resolveProviderSpec(model.platform, key.baseUrl)
                    ?: return@async FusionDraft(model.platform, model.modelId, model.displayName, "", 0L, "Unknown provider")
                val rawKey = store.decryptKey(key)
                val t0 = System.currentTimeMillis()
                try {
                    val res = providerClient.complete(
                        provider = provider,
                        model = model,
                        apiKey = rawKey,
                        customBaseUrl = key.baseUrl,
                        request = ProviderCallRequest(
                            messages = req.messages,
                            temperature = req.temperature,
                            maxTokens = req.maxTokens,
                            stream = false
                        )
                    )
                    FusionDraft(
                        platform = model.platform,
                        modelId = model.modelId,
                        displayName = model.displayName,
                        content = res.content,
                        latencyMs = res.latencyMs
                    )
                } catch (e: Throwable) {
                    FusionDraft(
                        platform = model.platform,
                        modelId = model.modelId,
                        displayName = model.displayName,
                        content = "",
                        latencyMs = System.currentTimeMillis() - t0,
                        error = e.message?.take(160)
                    )
                }
            }
        }

        val drafts = draftJobs.awaitAll()
        val successfulDrafts = drafts.filter { it.error == null && it.content.isNotBlank() }
        if (successfulDrafts.isEmpty()) {
            throw IllegalStateException("Fusion panel failed: ${drafts.firstOrNull()?.error ?: "all panelists failed"}")
        }
        if (successfulDrafts.size == 1) {
            val only = successfulDrafts.first()
            onStreamDelta?.invoke(only.content, null)
            val elapsed = System.currentTimeMillis() - startMs
            return@coroutineScope RouteResult(
                content = only.content,
                routedPlatform = only.platform,
                routedModelId = only.modelId,
                routedDisplayName = "Fusion (${only.displayName})",
                promptTokens = PromptCompressor.estimateMessagesTokens(req.messages),
                completionTokens = PromptCompressor.estimateTokens(only.content),
                totalTokens = PromptCompressor.estimateMessagesTokens(req.messages) + PromptCompressor.estimateTokens(only.content),
                latencyMs = elapsed,
                ttftMs = elapsed,
                strategyUsed = "fusion",
                failoverCount = drafts.size - 1,
                compressionSavedTokens = compressionSavedTokens,
                fusionDrafts = drafts
            )
        }

        // Synthesize via top-ranked Judge model
        val userPrompt = req.messages.lastOrNull { it.role == "user" }?.content.orEmpty()
        val draftsText = successfulDrafts.mapIndexed { i, d ->
            "### Draft ${i + 1} (${d.displayName}):\n${d.content}"
        }.joinToString("\n\n")

        val judgeMessages = listOf(
            ChatMessage(
                id = "fusion-sys",
                role = "system",
                content = "You are a synthesis judge. Combine the best insights, accuracy, and clarity from the candidate drafts below into one cohesive, authoritative answer. Correct any errors found in individual drafts without mentioning the drafting process unless asked."
            ),
            ChatMessage(
                id = "fusion-user",
                role = "user",
                content = "Original request:\n$userPrompt\n\nCandidate drafts:\n$draftsText"
            )
        )

        val judgeResult = routeChat(
            RouteRequest(
                modelSpec = "auto:smartest",
                messages = judgeMessages,
                temperature = 0.4,
                maxTokens = req.maxTokens,
                stream = req.stream,
                clientSurface = "${req.clientSurface}:fusion-judge",
                forceCompression = false,
                forceFusion = false
            ),
            onStreamDelta = onStreamDelta
        )

        judgeResult.copy(
            routedDisplayName = "Fusion (${successfulDrafts.size} models → ${judgeResult.routedDisplayName})",
            latencyMs = System.currentTimeMillis() - startMs,
            strategyUsed = "fusion",
            compressionSavedTokens = compressionSavedTokens,
            fusionDrafts = drafts
        )
    }

    private suspend fun routeViaRemoteServer(
        settings: RouterSettings,
        req: RouteRequest,
        onStreamDelta: (suspend (String, String?) -> Unit)?
    ): RouteResult {
        val remoteProvider = ProviderSpec(
            id = "remote",
            displayName = "Remote FreeLLMAPI",
            baseUrl = settings.remoteServerUrl.trimEnd('/') + "/v1",
            timeoutMs = 120_000L
        )
        val model = LlmModel(
            platform = "remote",
            modelId = req.modelSpec.ifBlank { "auto" },
            displayName = "Remote (${req.modelSpec})"
        )
        val res = providerClient.complete(
            provider = remoteProvider,
            model = model,
            apiKey = settings.remoteApiKey,
            customBaseUrl = remoteProvider.baseUrl,
            request = ProviderCallRequest(
                messages = req.messages,
                temperature = req.temperature,
                maxTokens = req.maxTokens,
                stream = req.stream
            ),
            onStreamDelta = onStreamDelta
        )
        return RouteResult(
            content = res.content,
            reasoningContent = res.reasoningContent,
            routedPlatform = "remote",
            routedModelId = model.modelId,
            routedDisplayName = model.displayName,
            promptTokens = res.promptTokens,
            completionTokens = res.completionTokens,
            totalTokens = res.totalTokens,
            latencyMs = res.latencyMs,
            ttftMs = res.ttftMs,
            strategyUsed = "remote",
            failoverCount = 0
        )
    }

    fun resolveCandidates(
        modelSpec: String,
        messages: List<ChatMessage>,
        conversationId: String?,
        explore: Boolean? = null
    ): Pair<RoutingStrategy, List<Pair<LlmModel, List<ApiKeyRecord>>>> {
        val settings = store.settings.value
        val enabledKeysByPlatform = store.keys.value
            .filter { it.enabled }
            .groupBy { it.platform.lowercase() }

        val enabledModels = store.models.value.filter { m ->
            m.enabled && enabledKeysByPlatform[m.platform.lowercase()]?.isNotEmpty() == true
        }

        val needsVision = messages.any { m -> m.attachments.any { it.isImage } }
        var strategy = settings.strategy
        var filtered = enabledModels

        val trimmed = modelSpec.trim()
        when {
            trimmed.isEmpty() || trimmed.equals("auto", ignoreCase = true) -> {
                if (needsVision) filtered = filtered.filter { it.supportsVision }.ifEmpty { filtered }
            }
            trimmed.startsWith("auto:", ignoreCase = true) -> {
                val suffix = trimmed.substringAfter(":").trim().lowercase()
                when (suffix) {
                    "smart", "smartest" -> strategy = RoutingStrategy.SMARTEST
                    "fast", "fastest" -> strategy = RoutingStrategy.FASTEST
                    "balanced" -> strategy = RoutingStrategy.BALANCED
                    "reliable" -> strategy = RoutingStrategy.RELIABLE
                    "priority" -> strategy = RoutingStrategy.PRIORITY
                    "custom" -> strategy = RoutingStrategy.CUSTOM
                    "decision" -> strategy = RoutingStrategy.DECISION
                    else -> {
                        // Named profile: auto:<profile>
                        val profile = store.profiles.value.firstOrNull { it.name.equals(suffix, ignoreCase = true) }
                        if (profile != null) {
                            profile.strategyOverride?.let { strategy = it }
                            if (profile.requireVision) filtered = filtered.filter { it.supportsVision }
                            if (profile.requireTools) filtered = filtered.filter { it.supportsTools }
                            if (profile.modelKeys.isNotEmpty()) {
                                val allow = profile.modelKeys.map { it.lowercase() }.toSet()
                                val inProfile = filtered.filter { it.fullKey.lowercase() in allow || it.modelId.lowercase() in allow }
                                if (inProfile.isNotEmpty()) filtered = inProfile
                            }
                        }
                    }
                }
                if (needsVision) filtered = filtered.filter { it.supportsVision }.ifEmpty { filtered }
            }
            else -> {
                // Explicit model id or platform/modelId
                val exact = enabledModels.filter {
                    it.fullKey.equals(trimmed, ignoreCase = true) ||
                        it.modelId.equals(trimmed, ignoreCase = true) ||
                        it.displayName.equals(trimmed, ignoreCase = true)
                }
                if (exact.isNotEmpty()) {
                    filtered = exact
                } else if (needsVision) {
                    filtered = filtered.filter { it.supportsVision }.ifEmpty { filtered }
                }
            }
        }

        // Resolve DECISION strategy dynamically per prompt
        val effectiveStrategy = if (strategy == RoutingStrategy.DECISION) {
            BanditScorer.classifyPromptStrategy(messages)
        } else {
            strategy
        }

        val statsMap = store.getModelStatsMap()
        val doExplore = explore ?: settings.exploreEnabled
        val scored = filtered.map { model ->
            val score = BanditScorer.scoreModel(
                model = model,
                stats = statsMap[model.fullKey],
                strategy = effectiveStrategy,
                customWeights = settings.customWeights,
                peakHours = settings.peakHours,
                explore = doExplore
            )
            model to score
        }.sortedWith(
            compareByDescending<Pair<LlmModel, Double>> { it.second }
                .thenBy { it.first.priority }
        ).map { (model, _) ->
            model to (enabledKeysByPlatform[model.platform.lowercase()] ?: emptyList())
        }.toMutableList()

        // Sticky session preference: promote sticky model to front if still valid & not expired
        if (conversationId != null && (trimmed.isEmpty() || trimmed.startsWith("auto", ignoreCase = true))) {
            val sticky = stickySessions[conversationId]
            if (sticky != null && sticky.second > System.currentTimeMillis()) {
                val idx = scored.indexOfFirst { it.first.fullKey == sticky.first }
                if (idx > 0) {
                    val item = scored.removeAt(idx)
                    scored.add(0, item)
                }
            }
        }

        return effectiveStrategy to scored
    }

    private fun orderKeysForModel(
        model: LlmModel,
        keys: List<ApiKeyRecord>,
        selection: KeySelectionStrategy
    ): List<ApiKeyRecord> {
        if (keys.size <= 1) return keys
        return when (selection) {
            KeySelectionStrategy.ROUND_ROBIN -> {
                val counter = roundRobinCounters.computeIfAbsent(model.platform) { AtomicInteger(0) }
                val start = Math.floorMod(counter.getAndIncrement(), keys.size)
                keys.drop(start) + keys.take(start)
            }
            KeySelectionStrategy.LEAST_REMAINING -> {
                keys.sortedByDescending { it.dailyTokenCap.takeIf { c -> c > 0 } ?: Long.MAX_VALUE }
            }
            KeySelectionStrategy.AUTO -> {
                keys.sortedBy {
                    when (it.status) {
                        KeyStatus.HEALTHY -> 0
                        KeyStatus.UNKNOWN -> 1
                        KeyStatus.RATE_LIMITED -> 2
                        KeyStatus.ERROR -> 3
                        KeyStatus.INVALID -> 4
                    }
                }
            }
        }
    }

    private fun resolveProviderSpec(platform: String, customBaseUrl: String?): ProviderSpec? {
        if (platform.equals("custom", ignoreCase = true)) {
            val url = customBaseUrl?.trim().orEmpty()
            if (url.isBlank()) return null
            return ProviderCatalog.getProvider("custom")?.copy(baseUrl = url)
        }
        return ProviderCatalog.getProvider(platform)
    }

    private fun injectContextHandoff(messages: List<ChatMessage>, prevModel: String): List<ChatMessage> {
        val handoff = ChatMessage(
            id = "handoff-note",
            role = "system",
            content = "[Router handoff: Continuing seamlessly from $prevModel. Maintain exact tone, context, and formatting.]"
        )
        return listOf(handoff) + messages
    }
}
