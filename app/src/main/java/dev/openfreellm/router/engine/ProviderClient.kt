package dev.openfreellm.router.engine

import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class ProviderCallRequest(
    val messages: List<ChatMessage>,
    val temperature: Double = 0.7,
    val maxTokens: Int? = null,
    val stream: Boolean = false
)

data class ProviderCallResponse(
    val content: String,
    val reasoningContent: String? = null,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val latencyMs: Long = 0L,
    val ttftMs: Long = 0L,
    val finishReason: String = "stop"
)

class ProviderHttpException(
    val statusCode: Int,
    override val message: String,
    val retryAfterSeconds: Long? = null
) : Exception(message)

interface LlmProviderClient {
    suspend fun complete(
        provider: ProviderSpec,
        model: LlmModel,
        apiKey: String,
        customBaseUrl: String?,
        request: ProviderCallRequest,
        onStreamDelta: (suspend (contentDelta: String, reasoningDelta: String?) -> Unit)? = null
    ): ProviderCallResponse

    suspend fun validateKey(
        provider: ProviderSpec,
        apiKey: String,
        customBaseUrl: String?
    ): Result<String>

    suspend fun discoverModels(
        provider: ProviderSpec,
        apiKey: String,
        customBaseUrl: String?
    ): Result<List<LlmModel>>

    suspend fun syncCatalogFromUrl(feedUrl: String): Result<Pair<String, List<LlmModel>>>

    suspend fun embed(
        provider: ProviderSpec,
        modelId: String,
        apiKey: String,
        customBaseUrl: String?,
        inputs: List<String>
    ): JSONObject
}

