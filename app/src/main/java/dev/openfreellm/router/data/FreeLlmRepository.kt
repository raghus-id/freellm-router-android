package dev.openfreellm.router.data

import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.db.AppDatabase
import dev.openfreellm.router.data.model.*
import dev.openfreellm.router.data.security.KeyVaultCipher
import dev.openfreellm.router.data.security.VaultCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/**
 * Unified reactive repository interface so Android SQLite storage and JVM unit tests
 * share identical router/analytics/vault semantics.
 */
interface FreeLlmStore {
    val models: StateFlow<List<LlmModel>>
    val keys: StateFlow<List<ApiKeyRecord>>
    val profiles: StateFlow<List<RoutingProfile>>
    val logs: StateFlow<List<RequestLogEntry>>
    val conversations: StateFlow<List<ChatConversation>>
    val settings: StateFlow<RouterSettings>

    fun decryptKey(record: ApiKeyRecord): String
    fun addKey(
        platform: String,
        label: String,
        rawKey: String,
        baseUrl: String? = null,
        monthlyRequestCap: Int = 0,
        monthlyTokenCap: Long = 0L,
        dailyRequestCap: Int = 0,
        dailyTokenCap: Long = 0L
    ): ApiKeyRecord

    fun updateKeyStatus(id: Long, status: KeyStatus, error: String? = null)
    fun setKeyEnabled(id: Long, enabled: Boolean)
    fun deleteKey(id: Long)

    fun upsertModel(model: LlmModel): Long
    fun setModelEnabled(id: Long, enabled: Boolean)
    fun reorderModels(orderedIds: List<Long>)

    fun saveProfile(profile: RoutingProfile): Long
    fun deleteProfile(id: Long)

    fun recordLog(entry: RequestLogEntry)
    fun clearLogs()
    fun getModelStatsMap(windowMs: Long = 24L * 60 * 60 * 1000): Map<String, ModelStats>

    fun upsertConversation(conv: ChatConversation)
    fun deleteConversation(id: String)
    fun getMessages(conversationId: String): List<ChatMessage>
    fun saveMessage(conversationId: String, msg: ChatMessage)

    fun updateSettings(transform: (RouterSettings) -> RouterSettings)
    fun regenerateUnifiedApiKey(): String
}

