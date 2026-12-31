package dev.openfreellm.router.data.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.model.*
import dev.openfreellm.router.data.security.KeyVaultCipher
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom

class AppDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "openfreellm_router.db"
        private const val DB_VERSION = 1
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE models (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                platform TEXT NOT NULL,
                model_id TEXT NOT NULL,
                display_name TEXT NOT NULL,
                intelligence_rank INTEGER NOT NULL DEFAULT 5,
                speed_rank INTEGER NOT NULL DEFAULT 5,
                size_label TEXT NOT NULL DEFAULT 'Large',
                rpm_limit INTEGER,
                rpd_limit INTEGER,
                tpm_limit INTEGER,
                tpd_limit INTEGER,
                monthly_token_budget TEXT NOT NULL DEFAULT '~10M',
                context_window INTEGER NOT NULL DEFAULT 128000,
                enabled INTEGER NOT NULL DEFAULT 1,
                supports_vision INTEGER NOT NULL DEFAULT 0,
                supports_tools INTEGER NOT NULL DEFAULT 1,
                supports_reasoning INTEGER NOT NULL DEFAULT 0,
                priority INTEGER NOT NULL DEFAULT 100,
                source TEXT NOT NULL DEFAULT 'CATALOG',
                UNIQUE(platform, model_id)
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE api_keys (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                platform TEXT NOT NULL,
                label TEXT NOT NULL,
                encrypted_key TEXT NOT NULL,
                masked_key TEXT NOT NULL,
                base_url TEXT,
                status TEXT NOT NULL DEFAULT 'UNKNOWN',
                enabled INTEGER NOT NULL DEFAULT 1,
                keyless INTEGER NOT NULL DEFAULT 0,
                created_at_ms INTEGER NOT NULL,
                last_checked_at_ms INTEGER,
                last_error TEXT,
                monthly_request_cap INTEGER NOT NULL DEFAULT 0,
                monthly_token_cap INTEGER NOT NULL DEFAULT 0,
                daily_request_cap INTEGER NOT NULL DEFAULT 0,
                daily_token_cap INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE routing_profiles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                description TEXT NOT NULL DEFAULT '',
                strategy_override TEXT,
                model_keys_json TEXT NOT NULL DEFAULT '[]',
                require_vision INTEGER NOT NULL DEFAULT 0,
                require_tools INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE request_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                platform TEXT NOT NULL,
                model_id TEXT NOT NULL,
                display_name TEXT NOT NULL,
                key_label TEXT NOT NULL DEFAULT '',
                status_code INTEGER NOT NULL DEFAULT 200,
                success INTEGER NOT NULL DEFAULT 1,
                latency_ms INTEGER NOT NULL DEFAULT 0,
                ttft_ms INTEGER NOT NULL DEFAULT 0,
                prompt_tokens INTEGER NOT NULL DEFAULT 0,
                completion_tokens INTEGER NOT NULL DEFAULT 0,
                total_tokens INTEGER NOT NULL DEFAULT 0,
                compression_saved_tokens INTEGER NOT NULL DEFAULT 0,
                strategy_used TEXT NOT NULL DEFAULT 'balanced',
                failover_count INTEGER NOT NULL DEFAULT 0,
                error_message TEXT,
                client_surface TEXT NOT NULL DEFAULT 'playground'
            )
        """.trimIndent())

        db.execSQL("CREATE INDEX idx_logs_ts ON request_logs(timestamp_ms DESC)")
        db.execSQL("CREATE INDEX idx_logs_model ON request_logs(platform, model_id)")

        db.execSQL("""
            CREATE TABLE conversations (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                sticky_model_key TEXT,
                sticky_expires_at_ms INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE chat_messages (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                reasoning_content TEXT,
                attachments_json TEXT NOT NULL DEFAULT '[]',
                routed_via TEXT,
                latency_ms INTEGER,
                ttft_ms INTEGER,
                total_tokens INTEGER,
                compression_saved_tokens INTEGER,
                fusion_drafts_json TEXT NOT NULL DEFAULT '[]',
                timestamp_ms INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("CREATE INDEX idx_messages_conv ON chat_messages(conversation_id, timestamp_ms ASC)")

        db.execSQL("""
            CREATE TABLE settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
        """.trimIndent())

        seedInitialData(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun seedInitialData(db: SQLiteDatabase) {
        db.beginTransaction()
        try {
            // Seed built-in models
            for (m in ProviderCatalog.defaultModels()) {
                val cv = ContentValues().apply {
                    put("platform", m.platform)
                    put("model_id", m.modelId)
                    put("display_name", m.displayName)
                    put("intelligence_rank", m.intelligenceRank)
                    put("speed_rank", m.speedRank)
                    put("size_label", m.sizeLabel)
                    m.rpmLimit?.let { put("rpm_limit", it) }
                    m.rpdLimit?.let { put("rpd_limit", it) }
                    m.tpmLimit?.let { put("tpm_limit", it) }
                    m.tpdLimit?.let { put("tpd_limit", it) }
                    put("monthly_token_budget", m.monthlyTokenBudget)
                    put("context_window", m.contextWindow)
                    put("enabled", if (m.enabled) 1 else 0)
                    put("supports_vision", if (m.supportsVision) 1 else 0)
                    put("supports_tools", if (m.supportsTools) 1 else 0)
                    put("supports_reasoning", if (m.supportsReasoning) 1 else 0)
                    put("priority", m.priority)
                    put("source", m.source.name)
                }
                db.insertWithOnConflict("models", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }

            // Seed keyless zero-setup providers so the app works immediately out of the box
            val now = System.currentTimeMillis()
            val keylessProviders = listOf(
                Triple("ovh", "OVH Anonymous (Free)", KeyStatus.HEALTHY),
                Triple("llm7", "LLM7 Anonymous (Free)", KeyStatus.HEALTHY),
                Triple("kilo", "Kilo Gateway Anonymous (Free)", KeyStatus.HEALTHY)
            )
            for ((platform, label, status) in keylessProviders) {
                val cv = ContentValues().apply {
                    put("platform", platform)
                    put("label", label)
                    put("encrypted_key", "")
                    put("masked_key", "keyless")
                    put("status", status.name)
                    put("enabled", 1)
                    put("keyless", 1)
                    put("created_at_ms", now)
                }
                db.insert("api_keys", null, cv)
            }

            // Seed default routing profiles
            for (p in ProviderCatalog.defaultProfiles()) {
                val cv = ContentValues().apply {
                    put("name", p.name)
                    put("description", p.description)
                    p.strategyOverride?.let { put("strategy_override", it.id) }
                    put("model_keys_json", json.encodeToString(p.modelKeys))
                    put("require_vision", if (p.requireVision) 1 else 0)
                    put("require_tools", if (p.requireTools) 1 else 0)
                }
                db.insertWithOnConflict("routing_profiles", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }

            // Generate a unique unified bearer key for the local gateway
            val randomBytes = ByteArray(18).also { SecureRandom().nextBytes(it) }
            val hex = randomBytes.joinToString("") { "%02x".format(it) }
            val unifiedKey = "freellmapi-$hex"
            val settingCv = ContentValues().apply {
                put("key", "unified_api_key")
                put("value", unifiedKey)
            }
            db.insertWithOnConflict("settings", null, settingCv, SQLiteDatabase.CONFLICT_IGNORE)

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- Models ----
    fun getAllModels(): List<LlmModel> {
        val list = mutableListOf<LlmModel>()
        readableDatabase.rawQuery("SELECT * FROM models ORDER BY priority ASC, intelligence_rank ASC", null).use { c ->
            while (c.moveToNext()) {
                list += LlmModel(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    platform = c.getString(c.getColumnIndexOrThrow("platform")),
                    modelId = c.getString(c.getColumnIndexOrThrow("model_id")),
                    displayName = c.getString(c.getColumnIndexOrThrow("display_name")),
                    intelligenceRank = c.getInt(c.getColumnIndexOrThrow("intelligence_rank")),
                    speedRank = c.getInt(c.getColumnIndexOrThrow("speed_rank")),
                    sizeLabel = c.getString(c.getColumnIndexOrThrow("size_label")),
                    rpmLimit = c.getIntOrNull("rpm_limit"),
                    rpdLimit = c.getIntOrNull("rpd_limit"),
                    tpmLimit = c.getIntOrNull("tpm_limit"),
                    tpdLimit = c.getIntOrNull("tpd_limit"),
                    monthlyTokenBudget = c.getString(c.getColumnIndexOrThrow("monthly_token_budget")),
                    contextWindow = c.getInt(c.getColumnIndexOrThrow("context_window")),
                    enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) == 1,
                    supportsVision = c.getInt(c.getColumnIndexOrThrow("supports_vision")) == 1,
                    supportsTools = c.getInt(c.getColumnIndexOrThrow("supports_tools")) == 1,
                    supportsReasoning = c.getInt(c.getColumnIndexOrThrow("supports_reasoning")) == 1,
                    priority = c.getInt(c.getColumnIndexOrThrow("priority")),
                    source = runCatching { ModelSource.valueOf(c.getString(c.getColumnIndexOrThrow("source"))) }
                        .getOrDefault(ModelSource.CATALOG)
                )
            }
        }
        return list
    }

    fun upsertModel(model: LlmModel): Long {
        val cv = ContentValues().apply {
            put("platform", model.platform)
            put("model_id", model.modelId)
            put("display_name", model.displayName)
            put("intelligence_rank", model.intelligenceRank)
            put("speed_rank", model.speedRank)
            put("size_label", model.sizeLabel)
            model.rpmLimit?.let { put("rpm_limit", it) } ?: putNull("rpm_limit")
            model.rpdLimit?.let { put("rpd_limit", it) } ?: putNull("rpd_limit")
            model.tpmLimit?.let { put("tpm_limit", it) } ?: putNull("tpm_limit")
            model.tpdLimit?.let { put("tpd_limit", it) } ?: putNull("tpd_limit")
            put("monthly_token_budget", model.monthlyTokenBudget)
            put("context_window", model.contextWindow)
            put("enabled", if (model.enabled) 1 else 0)
            put("supports_vision", if (model.supportsVision) 1 else 0)
            put("supports_tools", if (model.supportsTools) 1 else 0)
            put("supports_reasoning", if (model.supportsReasoning) 1 else 0)
            put("priority", model.priority)
            put("source", model.source.name)
        }
        val existingId = readableDatabase.rawQuery(
            "SELECT id FROM models WHERE platform = ? AND model_id = ?",
            arrayOf(model.platform, model.modelId)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

        return if (existingId != null) {
            writableDatabase.update("models", cv, "id = ?", arrayOf(existingId.toString()))
            existingId
        } else {
            writableDatabase.insert("models", null, cv)
        }
    }

    fun setModelEnabled(id: Long, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("models", cv, "id = ?", arrayOf(id.toString()))
    }

    fun updateModelPriorities(orderedIds: List<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            orderedIds.forEachIndexed { idx, id ->
                val cv = ContentValues().apply { put("priority", idx + 1) }
                db.update("models", cv, "id = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- API Keys ----
    fun getAllKeys(): List<ApiKeyRecord> {
        val list = mutableListOf<ApiKeyRecord>()
        readableDatabase.rawQuery("SELECT * FROM api_keys ORDER BY keyless ASC, created_at_ms DESC", null).use { c ->
            while (c.moveToNext()) {
                list += ApiKeyRecord(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    platform = c.getString(c.getColumnIndexOrThrow("platform")),
                    label = c.getString(c.getColumnIndexOrThrow("label")),
                    encryptedKey = c.getString(c.getColumnIndexOrThrow("encrypted_key")),
                    maskedKey = c.getString(c.getColumnIndexOrThrow("masked_key")),
                    baseUrl = c.getStringOrNull("base_url"),
                    status = runCatching { KeyStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status"))) }
                        .getOrDefault(KeyStatus.UNKNOWN),
                    enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) == 1,
                    keyless = c.getInt(c.getColumnIndexOrThrow("keyless")) == 1,
                    createdAtMs = c.getLong(c.getColumnIndexOrThrow("created_at_ms")),
                    lastCheckedAtMs = c.getLongOrNull("last_checked_at_ms"),
                    lastError = c.getStringOrNull("last_error"),
                    monthlyRequestCap = c.getInt(c.getColumnIndexOrThrow("monthly_request_cap")),
                    monthlyTokenCap = c.getLong(c.getColumnIndexOrThrow("monthly_token_cap")),
                    dailyRequestCap = c.getInt(c.getColumnIndexOrThrow("daily_request_cap")),
                    dailyTokenCap = c.getLong(c.getColumnIndexOrThrow("daily_token_cap"))
                )
            }
        }
        return list
    }

    fun insertKey(key: ApiKeyRecord): Long {
        val cv = ContentValues().apply {
            put("platform", key.platform)
            put("label", key.label)
            put("encrypted_key", key.encryptedKey)
            put("masked_key", key.maskedKey)
            key.baseUrl?.let { put("base_url", it) }
            put("status", key.status.name)
            put("enabled", if (key.enabled) 1 else 0)
            put("keyless", if (key.keyless) 1 else 0)
            put("created_at_ms", key.createdAtMs)
            key.lastCheckedAtMs?.let { put("last_checked_at_ms", it) }
            key.lastError?.let { put("last_error", it) }
            put("monthly_request_cap", key.monthlyRequestCap)
            put("monthly_token_cap", key.monthlyTokenCap)
            put("daily_request_cap", key.dailyRequestCap)
            put("daily_token_cap", key.dailyTokenCap)
        }
        return writableDatabase.insert("api_keys", null, cv)
    }

    fun updateKeyStatus(id: Long, status: KeyStatus, lastError: String?) {
        val cv = ContentValues().apply {
            put("status", status.name)
            put("last_checked_at_ms", System.currentTimeMillis())
            if (lastError != null) put("last_error", lastError) else putNull("last_error")
        }
        writableDatabase.update("api_keys", cv, "id = ?", arrayOf(id.toString()))
    }

    fun setKeyEnabled(id: Long, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("api_keys", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteKey(id: Long) {
        writableDatabase.delete("api_keys", "id = ?", arrayOf(id.toString()))
    }

    // ---- Routing Profiles ----
    fun getAllProfiles(): List<RoutingProfile> {
        val list = mutableListOf<RoutingProfile>()
        readableDatabase.rawQuery("SELECT * FROM routing_profiles ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) {
                val keysJson = c.getString(c.getColumnIndexOrThrow("model_keys_json"))
                val keys = runCatching { json.decodeFromString<List<String>>(keysJson) }.getOrDefault(emptyList())
                val strat = c.getStringOrNull("strategy_override")?.let { RoutingStrategy.fromId(it) }
                list += RoutingProfile(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    name = c.getString(c.getColumnIndexOrThrow("name")),
                    description = c.getString(c.getColumnIndexOrThrow("description")),
                    strategyOverride = strat,
                    modelKeys = keys,
                    requireVision = c.getInt(c.getColumnIndexOrThrow("require_vision")) == 1,
                    requireTools = c.getInt(c.getColumnIndexOrThrow("require_tools")) == 1
                )
            }
        }
        return list
    }

    fun saveProfile(profile: RoutingProfile): Long {
        val cv = ContentValues().apply {
            put("name", profile.name)
            put("description", profile.description)
            profile.strategyOverride?.let { put("strategy_override", it.id) } ?: putNull("strategy_override")
            put("model_keys_json", json.encodeToString(profile.modelKeys))
            put("require_vision", if (profile.requireVision) 1 else 0)
            put("require_tools", if (profile.requireTools) 1 else 0)
        }
        return if (profile.id > 0L) {
            writableDatabase.update("routing_profiles", cv, "id = ?", arrayOf(profile.id.toString()))
            profile.id
        } else {
            writableDatabase.insertWithOnConflict("routing_profiles", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun deleteProfile(id: Long) {
        writableDatabase.delete("routing_profiles", "id = ? AND name != 'default'", arrayOf(id.toString()))
    }

    // ---- Request Logs ----
    fun insertLog(entry: RequestLogEntry): Long {
        val cv = ContentValues().apply {
            put("timestamp_ms", entry.timestampMs)
            put("platform", entry.platform)
            put("model_id", entry.modelId)
            put("display_name", entry.displayName)
            put("key_label", entry.keyLabel)
            put("status_code", entry.statusCode)
            put("success", if (entry.success) 1 else 0)
            put("latency_ms", entry.latencyMs)
            put("ttft_ms", entry.ttftMs)
            put("prompt_tokens", entry.promptTokens)
            put("completion_tokens", entry.completionTokens)
            put("total_tokens", entry.totalTokens)
            put("compression_saved_tokens", entry.compressionSavedTokens)
            put("strategy_used", entry.strategyUsed)
            put("failover_count", entry.failoverCount)
            entry.errorMessage?.let { put("error_message", it) }
            put("client_surface", entry.clientSurface)
        }
        return writableDatabase.insert("request_logs", null, cv)
    }

    fun getLogsSince(sinceMs: Long, limit: Int = 500): List<RequestLogEntry> {
        val list = mutableListOf<RequestLogEntry>()
        readableDatabase.rawQuery(
            "SELECT * FROM request_logs WHERE timestamp_ms >= ? ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list += RequestLogEntry(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    timestampMs = c.getLong(c.getColumnIndexOrThrow("timestamp_ms")),
                    platform = c.getString(c.getColumnIndexOrThrow("platform")),
                    modelId = c.getString(c.getColumnIndexOrThrow("model_id")),
                    displayName = c.getString(c.getColumnIndexOrThrow("display_name")),
                    keyLabel = c.getString(c.getColumnIndexOrThrow("key_label")),
                    statusCode = c.getInt(c.getColumnIndexOrThrow("status_code")),
                    success = c.getInt(c.getColumnIndexOrThrow("success")) == 1,
                    latencyMs = c.getLong(c.getColumnIndexOrThrow("latency_ms")),
                    ttftMs = c.getLong(c.getColumnIndexOrThrow("ttft_ms")),
                    promptTokens = c.getInt(c.getColumnIndexOrThrow("prompt_tokens")),
                    completionTokens = c.getInt(c.getColumnIndexOrThrow("completion_tokens")),
                    totalTokens = c.getInt(c.getColumnIndexOrThrow("total_tokens")),
                    compressionSavedTokens = c.getInt(c.getColumnIndexOrThrow("compression_saved_tokens")),
                    strategyUsed = c.getString(c.getColumnIndexOrThrow("strategy_used")),
                    failoverCount = c.getInt(c.getColumnIndexOrThrow("failover_count")),
                    errorMessage = c.getStringOrNull("error_message"),
                    clientSurface = c.getString(c.getColumnIndexOrThrow("client_surface"))
                )
            }
        }
        return list
    }

    fun clearLogs() {
        writableDatabase.delete("request_logs", null, null)
    }

    // ---- Conversations & Messages ----
    fun getConversations(): List<ChatConversation> {
        val list = mutableListOf<ChatConversation>()
        readableDatabase.rawQuery("SELECT * FROM conversations ORDER BY updated_at_ms DESC", null).use { c ->
            while (c.moveToNext()) {
                list += ChatConversation(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    title = c.getString(c.getColumnIndexOrThrow("title")),
                    updatedAtMs = c.getLong(c.getColumnIndexOrThrow("updated_at_ms")),
                    stickyModelKey = c.getStringOrNull("sticky_model_key"),
                    stickyExpiresAtMs = c.getLong(c.getColumnIndexOrThrow("sticky_expires_at_ms"))
                )
            }
        }
        return list
    }

    fun upsertConversation(conv: ChatConversation) {
        val cv = ContentValues().apply {
            put("id", conv.id)
            put("title", conv.title)
            put("updated_at_ms", conv.updatedAtMs)
            conv.stickyModelKey?.let { put("sticky_model_key", it) } ?: putNull("sticky_model_key")
            put("sticky_expires_at_ms", conv.stickyExpiresAtMs)
        }
        writableDatabase.insertWithOnConflict("conversations", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteConversation(id: String) {
        writableDatabase.delete("chat_messages", "conversation_id = ?", arrayOf(id))
        writableDatabase.delete("conversations", "id = ?", arrayOf(id))
    }

    fun getMessages(conversationId: String): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT * FROM chat_messages WHERE conversation_id = ? ORDER BY timestamp_ms ASC",
            arrayOf(conversationId)
        ).use { c ->
            while (c.moveToNext()) {
                val attachJson = c.getString(c.getColumnIndexOrThrow("attachments_json"))
                val draftsJson = c.getString(c.getColumnIndexOrThrow("fusion_drafts_json"))
                list += ChatMessage(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    role = c.getString(c.getColumnIndexOrThrow("role")),
                    content = c.getString(c.getColumnIndexOrThrow("content")),
                    reasoningContent = c.getStringOrNull("reasoning_content"),
                    attachments = runCatching { json.decodeFromString<List<ChatAttachment>>(attachJson) }.getOrDefault(emptyList()),
                    routedVia = c.getStringOrNull("routed_via"),
                    latencyMs = c.getLongOrNull("latency_ms"),
                    ttftMs = c.getLongOrNull("ttft_ms"),
                    totalTokens = c.getIntOrNull("total_tokens"),
                    compressionSavedTokens = c.getIntOrNull("compression_saved_tokens"),
                    fusionDrafts = runCatching { json.decodeFromString<List<FusionDraft>>(draftsJson) }.getOrDefault(emptyList()),
                    timestampMs = c.getLong(c.getColumnIndexOrThrow("timestamp_ms"))
                )
            }
        }
        return list
    }

    fun upsertMessage(conversationId: String, msg: ChatMessage) {
        val cv = ContentValues().apply {
            put("id", msg.id)
            put("conversation_id", conversationId)
            put("role", msg.role)
            put("content", msg.content)
            msg.reasoningContent?.let { put("reasoning_content", it) } ?: putNull("reasoning_content")
            put("attachments_json", json.encodeToString(msg.attachments))
            msg.routedVia?.let { put("routed_via", it) } ?: putNull("routed_via")
            msg.latencyMs?.let { put("latency_ms", it) } ?: putNull("latency_ms")
            msg.ttftMs?.let { put("ttft_ms", it) } ?: putNull("ttft_ms")
            msg.totalTokens?.let { put("total_tokens", it) } ?: putNull("total_tokens")
            msg.compressionSavedTokens?.let { put("compression_saved_tokens", it) } ?: putNull("compression_saved_tokens")
            put("fusion_drafts_json", json.encodeToString(msg.fusionDrafts))
            put("timestamp_ms", msg.timestampMs)
        }
        writableDatabase.insertWithOnConflict("chat_messages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- Settings ----
    fun getSetting(key: String): String? {
        return readableDatabase.rawQuery("SELECT value FROM settings WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun setSetting(key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        writableDatabase.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadSettings(): RouterSettings {
        val defaults = RouterSettings()
        val customWeights = getSetting("custom_weights")?.let {
            runCatching { json.decodeFromString<RoutingWeights>(it) }.getOrNull()
        } ?: defaults.customWeights
        val peakHours = getSetting("peak_hours")?.let {
            runCatching { json.decodeFromString<PeakHoursConfig>(it) }.getOrNull()
        } ?: defaults.peakHours

        return RouterSettings(
            strategy = getSetting("routing_strategy")?.let { RoutingStrategy.fromId(it) } ?: defaults.strategy,
            customWeights = customWeights,
            keySelection = getSetting("key_selection")?.let { KeySelectionStrategy.fromId(it) } ?: defaults.keySelection,
            peakHours = peakHours,
            exploreEnabled = getSetting("explore_enabled")?.toBooleanStrictOrNull() ?: defaults.exploreEnabled,
            compressionEnabled = getSetting("compression_enabled")?.toBooleanStrictOrNull() ?: defaults.compressionEnabled,
            fusionEnabled = getSetting("fusion_enabled")?.toBooleanStrictOrNull() ?: defaults.fusionEnabled,
            fusionPanelSize = getSetting("fusion_panel_size")?.toIntOrNull() ?: defaults.fusionPanelSize,
            stickySessionMinutes = getSetting("sticky_session_minutes")?.toIntOrNull() ?: defaults.stickySessionMinutes,
            contextHandoffEnabled = getSetting("context_handoff_enabled")?.toBooleanStrictOrNull() ?: defaults.contextHandoffEnabled,
            gatewayPort = getSetting("gateway_port")?.toIntOrNull() ?: defaults.gatewayPort,
            gatewayBindLan = getSetting("gateway_bind_lan")?.toBooleanStrictOrNull() ?: defaults.gatewayBindLan,
            gatewayWakeLock = getSetting("gateway_wake_lock")?.toBooleanStrictOrNull() ?: defaults.gatewayWakeLock,
            unifiedApiKey = getSetting("unified_api_key") ?: defaults.unifiedApiKey,
            remoteServerMode = getSetting("remote_server_mode")?.toBooleanStrictOrNull() ?: defaults.remoteServerMode,
            remoteServerUrl = getSetting("remote_server_url") ?: defaults.remoteServerUrl,
            remoteApiKey = getSetting("remote_api_key") ?: defaults.remoteApiKey,
            customCatalogFeedUrl = getSetting("custom_catalog_feed_url") ?: defaults.customCatalogFeedUrl,
            lastCatalogSyncMs = getSetting("last_catalog_sync_ms")?.toLongOrNull() ?: defaults.lastCatalogSyncMs,
            lastCatalogVersion = getSetting("last_catalog_version") ?: defaults.lastCatalogVersion,
            themeMode = getSetting("theme_mode") ?: defaults.themeMode
        )
    }

    fun saveSettings(s: RouterSettings) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            setSetting("routing_strategy", s.strategy.id)
            setSetting("custom_weights", json.encodeToString(s.customWeights))
            setSetting("key_selection", s.keySelection.id)
            setSetting("peak_hours", json.encodeToString(s.peakHours))
            setSetting("explore_enabled", s.exploreEnabled.toString())
            setSetting("compression_enabled", s.compressionEnabled.toString())
            setSetting("fusion_enabled", s.fusionEnabled.toString())
            setSetting("fusion_panel_size", s.fusionPanelSize.toString())
            setSetting("sticky_session_minutes", s.stickySessionMinutes.toString())
            setSetting("context_handoff_enabled", s.contextHandoffEnabled.toString())
            setSetting("gateway_port", s.gatewayPort.toString())
            setSetting("gateway_bind_lan", s.gatewayBindLan.toString())
            setSetting("gateway_wake_lock", s.gatewayWakeLock.toString())
            setSetting("unified_api_key", s.unifiedApiKey)
            setSetting("remote_server_mode", s.remoteServerMode.toString())
            setSetting("remote_server_url", s.remoteServerUrl)
            setSetting("remote_api_key", s.remoteApiKey)
            setSetting("custom_catalog_feed_url", s.customCatalogFeedUrl)
            setSetting("last_catalog_sync_ms", s.lastCatalogSyncMs.toString())
            setSetting("last_catalog_version", s.lastCatalogVersion)
            setSetting("theme_mode", s.themeMode)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun android.database.Cursor.getIntOrNull(col: String): Int? {
        val idx = getColumnIndexOrThrow(col)
        return if (isNull(idx)) null else getInt(idx)
    }

    private fun android.database.Cursor.getLongOrNull(col: String): Long? {
        val idx = getColumnIndexOrThrow(col)
        return if (isNull(idx)) null else getLong(idx)
    }

    private fun android.database.Cursor.getStringOrNull(col: String): String? {
        val idx = getColumnIndexOrThrow(col)
        return if (isNull(idx)) null else getString(idx)
    }
}
