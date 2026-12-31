package dev.openfreellm.router.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.openfreellm.router.FreeLlmApiApp
import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.model.*
import dev.openfreellm.router.engine.BanditScorer
import dev.openfreellm.router.engine.RouteRequest
import dev.openfreellm.router.service.GatewayForegroundService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

data class ChatUiState(
    val activeConversationId: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val selectedModelSpec: String = "auto",
    val systemPrompt: String = "",
    val pendingAttachments: List<ChatAttachment> = emptyList(),
    val isGenerating: Boolean = false,
    val streamingContent: String = "",
    val streamingReasoning: String = "",
    val errorBanner: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as FreeLlmApiApp
    val store = app.store
    val router = app.router
    val providerClient = app.providerClient
    val gatewayState = app.gatewayServer.state

    val models = store.models
    val keys = store.keys
    val profiles = store.profiles
    val logs = store.logs
    val conversations = store.conversations
    val settings = store.settings

    private val _chatState = MutableStateFlow(ChatUiState())
    val chatState: StateFlow<ChatUiState> = _chatState.asStateFlow()

    private val _snackbarMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessage: SharedFlow<String> = _snackbarMessage.asSharedFlow()

    private val _isSyncingCatalog = MutableStateFlow(false)
    val isSyncingCatalog: StateFlow<Boolean> = _isSyncingCatalog.asStateFlow()

    private val _testingKeyId = MutableStateFlow<Long?>(null)
    val testingKeyId: StateFlow<Long?> = _testingKeyId.asStateFlow()

    private var activeGenJob: Job? = null

    init {
        val existing = store.conversations.value.firstOrNull()
        if (existing != null) {
            selectConversation(existing.id)
        } else {
            startNewConversation()
        }
    }

    fun emitMessage(msg: String) {
        _snackbarMessage.tryEmit(msg)
    }

    // ---- Chat & Playground ----

    fun startNewConversation() {
        val id = "conv-${UUID.randomUUID().toString().take(8)}"
        val conv = ChatConversation(id = id, title = "New Chat")
        store.upsertConversation(conv)
        _chatState.update {
            it.copy(
                activeConversationId = id,
                messages = emptyList(),
                pendingAttachments = emptyList(),
                streamingContent = "",
                streamingReasoning = "",
                errorBanner = null
            )
        }
    }

    fun selectConversation(conversationId: String) {
        val msgs = store.getMessages(conversationId)
        _chatState.update {
            it.copy(
                activeConversationId = conversationId,
                messages = msgs,
                pendingAttachments = emptyList(),
                errorBanner = null
            )
        }
    }

    fun deleteConversation(conversationId: String) {
        store.deleteConversation(conversationId)
        if (_chatState.value.activeConversationId == conversationId) {
            val next = store.conversations.value.firstOrNull()
            if (next != null) selectConversation(next.id) else startNewConversation()
        }
    }

    fun setSelectedModelSpec(spec: String) {
        _chatState.update { it.copy(selectedModelSpec = spec) }
    }

    fun setSystemPrompt(prompt: String) {
        _chatState.update { it.copy(systemPrompt = prompt) }
    }

    fun checkAllKeys() {
        viewModelScope.launch {
            val enabled = store.keys.value.filter { it.enabled }
            var ok = 0
            for (k in enabled) {
                val provider = if (k.platform == "custom") {
                    ProviderCatalog.getProvider("custom")?.copy(baseUrl = k.baseUrl.orEmpty())
                } else {
                    ProviderCatalog.getProvider(k.platform)
                } ?: continue
                _testingKeyId.value = k.id
                val res = providerClient.validateKey(provider, store.decryptKey(k), k.baseUrl)
                res.onSuccess {
                    store.updateKeyStatus(k.id, KeyStatus.HEALTHY, null)
                    ok++
                }.onFailure { err ->
                    store.updateKeyStatus(k.id, KeyStatus.ERROR, err.message?.take(160))
                }
            }
            _testingKeyId.value = null
            emitMessage("Checked ${enabled.size} key(s): $ok healthy")
        }
    }

    fun addAttachment(attachment: ChatAttachment) {
        _chatState.update { it.copy(pendingAttachments = it.pendingAttachments + attachment) }
    }

    fun removeAttachment(index: Int) {
        _chatState.update {
            val next = it.pendingAttachments.toMutableList().apply {
                if (index in indices) removeAt(index)
            }
            it.copy(pendingAttachments = next)
        }
    }

    fun stopGeneration() {
        activeGenJob?.cancel()
        activeGenJob = null
        _chatState.update { it.copy(isGenerating = false) }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        val attachments = _chatState.value.pendingAttachments
        if (text.isEmpty() && attachments.isEmpty()) return
        if (_chatState.value.isGenerating) return

        val convId = _chatState.value.activeConversationId.ifBlank {
            startNewConversation()
            _chatState.value.activeConversationId
        }

        val userMsg = ChatMessage(
            id = "msg-${UUID.randomUUID().toString().take(8)}",
            role = "user",
            content = text.ifBlank { "Analyze the attached file(s)." },
            attachments = attachments
        )
        store.saveMessage(convId, userMsg)

        val updatedMessages = _chatState.value.messages + userMsg
        val convTitle = if (_chatState.value.messages.isEmpty()) {
            userMsg.content.replace("\n", " ").take(42)
        } else {
            store.conversations.value.firstOrNull { it.id == convId }?.title ?: "Chat"
        }
        store.upsertConversation(
            ChatConversation(id = convId, title = convTitle, updatedAtMs = System.currentTimeMillis())
        )

        _chatState.update {
            it.copy(
                messages = updatedMessages,
                pendingAttachments = emptyList(),
                isGenerating = true,
                streamingContent = "",
                streamingReasoning = "",
                errorBanner = null
            )
        }

        val currentSettings = settings.value
        val modelSpec = if (currentSettings.fusionEnabled) "fusion" else _chatState.value.selectedModelSpec
        val sysPrompt = _chatState.value.systemPrompt.trim()
        val payloadMessages = if (sysPrompt.isNotEmpty()) {
            listOf(ChatMessage(id = "sys-prompt", role = "system", content = sysPrompt)) + updatedMessages
        } else {
            updatedMessages
        }

        activeGenJob = viewModelScope.launch {
            try {
                val contentBuf = StringBuilder()
                val reasoningBuf = StringBuilder()
                val result = router.routeChat(
                    RouteRequest(
                        modelSpec = modelSpec,
                        messages = payloadMessages,
                        stream = !currentSettings.fusionEnabled,
                        conversationId = convId,
                        clientSurface = "playground",
                        forceCompression = currentSettings.compressionEnabled,
                        forceFusion = currentSettings.fusionEnabled
                    )
                ) { cDelta, rDelta ->
                    if (cDelta.isNotEmpty()) contentBuf.append(cDelta)
                    if (!rDelta.isNullOrEmpty()) reasoningBuf.append(rDelta)
                    _chatState.update {
                        it.copy(
                            streamingContent = contentBuf.toString(),
                            streamingReasoning = reasoningBuf.toString()
                        )
                    }
                }

                val assistantMsg = ChatMessage(
                    id = "msg-${UUID.randomUUID().toString().take(8)}",
                    role = "assistant",
                    content = result.content.ifBlank { contentBuf.toString() },
                    reasoningContent = result.reasoningContent ?: reasoningBuf.toString().takeIf { it.isNotBlank() },
                    routedVia = result.routedDisplayName,
                    latencyMs = result.latencyMs,
                    ttftMs = result.ttftMs,
                    totalTokens = result.totalTokens,
                    compressionSavedTokens = result.compressionSavedTokens.takeIf { it > 0 },
                    fusionDrafts = result.fusionDrafts
                )
                store.saveMessage(convId, assistantMsg)
                store.upsertConversation(
                    ChatConversation(id = convId, title = convTitle, updatedAtMs = System.currentTimeMillis())
                )
                _chatState.update {
                    it.copy(
                        messages = updatedMessages + assistantMsg,
                        isGenerating = false,
                        streamingContent = "",
                        streamingReasoning = ""
                    )
                }
            } catch (e: Throwable) {
                _chatState.update {
                    it.copy(
                        isGenerating = false,
                        streamingContent = "",
                        streamingReasoning = "",
                        errorBanner = e.message ?: "Request failed"
                    )
                }
            }
        }
    }

    // ---- Vault & Key Management ----

    fun addProviderKey(
        platform: String,
        label: String,
        rawKey: String,
        baseUrl: String? = null,
        customModelId: String? = null,
        dailyTokenCap: Long = 0L
    ) {
        val added = store.addKey(
            platform = platform,
            label = label,
            rawKey = rawKey,
            baseUrl = baseUrl,
            dailyTokenCap = dailyTokenCap
        )
        if (!customModelId.isNullOrBlank()) {
            store.upsertModel(
                LlmModel(
                    platform = platform.lowercase(),
                    modelId = customModelId.trim(),
                    displayName = "${customModelId.trim()} (${label.ifBlank { platform }})",
                    intelligenceRank = 4,
                    speedRank = 4,
                    sizeLabel = "Custom",
                    monthlyTokenBudget = "Custom",
                    source = ModelSource.CUSTOM,
                    priority = 20
                )
            )
        }
        emitMessage("Saved encrypted key: ${added.label}")
        testKeyHealth(added)
    }

    /**
     * Bulk .env / multi-line key importer — auto-detects provider from key prefix or env var name!
     */
    fun bulkImportKeys(rawText: String): Int {
        var count = 0
        val envMap = mapOf(
            "GOOGLE" to "google", "GEMINI" to "google",
            "GROQ" to "groq", "CEREBRAS" to "cerebras",
            "OPENROUTER" to "openrouter", "MISTRAL" to "mistral",
            "NVIDIA" to "nvidia", "COHERE" to "cohere",
            "CLOUDFLARE" to "cloudflare", "ZHIPU" to "zhipu", "ZAI" to "zhipu",
            "HUGGINGFACE" to "huggingface", "HF_" to "huggingface",
            "OLLAMA" to "ollama", "POLLINATIONS" to "pollinations",
            "MODELSCOPE" to "modelscope", "XKIRO" to "xkiro",
            "ORCAROUTER" to "orcarouter", "ROUTEWAY" to "routeway"
        )
        for (line in rawText.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val (envName, rawValue) = if ('=' in trimmed) {
                trimmed.substringBefore('=').trim() to trimmed.substringAfter('=').trim().trim('"', '\'')
            } else {
                "" to trimmed
            }
            if (rawValue.length < 8) continue

            val byPrefix = ProviderCatalog.detectPlatformFromKey(rawValue)
            val byEnv = envMap.entries.firstOrNull { envName.uppercase().contains(it.key) }?.value
            val platform = byPrefix ?: byEnv ?: continue
            val spec = ProviderCatalog.getProvider(platform)
            store.addKey(
                platform = platform,
                label = envName.ifBlank { "${spec?.displayName ?: platform} (Imported)" },
                rawKey = rawValue
            )
            count++
        }
        emitMessage(if (count > 0) "Imported & encrypted $count API key(s)" else "No recognizable API keys found")
        return count
    }

    fun testKeyHealth(keyRecord: ApiKeyRecord) {
        viewModelScope.launch {
            _testingKeyId.value = keyRecord.id
            val provider = if (keyRecord.platform == "custom") {
                ProviderCatalog.getProvider("custom")?.copy(baseUrl = keyRecord.baseUrl.orEmpty())
            } else {
                ProviderCatalog.getProvider(keyRecord.platform)
            }
            if (provider == null) {
                _testingKeyId.value = null
                return@launch
            }
            val rawKey = store.decryptKey(keyRecord)
            val res = providerClient.validateKey(provider, rawKey, keyRecord.baseUrl)
            res.onSuccess { detail ->
                store.updateKeyStatus(keyRecord.id, KeyStatus.HEALTHY, null)
                emitMessage("${keyRecord.label}: $detail")
            }.onFailure { err ->
                store.updateKeyStatus(keyRecord.id, KeyStatus.ERROR, err.message?.take(160))
                emitMessage("${keyRecord.label} failed: ${err.message?.take(80)}")
            }
            _testingKeyId.value = null
        }
    }

    /**
     * Live free model discovery: queries each configured provider's /models endpoint directly
     * so users always get newly released free models the same day without any paid subscription.
     */
    fun discoverLiveModelsForKey(keyRecord: ApiKeyRecord) {
        viewModelScope.launch {
            _isSyncingCatalog.value = true
            val provider = if (keyRecord.platform == "custom") {
                ProviderCatalog.getProvider("custom")?.copy(baseUrl = keyRecord.baseUrl.orEmpty())
            } else {
                ProviderCatalog.getProvider(keyRecord.platform)
            }
            if (provider != null) {
                val rawKey = store.decryptKey(keyRecord)
                providerClient.discoverModels(provider, rawKey, keyRecord.baseUrl)
                    .onSuccess { discovered ->
                        discovered.forEach { store.upsertModel(it) }
                        store.updateKeyStatus(keyRecord.id, KeyStatus.HEALTHY, null)
                        emitMessage("Discovered ${discovered.size} live model(s) from ${provider.displayName}")
                    }
                    .onFailure { err ->
                        emitMessage("Discovery failed (${provider.displayName}): ${err.message?.take(80)}")
                    }
            }
            _isSyncingCatalog.value = false
        }
    }

    fun discoverAllConfiguredProviders() {
        viewModelScope.launch {
            _isSyncingCatalog.value = true
            var totalDiscovered = 0
            val enabledKeys = store.keys.value.filter { it.enabled }.distinctBy { "${it.platform}:${it.baseUrl}" }
            for (k in enabledKeys) {
                val provider = if (k.platform == "custom") {
                    ProviderCatalog.getProvider("custom")?.copy(baseUrl = k.baseUrl.orEmpty())
                } else {
                    ProviderCatalog.getProvider(k.platform)
                } ?: continue
                val rawKey = store.decryptKey(k)
                providerClient.discoverModels(provider, rawKey, k.baseUrl).onSuccess { list ->
                    list.forEach { store.upsertModel(it) }
                    totalDiscovered += list.size
                }
            }
            store.updateSettings {
                it.copy(
                    lastCatalogSyncMs = System.currentTimeMillis(),
                    lastCatalogVersion = "live-discovered (${totalDiscovered} models)"
                )
            }
            emitMessage("Live Discovery complete: synced $totalDiscovered model(s) directly from your providers")
            _isSyncingCatalog.value = false
        }
    }

    fun syncPublicOrCustomCatalog() {
        viewModelScope.launch {
            _isSyncingCatalog.value = true
            val url = settings.value.customCatalogFeedUrl
            providerClient.syncCatalogFromUrl(url)
                .onSuccess { (version, syncedModels) ->
                    syncedModels.forEach { store.upsertModel(it) }
                    store.updateSettings {
                        it.copy(
                            lastCatalogSyncMs = System.currentTimeMillis(),
                            lastCatalogVersion = version
                        )
                    }
                    emitMessage("Catalog synced ($version): ${syncedModels.size} models updated")
                }
                .onFailure { err ->
                    emitMessage("Feed sync error: ${err.message?.take(90)}")
                }
            _isSyncingCatalog.value = false
        }
    }

    // ---- Models, Routing & Profiles ----

    fun moveModelPriority(modelId: Long, delta: Int) {
        val current = models.value.toMutableList()
        val idx = current.indexOfFirst { it.id == modelId }
        if (idx == -1) return
        val target = (idx + delta).coerceIn(0, current.lastIndex)
        if (target == idx) return
        val item = current.removeAt(idx)
        current.add(target, item)
        store.reorderModels(current.map { it.id })
    }

    fun computeLiveScore(model: LlmModel): Double {
        val statsMap = store.getModelStatsMap()
        val s = settings.value
        return BanditScorer.scoreModel(
            model = model,
            stats = statsMap[model.fullKey],
            strategy = s.strategy,
            customWeights = s.customWeights,
            peakHours = s.peakHours,
            explore = false
        )
    }

    fun monthlyFreeBudgetLabel(): String {
        val activePlatforms = keys.value.filter { it.enabled }.map { it.platform.lowercase() }.toSet()
        val totalMillions = activePlatforms.sumOf { p ->
            ProviderCatalog.getProvider(p)?.monthlyTokenEstimateMillions ?: 0L
        }
        return when {
            totalMillions >= 1000 -> String.format("%.2fB tokens/mo", totalMillions / 1000.0)
            totalMillions > 0 -> "~${totalMillions}M tokens/mo"
            else -> "Add keys to unlock"
        }
    }

    // ---- Local Gateway Service ----

    fun toggleGateway(context: Context) {
        if (gatewayState.value.running) {
            GatewayForegroundService.stop(context)
            emitMessage("Local AI Gateway stopped")
        } else {
            GatewayForegroundService.start(context)
            val s = settings.value
            val host = if (s.gatewayBindLan) "0.0.0.0" else "127.0.0.1"
            emitMessage("Gateway starting on http://$host:${s.gatewayPort}/v1")
        }
    }
}