class OkHttpProviderClient(
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) : LlmProviderClient {

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun clientFor(timeoutMs: Long): OkHttpClient {
        val sec = (timeoutMs / 1000L).coerceIn(15L, 180L)
        return baseClient.newBuilder()
            .readTimeout(sec, TimeUnit.SECONDS)
            .build()
    }

    private fun resolveBaseUrl(provider: ProviderSpec, customBaseUrl: String?, apiKey: String): Pair<String, String> {
        return when (provider.protocol) {
            ProviderProtocol.CLOUDFLARE_WORKERS_AI -> {
                val parts = apiKey.split(":", limit = 2)
                if (parts.size == 2) {
                    "${provider.baseUrl}/${parts[0].trim()}/ai/v1" to parts[1].trim()
                } else {
                    provider.baseUrl to apiKey
                }
            }
            else -> {
                val url = (customBaseUrl?.takeIf { it.isNotBlank() } ?: provider.baseUrl).trimEnd('/')
                url to apiKey
            }
        }
    }

    override suspend fun complete(
        provider: ProviderSpec,
        model: LlmModel,
        apiKey: String,
        customBaseUrl: String?,
        request: ProviderCallRequest,
        onStreamDelta: (suspend (contentDelta: String, reasoningDelta: String?) -> Unit)?
    ): ProviderCallResponse = withContext(Dispatchers.IO) {
        if (provider.protocol == ProviderProtocol.GOOGLE_GEMINI) {
            completeGemini(provider, model, apiKey, request, onStreamDelta)
        } else {
            completeOpenAiCompat(provider, model, apiKey, customBaseUrl, request, onStreamDelta)
        }
    }

    private suspend fun completeOpenAiCompat(
        provider: ProviderSpec,
        model: LlmModel,
        apiKey: String,
        customBaseUrl: String?,
        request: ProviderCallRequest,
        onStreamDelta: (suspend (String, String?) -> Unit)?
    ): ProviderCallResponse {
        val (baseUrl, token) = resolveBaseUrl(provider, customBaseUrl, apiKey)
        if (baseUrl.isBlank()) throw ProviderHttpException(400, "No base URL configured for ${provider.displayName}")

        val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        val messagesJson = JSONArray()
        for (msg in request.messages) {
            val obj = JSONObject().put("role", msg.role)
            if (msg.attachments.isEmpty()) {
                obj.put("content", msg.content)
            } else {
                val parts = JSONArray()
                val textBuilder = StringBuilder(msg.content)
                for (att in msg.attachments) {
                    if (att.isImage) {
                        parts.put(JSONObject().apply {
                            put("type", "image_url")
                            put("image_url", JSONObject().put("url", "data:${att.mimeType};base64,${att.contentOrBase64}"))
                        })
                    } else {
                        textBuilder.append("\n\n```${att.name}\n${att.contentOrBase64}\n```")
                    }
                }
                parts.put(0, JSONObject().put("type", "text").put("text", textBuilder.toString()))
                obj.put("content", parts)
            }
            messagesJson.put(obj)
        }

        val payload = JSONObject().apply {
            put("model", model.modelId)
            put("messages", messagesJson)
            put("temperature", request.temperature)
            put("stream", request.stream && onStreamDelta != null)
            request.maxTokens?.let { put("max_tokens", it) }
        }

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")

        if (token.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $token")
        } else if (provider.id == "aihorde") {
            reqBuilder.header("Authorization", "Bearer 0000000000")
        }
        provider.extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

        val startMs = System.currentTimeMillis()
        val client = clientFor(provider.timeoutMs)
        client.newCall(reqBuilder.build()).execute().use { response ->
            val retryAfter = response.header("Retry-After")?.toLongOrNull()
            if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty().take(400)
                throw ProviderHttpException(
                    response.code,
                    "${provider.displayName} HTTP ${response.code}: ${extractErrorMessage(errBody)}",
                    retryAfter
                )
            }

            if (request.stream && onStreamDelta != null) {
                val body = response.body ?: throw ProviderHttpException(502, "Empty stream body")
                val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
                val fullContent = StringBuilder()
                val fullReasoning = StringBuilder()
                var ttftMs = 0L
                var promptTokens = 0
                var completionTokens = 0
                var totalTokens = 0
                var finishReason = "stop"

                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val raw = line!!.trim()
                    if (!raw.startsWith("data:")) continue
                    val data = raw.removePrefix("data:").trim()
                    if (data == "[DONE]" || data.isEmpty()) break
                    val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    chunk.optJSONObject("usage")?.let { u ->
                        promptTokens = u.optInt("prompt_tokens", promptTokens)
                        completionTokens = u.optInt("completion_tokens", completionTokens)
                        totalTokens = u.optInt("total_tokens", totalTokens)
                    }
                    val choices = chunk.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    val choice = choices.getJSONObject(0)
                    choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }?.let {
                        finishReason = it
                    }
                    val delta = choice.optJSONObject("delta") ?: continue
                    val cDelta = delta.optString("content", "").takeIf { it != "null" }.orEmpty()
                    val rDelta = (delta.optString("reasoning_content", "")
                        .ifEmpty { delta.optString("reasoning", "") })
                        .takeIf { it != "null" && it.isNotEmpty() }

                    if (cDelta.isNotEmpty() || rDelta != null) {
                        if (ttftMs == 0L) ttftMs = System.currentTimeMillis() - startMs
                        if (cDelta.isNotEmpty()) fullContent.append(cDelta)
                        if (rDelta != null) fullReasoning.append(rDelta)
                        onStreamDelta(cDelta, rDelta)
                    }
                }
                val elapsed = System.currentTimeMillis() - startMs
                val estPrompt = if (promptTokens > 0) promptTokens else PromptCompressor.estimateMessagesTokens(request.messages)
                val estComp = if (completionTokens > 0) completionTokens else PromptCompressor.estimateTokens(fullContent.toString())
                return ProviderCallResponse(
                    content = fullContent.toString(),
                    reasoningContent = fullReasoning.toString().takeIf { it.isNotBlank() },
                    promptTokens = estPrompt,
                    completionTokens = estComp,
                    totalTokens = if (totalTokens > 0) totalTokens else estPrompt + estComp,
                    latencyMs = elapsed,
                    ttftMs = if (ttftMs > 0L) ttftMs else elapsed,
                    finishReason = finishReason
                )
            } else {
                val rawBody = response.body?.string().orEmpty()
                val elapsed = System.currentTimeMillis() - startMs
                val root = JSONObject(rawBody)
                val choice = root.optJSONArray("choices")?.optJSONObject(0)
                    ?: throw ProviderHttpException(502, "Invalid response from ${provider.displayName}: missing choices")
                val msg = choice.optJSONObject("message")
                val content = msg?.optString("content", "").orEmpty()
                val reasoning = msg?.optString("reasoning_content", "")
                    ?.ifEmpty { msg.optString("reasoning", "") }
                    ?.takeIf { it.isNotBlank() && it != "null" }
                val usage = root.optJSONObject("usage")
                val pTok = usage?.optInt("prompt_tokens", 0)?.takeIf { it > 0 }
                    ?: PromptCompressor.estimateMessagesTokens(request.messages)
                val cTok = usage?.optInt("completion_tokens", 0)?.takeIf { it > 0 }
                    ?: PromptCompressor.estimateTokens(content)
                val tTok = usage?.optInt("total_tokens", 0)?.takeIf { it > 0 } ?: (pTok + cTok)
                return ProviderCallResponse(
                    content = content,
                    reasoningContent = reasoning,
                    promptTokens = pTok,
                    completionTokens = cTok,
                    totalTokens = tTok,
                    latencyMs = elapsed,
                    ttftMs = elapsed,
                    finishReason = choice.optString("finish_reason", "stop")
                )
            }
        }
    }

    private suspend fun completeGemini(
        provider: ProviderSpec,
        model: LlmModel,
        apiKey: String,
        request: ProviderCallRequest,
        onStreamDelta: (suspend (String, String?) -> Unit)?
    ): ProviderCallResponse {
        if (apiKey.isBlank()) throw ProviderHttpException(401, "Google Gemini requires an API key from aistudio.google.com")
        val streaming = request.stream && onStreamDelta != null
        val action = if (streaming) "streamGenerateContent?alt=sse" else "generateContent"
        val endpoint = "${provider.baseUrl}/models/${model.modelId}:$action"

        val systemTexts = request.messages.filter { it.role == "system" }.map { it.content }
        val contents = JSONArray()
        for (msg in request.messages.filter { it.role != "system" }) {
            val geminiRole = if (msg.role == "assistant") "model" else "user"
            val parts = JSONArray()
            val textBuilder = StringBuilder(msg.content)
            for (att in msg.attachments) {
                if (att.isImage) {
                    parts.put(JSONObject().put("inlineData", JSONObject().apply {
                        put("mimeType", att.mimeType)
                        put("data", att.contentOrBase64)
                    }))
                } else {
                    textBuilder.append("\n\n```${att.name}\n${att.contentOrBase64}\n```")
                }
            }
            parts.put(JSONObject().put("text", textBuilder.toString()))
            contents.put(JSONObject().put("role", geminiRole).put("parts", parts))
        }

        val payload = JSONObject().apply {
            put("contents", contents)
            if (systemTexts.isNotEmpty()) {
                put("systemInstruction", JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemTexts.joinToString("\n\n")))
                ))
            }
            put("generationConfig", JSONObject().apply {
                put("temperature", request.temperature)
                request.maxTokens?.let { put("maxOutputTokens", it) }
            })
        }

        val httpReq = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", apiKey)
            .build()

        val startMs = System.currentTimeMillis()
        clientFor(provider.timeoutMs).newCall(httpReq).execute().use { response ->
            val retryAfter = response.header("Retry-After")?.toLongOrNull()
            if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty().take(400)
                throw ProviderHttpException(
                    response.code,
                    "Google Gemini HTTP ${response.code}: ${extractErrorMessage(errBody)}",
                    retryAfter
                )
            }

            if (streaming) {
                val reader = BufferedReader(InputStreamReader(response.body!!.byteStream(), Charsets.UTF_8))
                val fullContent = StringBuilder()
                val fullReasoning = StringBuilder()
                var ttftMs = 0L
                var pTok = 0
                var cTok = 0
                var tTok = 0

                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val raw = line!!.trim()
                    if (!raw.startsWith("data:")) continue
                    val data = raw.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") break
                    val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    chunk.optJSONObject("usageMetadata")?.let { u ->
                        pTok = u.optInt("promptTokenCount", pTok)
                        cTok = u.optInt("candidatesTokenCount", cTok)
                        tTok = u.optInt("totalTokenCount", tTok)
                    }
                    val parts = chunk.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts") ?: continue
                    for (i in 0 until parts.length()) {
                        val part = parts.getJSONObject(i)
                        val txt = part.optString("text", "")
                        if (txt.isEmpty()) continue
                        val isThought = part.optBoolean("thought", false)
                        if (ttftMs == 0L) ttftMs = System.currentTimeMillis() - startMs
                        if (isThought) {
                            fullReasoning.append(txt)
                            onStreamDelta("", txt)
                        } else {
                            fullContent.append(txt)
                            onStreamDelta(txt, null)
                        }
                    }
                }
                val elapsed = System.currentTimeMillis() - startMs
                val estP = if (pTok > 0) pTok else PromptCompressor.estimateMessagesTokens(request.messages)
                val estC = if (cTok > 0) cTok else PromptCompressor.estimateTokens(fullContent.toString())
                return ProviderCallResponse(
                    content = fullContent.toString(),
                    reasoningContent = fullReasoning.toString().takeIf { it.isNotBlank() },
                    promptTokens = estP,
                    completionTokens = estC,
                    totalTokens = if (tTok > 0) tTok else estP + estC,
                    latencyMs = elapsed,
                    ttftMs = if (ttftMs > 0L) ttftMs else elapsed
                )
            } else {
                val root = JSONObject(response.body?.string().orEmpty())
                val elapsed = System.currentTimeMillis() - startMs
                val parts = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                val content = StringBuilder()
                val reasoning = StringBuilder()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.getJSONObject(i)
                        val txt = part.optString("text", "")
                        if (part.optBoolean("thought", false)) reasoning.append(txt) else content.append(txt)
                    }
                }
                val usage = root.optJSONObject("usageMetadata")
                val pTok = usage?.optInt("promptTokenCount", 0)?.takeIf { it > 0 }
                    ?: PromptCompressor.estimateMessagesTokens(request.messages)
                val cTok = usage?.optInt("candidatesTokenCount", 0)?.takeIf { it > 0 }
                    ?: PromptCompressor.estimateTokens(content.toString())
                val tTok = usage?.optInt("totalTokenCount", 0)?.takeIf { it > 0 } ?: (pTok + cTok)
                return ProviderCallResponse(
                    content = content.toString(),
                    reasoningContent = reasoning.toString().takeIf { it.isNotBlank() },
                    promptTokens = pTok,
                    completionTokens = cTok,
                    totalTokens = tTok,
                    latencyMs = elapsed,
                    ttftMs = elapsed
                )
            }
        }
    }

    override suspend fun validateKey(
        provider: ProviderSpec,
        apiKey: String,
        customBaseUrl: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (baseUrl, token) = resolveBaseUrl(provider, customBaseUrl, apiKey)
            val probeUrl = when {
                provider.validateUrl != null -> provider.validateUrl
                provider.protocol == ProviderProtocol.GOOGLE_GEMINI -> "${provider.baseUrl}/models"
                else -> "${baseUrl.trimEnd('/')}/models"
            }
            val reqBuilder = Request.Builder().url(probeUrl).get()
            if (provider.protocol == ProviderProtocol.GOOGLE_GEMINI) {
                reqBuilder.header("x-goog-api-key", token)
            } else if (token.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $token")
            }
            provider.extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            val start = System.currentTimeMillis()
            clientFor(20_000L).newCall(reqBuilder.build()).execute().use { res ->
                val ms = System.currentTimeMillis() - start
                if (res.isSuccessful) {
                    "Verified (${ms}ms)"
                } else {
                    throw ProviderHttpException(res.code, "HTTP ${res.code}: ${extractErrorMessage(res.body?.string().orEmpty())}")
                }
            }
        }
    }

    /**
     * Direct live model discovery — queries the provider's own /models endpoint so users get
     * brand-new free models the exact day providers ship them, 100% free with no 30-day delay.
     */
    override suspend fun discoverModels(
        provider: ProviderSpec,
        apiKey: String,
        customBaseUrl: String?
    ): Result<List<LlmModel>> = withContext(Dispatchers.IO) {
        runCatching {
            val (baseUrl, token) = resolveBaseUrl(provider, customBaseUrl, apiKey)
            val url = when {
                provider.validateUrl != null && provider.validateUrl.endsWith("/models") -> provider.validateUrl
                provider.protocol == ProviderProtocol.GOOGLE_GEMINI -> "${provider.baseUrl}/models"
                else -> "${baseUrl.trimEnd('/')}/models"
            }
            val reqBuilder = Request.Builder().url(url).get()
            if (provider.protocol == ProviderProtocol.GOOGLE_GEMINI) {
                reqBuilder.header("x-goog-api-key", token)
            } else if (token.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $token")
            }
            provider.extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            clientFor(25_000L).newCall(reqBuilder.build()).execute().use { res ->
                if (!res.isSuccessful) {
                    throw ProviderHttpException(res.code, "Model discovery HTTP ${res.code}")
                }
                val body = res.body?.string().orEmpty()
                parseDiscoveredModels(provider, body)
            }
        }
    }

    private fun parseDiscoveredModels(provider: ProviderSpec, rawJson: String): List<LlmModel> {
        val root = JSONObject(rawJson)
        val out = mutableListOf<LlmModel>()
        if (provider.protocol == ProviderProtocol.GOOGLE_GEMINI) {
            val arr = root.optJSONArray("models") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val methods = obj.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                if ("generateContent" !in methods) continue
                val id = obj.optString("name").removePrefix("models/")
                if (id.isBlank() || "embedding" in id.lowercase()) continue
                val display = obj.optString("displayName").ifBlank { id }
                val ctx = obj.optInt("inputTokenLimit", 128_000)
                out += LlmModel(
                    platform = provider.id,
                    modelId = id,
                    displayName = display,
                    intelligenceRank = inferIntelligenceRank(id),
                    speedRank = inferSpeedRank(provider.id, id),
                    sizeLabel = inferSizeLabel(id),
                    monthlyTokenBudget = "Live",
                    contextWindow = ctx,
                    enabled = true,
                    supportsVision = "gemini" in id.lowercase(),
                    supportsTools = true,
                    supportsReasoning = "2.5" in id || "thinking" in id.lowercase() || "pro" in id.lowercase(),
                    priority = 60,
                    source = ModelSource.DISCOVERED
                )
            }
        } else {
            val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { obj.optString("name") }
                if (id.isBlank()) continue
                val lower = id.lowercase()
                // On aggregators that mix paid + free models, keep only :free / -free models
                if (provider.id in setOf("openrouter", "routeway", "kilo", "unorouter", "orcarouter") &&
                    !lower.contains(":free") && !lower.endsWith("-free") && !lower.endsWith("/free")
                ) {
                    continue
                }
                if ("embed" in lower || "whisper" in lower || "tts" in lower || "moderation" in lower) continue
                val ctx = obj.optInt("context_length", obj.optInt("context_window", 128_000))
                out += LlmModel(
                    platform = provider.id,
                    modelId = id,
                    displayName = formatModelDisplayName(id, provider.displayName),
                    intelligenceRank = inferIntelligenceRank(id),
                    speedRank = inferSpeedRank(provider.id, id),
                    sizeLabel = inferSizeLabel(id),
                    monthlyTokenBudget = "Live",
                    contextWindow = ctx,
                    enabled = true,
                    supportsVision = "vision" in lower || "vl" in lower || "pixtral" in lower || "4o" in lower || "scout" in lower || "maverick" in lower,
                    supportsTools = "r1" !in lower,
                    supportsReasoning = "r1" in lower || "reason" in lower || "thinking" in lower || "qwq" in lower || "qwen3" in lower,
                    priority = 65,
                    source = ModelSource.DISCOVERED
                )
            }
        }
        return out.distinctBy { it.modelId }.take(60)
    }

    /**
     * Syncs from the public FreeLLMAPI catalog snapshot OR any custom/community JSON catalog URL.
     */
    override suspend fun syncCatalogFromUrl(feedUrl: String): Result<Pair<String, List<LlmModel>>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(feedUrl.trim())
                .header("Accept", "application/json")
                .header("User-Agent", "FreeLLMAPI-Android/1.0")
                .get()
                .build()
            clientFor(25_000L).newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw ProviderHttpException(res.code, "Catalog sync HTTP ${res.code}")
                }
                val root = JSONObject(res.body?.string().orEmpty())
                val version = root.optString("version", "synced-${System.currentTimeMillis() / 1000}")
                val modelsArr = root.optJSONArray("models")
                    ?: root.optJSONObject("catalog")?.optJSONArray("models")
                    ?: JSONArray()
                val parsed = mutableListOf<LlmModel>()
                for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optJSONObject(i) ?: continue
                    val platform = m.optString("platform").lowercase()
                    val modelId = m.optString("modelId").ifBlank { m.optString("model_id") }
                    if (platform.isBlank() || modelId.isBlank()) continue
                    if (ProviderCatalog.getProvider(platform) == null) continue
                    val modality = m.optString("modality", "chat")
                    if (modality.isNotBlank() && modality != "chat") continue
                    parsed += LlmModel(
                        platform = platform,
                        modelId = modelId,
                        displayName = m.optString("displayName").ifBlank { m.optString("display_name", modelId) },
                        intelligenceRank = m.optInt("intelligenceRank", m.optInt("intelligence_rank", 5)),
                        speedRank = m.optInt("speedRank", m.optInt("speed_rank", 5)),
                        sizeLabel = m.optString("sizeLabel", m.optString("size_label", "Large")),
                        rpmLimit = m.optInt("rpmLimit", m.optInt("rpm_limit", 0)).takeIf { it > 0 },
                        rpdLimit = m.optInt("rpdLimit", m.optInt("rpd_limit", 0)).takeIf { it > 0 },
                        tpmLimit = m.optInt("tpmLimit", m.optInt("tpm_limit", 0)).takeIf { it > 0 },
                        tpdLimit = m.optInt("tpdLimit", m.optInt("tpd_limit", 0)).takeIf { it > 0 },
                        monthlyTokenBudget = m.optString("monthlyTokenBudget", m.optString("monthly_token_budget", "~10M")),
                        contextWindow = m.optInt("contextWindow", m.optInt("context_window", 128_000)),
                        enabled = true,
                        supportsVision = m.optBoolean("supportsVision", m.optBoolean("supports_vision", false)),
                        supportsTools = m.optBoolean("supportsTools", m.optBoolean("supports_tools", true)),
                        supportsReasoning = m.optBoolean("supportsReasoning", false),
                        priority = 50,
                        source = ModelSource.CATALOG
                    )
                }
                version to parsed
            }
        }
    }

    override suspend fun embed(
        provider: ProviderSpec,
        modelId: String,
        apiKey: String,
        customBaseUrl: String?,
        inputs: List<String>
    ): JSONObject = withContext(Dispatchers.IO) {
        val (baseUrl, token) = resolveBaseUrl(provider, customBaseUrl, apiKey)
        val endpoint = "${baseUrl.trimEnd('/')}/embeddings"
        val payload = JSONObject().apply {
            put("model", modelId)
            put("input", if (inputs.size == 1) inputs.first() else JSONArray(inputs))
        }
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        provider.extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

        clientFor(30_000L).newCall(reqBuilder.build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw ProviderHttpException(res.code, "Embeddings HTTP ${res.code}: ${extractErrorMessage(raw)}")
            }
            JSONObject(raw)
        }
    }

    private fun extractErrorMessage(raw: String): String {
        return runCatching {
            val obj = JSONObject(raw)
            obj.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: raw.take(180)
        }.getOrDefault(raw.take(180))
    }

    private fun inferIntelligenceRank(id: String): Int {
        val l = id.lowercase()
        return when {
            "pro" in l || "r1" in l || "480b" in l || "235b" in l || "671b" in l || "kimi-k2" in l -> 2
            "70b" in l || "72b" in l || "large" in l || "120b" in l || "maverick" in l || "v3" in l -> 4
            "flash" in l || "32b" in l || "medium" in l || "codestral" in l -> 6
            else -> 8
        }
    }

    private fun inferSpeedRank(platform: String, id: String): Int {
        val l = id.lowercase()
        return when {
            platform == "cerebras" -> 1
            platform == "groq" -> 2
            "lite" in l || "mini" in l || "8b" in l || "flash" in l -> 3
            "r1" in l || "thinking" in l -> 9
            else -> 6
        }
    }

    private fun inferSizeLabel(id: String): String {
        val l = id.lowercase()
        return when {
            "pro" in l || "r1" in l || "480b" in l || "235b" in l || "671b" in l -> "Frontier"
            "70b" in l || "72b" in l || "large" in l || "120b" in l -> "Large"
            "32b" in l || "flash" in l || "medium" in l -> "Medium"
            else -> "Small"
        }
    }

    private fun formatModelDisplayName(id: String, providerName: String): String {
        val short = id.substringAfterLast("/").removeSuffix(":free")
        return "$short ($providerName)"
    }
}
