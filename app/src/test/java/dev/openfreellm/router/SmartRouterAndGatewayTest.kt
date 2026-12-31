package dev.openfreellm.router

import dev.openfreellm.router.data.FreeLlmStore
import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.model.*
import dev.openfreellm.router.data.security.KeyVaultCipher
import dev.openfreellm.router.engine.*
import dev.openfreellm.router.gateway.LocalGatewayServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong

class SmartRouterAndGatewayTest {

    private class InMemoryStore : FreeLlmStore {
        private val idGen = AtomicLong(1L)
        private val cipher = KeyVaultCipher(ByteArray(32).also { SecureRandom().nextBytes(it) })
        override val models = MutableStateFlow(ProviderCatalog.defaultModels().mapIndexed { i, m -> m.copy(id = i + 1L) })
        override val keys = MutableStateFlow<List<ApiKeyRecord>>(emptyList())
        override val profiles = MutableStateFlow(ProviderCatalog.defaultProfiles().mapIndexed { i, p -> p.copy(id = i + 1L) })
        override val logs = MutableStateFlow<List<RequestLogEntry>>(emptyList())
        override val conversations = MutableStateFlow<List<ChatConversation>>(emptyList())
        override val settings = MutableStateFlow(RouterSettings(unifiedApiKey = "freellmapi-test-key"))
        private val msgMap = mutableMapOf<String, MutableList<ChatMessage>>()

        override fun decryptKey(record: ApiKeyRecord) = if (record.keyless) "" else cipher.decrypt(record.encryptedKey)
        override fun addKey(platform: String, label: String, rawKey: String, baseUrl: String?, monthlyRequestCap: Int, monthlyTokenCap: Long, dailyRequestCap: Int, dailyTokenCap: Long): ApiKeyRecord {
            val rec = ApiKeyRecord(
                id = idGen.getAndIncrement(),
                platform = platform,
                label = label,
                encryptedKey = if (rawKey.isEmpty()) "" else cipher.encrypt(rawKey),
                maskedKey = KeyVaultCipher.maskKey(rawKey),
                baseUrl = baseUrl,
                keyless = rawKey.isEmpty()
            )
            keys.value = keys.value + rec
            return rec
        }
        override fun updateKeyStatus(id: Long, status: KeyStatus, error: String?) {
            keys.value = keys.value.map { if (it.id == id) it.copy(status = status, lastError = error) else it }
        }
        override fun setKeyEnabled(id: Long, enabled: Boolean) {
            keys.value = keys.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        }
        override fun deleteKey(id: Long) { keys.value = keys.value.filterNot { it.id == id } }
        override fun upsertModel(model: LlmModel): Long {
            val id = if (model.id > 0) model.id else idGen.getAndIncrement()
            models.value = models.value.filterNot { it.platform == model.platform && it.modelId == model.modelId } + model.copy(id = id)
            return id
        }
        override fun setModelEnabled(id: Long, enabled: Boolean) {
            models.value = models.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        }
        override fun reorderModels(orderedIds: List<Long>) = Unit
        override fun saveProfile(profile: RoutingProfile): Long = 1L
        override fun deleteProfile(id: Long) = Unit
        override fun recordLog(entry: RequestLogEntry) { logs.value = listOf(entry.copy(id = idGen.getAndIncrement())) + logs.value }
        override fun clearLogs() { logs.value = emptyList() }
        override fun getModelStatsMap(windowMs: Long): Map<String, ModelStats> = emptyMap()
        override fun upsertConversation(conv: ChatConversation) = Unit
        override fun deleteConversation(id: String) = Unit
        override fun getMessages(conversationId: String): List<ChatMessage> = msgMap[conversationId].orEmpty()
        override fun saveMessage(conversationId: String, msg: ChatMessage) {
            msgMap.getOrPut(conversationId) { mutableListOf() }.add(msg)
        }
        override fun updateSettings(transform: (RouterSettings) -> RouterSettings) { settings.value = transform(settings.value) }
        override fun regenerateUnifiedApiKey(): String = "freellmapi-rotated"
    }

    private class FakeProviderClient(
        private val failingPlatforms: Set<String> = emptySet()
    ) : LlmProviderClient {
        override suspend fun complete(
            provider: ProviderSpec,
            model: LlmModel,
            apiKey: String,
            customBaseUrl: String?,
            request: ProviderCallRequest,
            onStreamDelta: (suspend (String, String?) -> Unit)?
        ): ProviderCallResponse {
            if (provider.id in failingPlatforms) {
                throw ProviderHttpException(429, "Rate limit exceeded on ${provider.id}", retryAfterSeconds = 60)
            }
            val answer = "Reply from ${provider.id}/${model.modelId}"
            onStreamDelta?.invoke(answer, null)
            return ProviderCallResponse(
                content = answer,
                promptTokens = 12,
                completionTokens = 8,
                totalTokens = 20,
                latencyMs = 45L,
                ttftMs = 15L
            )
        }
        override suspend fun validateKey(provider: ProviderSpec, apiKey: String, customBaseUrl: String?) = Result.success("OK")
        override suspend fun discoverModels(provider: ProviderSpec, apiKey: String, customBaseUrl: String?) = Result.success(emptyList<LlmModel>())
        override suspend fun syncCatalogFromUrl(feedUrl: String) = Result.success("v1" to emptyList<LlmModel>())
        override suspend fun embed(provider: ProviderSpec, modelId: String, apiKey: String, customBaseUrl: String?, inputs: List<String>) = JSONObject()
    }

