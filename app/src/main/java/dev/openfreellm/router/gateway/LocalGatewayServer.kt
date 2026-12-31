package dev.openfreellm.router.gateway

import dev.openfreellm.router.data.FreeLlmStore
import dev.openfreellm.router.data.model.ChatAttachment
import dev.openfreellm.router.data.model.ChatMessage
import dev.openfreellm.router.engine.RouteRequest
import dev.openfreellm.router.engine.SmartRouter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class GatewayState(
    val running: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 3001,
    val requestsServed: Int = 0,
    val lastRoutedVia: String? = null,
    val lastError: String? = null
) {
    val baseUrl: String get() = "http://$host:$port/v1"
}

/**
 * Lightweight, dependency-free Coroutines HTTP/1.1 + SSE local gateway server.
 * Exposes OpenAI (`/v1/chat/completions`, `/v1/models`) and Anthropic (`/v1/messages`)
 * endpoints directly from Android so Termux, coding agents, or LAN clients can route
 * through all configured free providers behind one unified Bearer key.
 */
class LocalGatewayServer(
    private val store: FreeLlmStore,
    private val router: SmartRouter
) {
    private val _state = MutableStateFlow(GatewayState())
    val state: StateFlow<GatewayState> = _state.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private val requestCounter = AtomicInteger(0)

    @Synchronized
    fun start(port: Int, bindLan: Boolean) {
        if (_state.value.running) return
        val bindHost = if (bindLan) "0.0.0.0" else "127.0.0.1"
        try {
            val socket = ServerSocket(port, 50, InetAddress.getByName(bindHost))
            serverSocket = socket
            val actualPort = socket.localPort
            val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = serverScope
            _state.value = GatewayState(
                running = true,
                host = if (bindLan) "0.0.0.0" else "127.0.0.1",
                port = actualPort,
                requestsServed = requestCounter.get(),
                lastError = null
            )

            serverScope.launch {
                while (isActive && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        launch { handleClient(client) }
                    } catch (_: SocketException) {
                        break
                    } catch (e: Throwable) {
                        _state.value = _state.value.copy(lastError = e.message)
                    }
                }
            }
        } catch (e: Throwable) {
            _state.value = _state.value.copy(running = false, lastError = "Failed to bind port $port: ${e.message}")
        }
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope?.cancel()
        scope = null
        _state.value = _state.value.copy(running = false)
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 120_000
            val input = BufferedInputStream(s.getInputStream())
            val output = BufferedOutputStream(s.getOutputStream())

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.trim().split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullPath = parts[1]
            val path = fullPath.substringBefore("?")

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val k = line.substring(0, colon).trim().lowercase()
                    val v = line.substring(colon + 1).trim()
                    headers[k] = v
                }
            }

            if (method == "OPTIONS") {
                writeResponse(output, 204, "No Content", "text/plain", "")
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 10_000_000) ?: 0
            val bodyBytes = if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
            val bodyStr = String(bodyBytes, Charsets.UTF_8)

            // Health check is unauthenticated
            if (method == "GET" && (path == "/health" || path == "/v1/health")) {
                val settings = store.settings.value
                val payload = JSONObject().apply {
                    put("status", "ok")
                    put("service", "FreeLLMAPI Android Gateway")
                    put("strategy", settings.strategy.id)
                    put("models_enabled", store.models.value.count { it.enabled })
                    put("keys_enabled", store.keys.value.count { it.enabled })
                    put("requests_served", requestCounter.get())
                }
                writeResponse(output, 200, "OK", "application/json", payload.toString())
                return
            }

            // Auth check for /v1/* routes
            val expectedKey = store.settings.value.unifiedApiKey
            if (expectedKey.isNotBlank() && path.startsWith("/v1/")) {
                val authHeader = headers["authorization"]?.removePrefix("Bearer ")?.removePrefix("bearer ")?.trim()
                val xApiKey = headers["x-api-key"]?.trim()
                val provided = authHeader ?: xApiKey
                if (provided != expectedKey) {
                    val err = JSONObject().put("error", JSONObject().apply {
                        put("message", "Invalid API key. Use the unified key shown in the FreeLLMAPI Android Gateway tab.")
                        put("type", "authentication_error")
                    })
                    writeResponse(output, 401, "Unauthorized", "application/json", err.toString())
                    return
                }
            }

            try {
                when {
                    method == "GET" && path == "/v1/models" -> handleListModels(output)
                    method == "POST" && path == "/v1/chat/completions" -> handleOpenAiChat(bodyStr, output)
                    method == "POST" && path == "/v1/messages" -> handleAnthropicMessages(bodyStr, output)
                    else -> {
                        val err = JSONObject().put("error", JSONObject().put("message", "Route not found: $method $path"))
                        writeResponse(output, 404, "Not Found", "application/json", err.toString())
                    }
                }
            } catch (e: Throwable) {
                val err = JSONObject().put("error", JSONObject().apply {
                    put("message", e.message ?: "Internal gateway error")
                    put("type", "router_error")
                })
                writeResponse(output, 502, "Bad Gateway", "application/json", err.toString())
            }
        }
    }

    private fun handleListModels(output: OutputStream) {
        val nowSec = System.currentTimeMillis() / 1000L
        val data = JSONArray()

        fun addModel(id: String, owner: String) {
            data.put(JSONObject().apply {
                put("id", id)
                put("object", "model")
                put("created", nowSec)
                put("owned_by", owner)
            })
        }

        // Virtual routing aliases
        listOf("auto", "auto:balanced", "auto:smartest", "auto:fastest", "auto:reliable", "auto:priority", "auto:decision", "fusion")
            .forEach { addModel(it, "freellmapi") }

        store.profiles.value.forEach { p ->
            if (p.name != "default") addModel("auto:${p.name}", "freellmapi-profile")
        }

        val activePlatforms = store.keys.value.filter { it.enabled }.map { it.platform.lowercase() }.toSet()
        store.models.value.filter { it.enabled && it.platform.lowercase() in activePlatforms }.forEach { m ->
            addModel(m.fullKey, m.platform)
        }

        val root = JSONObject().put("object", "list").put("data", data)
        writeResponse(output, 200, "OK", "application/json", root.toString())
    }

    private suspend fun handleOpenAiChat(bodyStr: String, output: OutputStream) {
        val body = JSONObject(bodyStr)
        val modelSpec = body.optString("model", "auto").ifBlank { "auto" }
        val stream = body.optBoolean("stream", false)
        val temperature = body.optDouble("temperature", 0.7)
        val maxTokens = if (body.has("max_tokens") && !body.isNull("max_tokens")) body.optInt("max_tokens") else null
        val messages = parseOpenAiMessages(body.optJSONArray("messages") ?: JSONArray())

        val req = RouteRequest(
            modelSpec = modelSpec,
            messages = messages,
            temperature = temperature,
            maxTokens = maxTokens,
            stream = stream,
            clientSurface = "gateway-openai"
        )

        val completionId = "chatcmpl-${UUID.randomUUID().toString().take(12)}"
        val created = System.currentTimeMillis() / 1000L

        if (stream) {
            // Stream headers immediately for zero-buffering SSE
            val headerStr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: text/event-stream; charset=utf-8\r\n")
                append("Cache-Control: no-cache\r\n")
                append("Connection: close\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("\r\n")
            }
            output.write(headerStr.toByteArray(Charsets.UTF_8))
            output.flush()

            val result = router.routeChat(req) { cDelta, rDelta ->
                val deltaObj = JSONObject()
                if (cDelta.isNotEmpty()) deltaObj.put("content", cDelta)
                if (!rDelta.isNullOrEmpty()) deltaObj.put("reasoning_content", rDelta)
                val chunk = JSONObject().apply {
                    put("id", completionId)
                    put("object", "chat.completion.chunk")
                    put("created", created)
                    put("model", modelSpec)
                    put("choices", JSONArray().put(JSONObject().apply {
                        put("index", 0)
                        put("delta", deltaObj)
                        put("finish_reason", JSONObject.NULL)
                    }))
                }
                output.write("data: $chunk\n\n".toByteArray(Charsets.UTF_8))
                output.flush()
            }

            val finalChunk = JSONObject().apply {
                put("id", completionId)
                put("object", "chat.completion.chunk")
                put("created", created)
                put("model", result.routedModelId)
                put("choices", JSONArray().put(JSONObject().apply {
                    put("index", 0)
                    put("delta", JSONObject())
                    put("finish_reason", "stop")
                }))
                put("usage", JSONObject().apply {
                    put("prompt_tokens", result.promptTokens)
                    put("completion_tokens", result.completionTokens)
                    put("total_tokens", result.totalTokens)
                })
            }
            output.write("data: $finalChunk\n\ndata: [DONE]\n\n".toByteArray(Charsets.UTF_8))
            output.flush()
            recordServed(result.routedVia)
        } else {
            val result = router.routeChat(req)
            val msgObj = JSONObject().apply {
                put("role", "assistant")
                put("content", result.content)
                result.reasoningContent?.let { put("reasoning_content", it) }
            }
            val respJson = JSONObject().apply {
                put("id", completionId)
                put("object", "chat.completion")
                put("created", created)
                put("model", result.routedModelId)
                put("choices", JSONArray().put(JSONObject().apply {
                    put("index", 0)
                    put("message", msgObj)
                    put("finish_reason", "stop")
                }))
                put("usage", JSONObject().apply {
                    put("prompt_tokens", result.promptTokens)
                    put("completion_tokens", result.completionTokens)
                    put("total_tokens", result.totalTokens)
                })
                put("_routed_via", JSONObject().apply {
                    put("platform", result.routedPlatform)
                    put("model", result.routedModelId)
                })
            }
            recordServed(result.routedVia)
            writeResponse(
                output = output,
                status = 200,
                reason = "OK",
                contentType = "application/json",
                body = respJson.toString(),
                extraHeaders = mapOf(
                    "X-Routed-Via" to result.routedVia,
                    "X-FreeLLMAPI-Latency-Ms" to result.latencyMs.toString(),
                    "X-FreeLLMAPI-Compression-Saved" to result.compressionSavedTokens.toString(),
                    "X-FreeLLMAPI-Failovers" to result.failoverCount.toString()
                )
            )
        }
    }

    /**
     * Anthropic Messages API (`/v1/messages`) wire-format bridge so Claude Code and
     * Anthropic SDKs run natively against your free pool!
     */
    private suspend fun handleAnthropicMessages(bodyStr: String, output: OutputStream) {
        val body = JSONObject(bodyStr)
        val requestedModel = body.optString("model", "auto")
        // Map Claude aliases to smartest free pool unless explicit platform/model was given
        val routedSpec = if (requestedModel.startsWith("claude", ignoreCase = true)) "auto:smartest" else requestedModel
        val stream = body.optBoolean("stream", false)
        val maxTokens = body.optInt("max_tokens", 2048)
        val temperature = body.optDouble("temperature", 0.7)

        val messages = mutableListOf<ChatMessage>()
        val sysRaw = body.opt("system")
        if (sysRaw is String && sysRaw.isNotBlank()) {
            messages += ChatMessage(id = "sys", role = "system", content = sysRaw)
        } else if (sysRaw is JSONArray) {
            val sb = StringBuilder()
            for (i in 0 until sysRaw.length()) {
                sb.append(sysRaw.optJSONObject(i)?.optString("text", "").orEmpty()).append("\n")
            }
            if (sb.isNotBlank()) messages += ChatMessage(id = "sys", role = "system", content = sb.toString().trim())
        }

        val arr = body.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val role = m.optString("role", "user")
            val contentAny = m.opt("content")
            val text = when (contentAny) {
                is String -> contentAny
                is JSONArray -> buildString {
                    for (j in 0 until contentAny.length()) {
                        val blk = contentAny.optJSONObject(j)
                        if (blk?.optString("type") == "text") append(blk.optString("text", ""))
                    }
                }
                else -> ""
            }
            messages += ChatMessage(id = "anth-$i", role = role, content = text)
        }

        val msgId = "msg_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val req = RouteRequest(
            modelSpec = routedSpec,
            messages = messages,
            temperature = temperature,
            maxTokens = maxTokens,
            stream = stream,
            clientSurface = "gateway-anthropic"
        )

        if (stream) {
            val headerStr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: text/event-stream; charset=utf-8\r\n")
                append("Cache-Control: no-cache\r\n")
                append("Connection: close\r\n")
                append("Access-Control-Allow-Origin: *\r\n\r\n")
            }
            output.write(headerStr.toByteArray(Charsets.UTF_8))

            val startEvent = JSONObject().apply {
                put("type", "message_start")
                put("message", JSONObject().apply {
                    put("id", msgId)
                    put("type", "message")
                    put("role", "assistant")
                    put("content", JSONArray())
                    put("model", requestedModel)
                })
            }
            output.write("event: message_start\ndata: $startEvent\n\n".toByteArray(Charsets.UTF_8))
            output.write("event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n".toByteArray(Charsets.UTF_8))
            output.flush()

            val result = router.routeChat(req) { cDelta, _ ->
                if (cDelta.isNotEmpty()) {
                    val deltaEvt = JSONObject().apply {
                        put("type", "content_block_delta")
                        put("index", 0)
                        put("delta", JSONObject().put("type", "text_delta").put("text", cDelta))
                    }
                    output.write("event: content_block_delta\ndata: $deltaEvt\n\n".toByteArray(Charsets.UTF_8))
                    output.flush()
                }
            }

            output.write("event: content_block_stop\ndata: {\"type\":\"content_block_stop\",\"index\":0}\n\n".toByteArray(Charsets.UTF_8))
            val stopEvt = JSONObject().apply {
                put("type", "message_delta")
                put("delta", JSONObject().put("stop_reason", "end_turn"))
                put("usage", JSONObject().put("output_tokens", result.completionTokens))
            }
            output.write("event: message_delta\ndata: $stopEvt\n\n".toByteArray(Charsets.UTF_8))
            output.write("event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n".toByteArray(Charsets.UTF_8))
            output.flush()
            recordServed(result.routedVia)
        } else {
            val result = router.routeChat(req)
            val resp = JSONObject().apply {
                put("id", msgId)
                put("type", "message")
                put("role", "assistant")
                put("model", result.routedModelId)
                put("content", JSONArray().put(JSONObject().put("type", "text").put("text", result.content)))
                put("stop_reason", "end_turn")
                put("usage", JSONObject().apply {
                    put("input_tokens", result.promptTokens)
                    put("output_tokens", result.completionTokens)
                })
            }
            recordServed(result.routedVia)
            writeResponse(
                output = output,
                status = 200,
                reason = "OK",
                contentType = "application/json",
                body = resp.toString(),
                extraHeaders = mapOf("X-Routed-Via" to result.routedVia)
            )
        }
    }

    private fun parseOpenAiMessages(arr: JSONArray): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val role = m.optString("role", "user")
            val contentAny = m.opt("content")
            val attachments = mutableListOf<ChatAttachment>()
            val text = when (contentAny) {
                is String -> contentAny
                is JSONArray -> buildString {
                    for (j in 0 until contentAny.length()) {
                        val part = contentAny.opt(j)
                        if (part is String) {
                            append(part)
                        } else if (part is JSONObject) {
                            val type = part.optString("type")
                            if (type == "text" || part.has("text")) {
                                append(part.optString("text", ""))
                            } else if (type == "image_url") {
                                val url = part.optJSONObject("image_url")?.optString("url", "").orEmpty()
                                if (url.startsWith("data:")) {
                                    val mime = url.substringAfter("data:").substringBefore(";base64,")
                                    val b64 = url.substringAfter(";base64,")
                                    attachments += ChatAttachment("image", mime, true, b64)
                                }
                            }
                        }
                    }
                }
                else -> ""
            }
            list += ChatMessage(
                id = "gw-$i-${UUID.randomUUID().toString().take(6)}",
                role = role,
                content = text,
                attachments = attachments
            )
        }
        return list
    }

    private fun recordServed(routedVia: String) {
        val count = requestCounter.incrementAndGet()
        _state.value = _state.value.copy(requestsServed = count, lastRoutedVia = routedVia, lastError = null)
    }

    private fun writeResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Authorization, Content-Type, X-API-Key, anthropic-version\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            extraHeaders.forEach { (k, v) -> append("$k: $v\r\n") }
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        if (bodyBytes.isNotEmpty()) output.write(bodyBytes)
        output.flush()
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            b = input.read()
        }
        return sb.toString()
    }

    private fun readExactBytes(input: BufferedInputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(buf, read, len - read)
            if (n <= 0) break
            read += n
        }
        return buf
    }
}