class SqliteFreeLlmStore(
    private val db: AppDatabase,
    private val cipher: VaultCipher = KeyVaultCipher()
) : FreeLlmStore {

    private val _models = MutableStateFlow(db.getAllModels())
    override val models: StateFlow<List<LlmModel>> = _models.asStateFlow()

    private val _keys = MutableStateFlow(db.getAllKeys())
    override val keys: StateFlow<List<ApiKeyRecord>> = _keys.asStateFlow()

    private val _profiles = MutableStateFlow(db.getAllProfiles())
    override val profiles: StateFlow<List<RoutingProfile>> = _profiles.asStateFlow()

    private val _logs = MutableStateFlow(db.getLogsSince(System.currentTimeMillis() - 90L * 86_400_000L, 1000))
    override val logs: StateFlow<List<RequestLogEntry>> = _logs.asStateFlow()

    private val _conversations = MutableStateFlow(db.getConversations())
    override val conversations: StateFlow<List<ChatConversation>> = _conversations.asStateFlow()

    private val _settings = MutableStateFlow(db.loadSettings())
    override val settings: StateFlow<RouterSettings> = _settings.asStateFlow()

    override fun decryptKey(record: ApiKeyRecord): String {
        if (record.keyless || record.encryptedKey.isEmpty()) return ""
        return runCatching { cipher.decrypt(record.encryptedKey) }.getOrDefault("")
    }

    override fun addKey(
        platform: String,
        label: String,
        rawKey: String,
        baseUrl: String?,
        monthlyRequestCap: Int,
        monthlyTokenCap: Long,
        dailyRequestCap: Int,
        dailyTokenCap: Long
    ): ApiKeyRecord {
        val cleaned = rawKey.trim()
        val spec = ProviderCatalog.getProvider(platform)
        val isKeyless = cleaned.isEmpty() && (spec?.keyless == true)
        val encrypted = if (isKeyless) "" else cipher.encrypt(cleaned)
        val masked = if (isKeyless) "keyless" else KeyVaultCipher.maskKey(cleaned)
        val record = ApiKeyRecord(
            platform = platform.lowercase(),
            label = label.ifBlank { "${spec?.displayName ?: platform} Key" },
            encryptedKey = encrypted,
            maskedKey = masked,
            baseUrl = baseUrl?.trim()?.takeIf { it.isNotEmpty() },
            status = if (isKeyless) KeyStatus.HEALTHY else KeyStatus.UNKNOWN,
            enabled = true,
            keyless = isKeyless,
            createdAtMs = System.currentTimeMillis(),
            monthlyRequestCap = monthlyRequestCap,
            monthlyTokenCap = monthlyTokenCap,
            dailyRequestCap = dailyRequestCap,
            dailyTokenCap = dailyTokenCap
        )
        val id = db.insertKey(record)
        _keys.value = db.getAllKeys()
        return record.copy(id = id)
    }

    override fun updateKeyStatus(id: Long, status: KeyStatus, error: String?) {
        db.updateKeyStatus(id, status, error)
        _keys.value = db.getAllKeys()
    }

    override fun setKeyEnabled(id: Long, enabled: Boolean) {
        db.setKeyEnabled(id, enabled)
        _keys.value = db.getAllKeys()
    }

    override fun deleteKey(id: Long) {
        db.deleteKey(id)
        _keys.value = db.getAllKeys()
    }

    override fun upsertModel(model: LlmModel): Long {
        val id = db.upsertModel(model)
        _models.value = db.getAllModels()
        return id
    }

    override fun setModelEnabled(id: Long, enabled: Boolean) {
        db.setModelEnabled(id, enabled)
        _models.value = db.getAllModels()
    }

    override fun reorderModels(orderedIds: List<Long>) {
        db.updateModelPriorities(orderedIds)
        _models.value = db.getAllModels()
    }

    override fun saveProfile(profile: RoutingProfile): Long {
        val id = db.saveProfile(profile)
        _profiles.value = db.getAllProfiles()
        return id
    }

    override fun deleteProfile(id: Long) {
        db.deleteProfile(id)
        _profiles.value = db.getAllProfiles()
    }

    override fun recordLog(entry: RequestLogEntry) {
        db.insertLog(entry)
        _logs.value = db.getLogsSince(System.currentTimeMillis() - 90L * 86_400_000L, 1000)
    }

    override fun clearLogs() {
        db.clearLogs()
        _logs.value = emptyList()
    }

    override fun getModelStatsMap(windowMs: Long): Map<String, ModelStats> {
        val now = System.currentTimeMillis()
        val cutoff = now - windowMs
        val minuteCutoff = now - 60_000L
        val recent = _logs.value.filter { it.timestampMs >= cutoff }
        return recent.groupBy { "${it.platform}/${it.modelId}" }.mapValues { (key, entries) ->
            val successes = entries.count { it.success }
            val rateLimits = entries.count { it.statusCode == 429 }
            val latEntries = entries.filter { it.latencyMs > 0 }
            val ttftEntries = entries.filter { it.ttftMs > 0 }
            val lastMin = entries.filter { it.timestampMs >= minuteCutoff }
            ModelStats(
                modelFullKey = key,
                totalRequests = entries.size,
                successes = successes,
                rateLimitHits = rateLimits,
                avgLatencyMs = if (latEntries.isEmpty()) 1500.0 else latEntries.map { it.latencyMs }.average(),
                avgTtftMs = if (ttftEntries.isEmpty()) 600.0 else ttftEntries.map { it.ttftMs }.average(),
                tokensUsedToday = entries.sumOf { it.totalTokens.toLong() },
                requestsToday = entries.size,
                requestsLastMinute = lastMin.size,
                tokensLastMinute = lastMin.sumOf { it.totalTokens.toLong() }
            )
        }
    }

    override fun upsertConversation(conv: ChatConversation) {
        db.upsertConversation(conv)
        _conversations.value = db.getConversations()
    }

    override fun deleteConversation(id: String) {
        db.deleteConversation(id)
        _conversations.value = db.getConversations()
    }

    override fun getMessages(conversationId: String): List<ChatMessage> = db.getMessages(conversationId)

    override fun saveMessage(conversationId: String, msg: ChatMessage) {
        db.upsertMessage(conversationId, msg)
    }

    override fun updateSettings(transform: (RouterSettings) -> RouterSettings) {
        val updated = transform(_settings.value)
        db.saveSettings(updated)
        _settings.value = updated
    }

    override fun regenerateUnifiedApiKey(): String {
        val randomBytes = ByteArray(18).also { SecureRandom().nextBytes(it) }
        val newKey = "freellmapi-" + randomBytes.joinToString("") { "%02x".format(it) }
        updateSettings { it.copy(unifiedApiKey = newKey) }
        return newKey
    }
}