    @Test
    fun automaticFailoverSwitchesOn429AndCoolsDownFailedModel() = runBlocking {
        val store = InMemoryStore()
        store.addKey("google", "Google Key", "AIzaTestKey123")
        store.addKey("groq", "Groq Key", "gsk_TestKey123")
        store.updateSettings { it.copy(strategy = RoutingStrategy.PRIORITY, exploreEnabled = false) }

        val router = SmartRouter(store, FakeProviderClient(failingPlatforms = setOf("google")))
        val result = router.routeChat(
            RouteRequest(
                modelSpec = "auto",
                messages = listOf(ChatMessage(id = "u1", role = "user", content = "Hello"))
            )
        )

        assertEquals("groq", result.routedPlatform)
        assertTrue("Should record failover from Google to Groq", result.failoverCount >= 1)
        assertTrue("Logs should capture failed + succeeded attempts", store.logs.value.size >= 2)
    }

    @Test
    fun fusionModeSynthesizesMultipleDiverseDrafts() = runBlocking {
        val store = InMemoryStore()
        store.addKey("google", "Google Key", "AIzaTestKey123")
        store.addKey("groq", "Groq Key", "gsk_TestKey123")
        store.addKey("cerebras", "Cerebras Key", "csk-TestKey123")
        store.updateSettings { it.copy(fusionPanelSize = 3, exploreEnabled = false) }

        val router = SmartRouter(store, FakeProviderClient())
        val result = router.routeChat(
            RouteRequest(
                modelSpec = "fusion",
                messages = listOf(ChatMessage(id = "u1", role = "user", content = "Compare sorting algorithms")),
                forceFusion = true
            )
        )

        assertEquals("fusion", result.strategyUsed)
        assertEquals(3, result.fusionDrafts.size)
        assertTrue(result.routedDisplayName.startsWith("Fusion"))
    }

    @Test
    fun localGatewayServesOpenAiAndAnthropicEndpointsOverHttp() = runBlocking {
        val store = InMemoryStore()
        store.addKey("groq", "Groq Key", "gsk_TestKey123")
        val router = SmartRouter(store, FakeProviderClient())
        val gateway = LocalGatewayServer(store, router)
        gateway.start(port = 0, bindLan = false) // ephemeral port

        try {
            val port = gateway.state.value.port
            assertTrue(gateway.state.value.running)
            val http = OkHttpClient()
            val jsonMedia = "application/json".toMediaType()

            // 1. Health endpoint
            http.newCall(Request.Builder().url("http://127.0.0.1:$port/health").get().build()).execute().use { res ->
                assertEquals(200, res.code)
                val obj = JSONObject(res.body!!.string())
                assertEquals("ok", obj.getString("status"))
            }

            // 2. Unauthorized check
            http.newCall(Request.Builder().url("http://127.0.0.1:$port/v1/models").get().build()).execute().use { res ->
                assertEquals(401, res.code)
            }

            // 3. OpenAI /v1/chat/completions
            val chatBody = JSONObject()
                .put("model", "auto")
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Hi")))
            val chatReq = Request.Builder()
                .url("http://127.0.0.1:$port/v1/chat/completions")
                .header("Authorization", "Bearer freellmapi-test-key")
                .post(chatBody.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(chatReq).execute().use { res ->
                assertEquals(200, res.code)
                assertTrue(res.header("X-Routed-Via")?.startsWith("groq/") == true)
                val obj = JSONObject(res.body!!.string())
                assertEquals("chat.completion", obj.getString("object"))
            }

            // 4. Anthropic /v1/messages bridge
            val anthBody = JSONObject()
                .put("model", "claude-sonnet-4-5")
                .put("max_tokens", 128)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Hi from Claude Code")))
            val anthReq = Request.Builder()
                .url("http://127.0.0.1:$port/v1/messages")
                .header("x-api-key", "freellmapi-test-key")
                .post(anthBody.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(anthReq).execute().use { res ->
                assertEquals(200, res.code)
                assertTrue(res.header("X-Routed-Via")?.startsWith("groq/") == true)
                val obj = JSONObject(res.body!!.string())
                assertEquals("message", obj.getString("type"))
                assertEquals("assistant", obj.getString("role"))
            }
        } finally {
            gateway.stop()
        }
    }
}
