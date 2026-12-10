package com.asd.coworker.ai

import com.asd.coworker.data.McpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

data class McpToolDef(val name: String, val description: String, val inputSchema: JsonObject)

/** Minimal MCP client over Streamable HTTP: initialize, tools/list and tools/call. */
class McpClient(private val server: McpServer) {
    private var sessionId: String? = null
    private var protocol: String? = null
    private var nextId = 1
    private val jsonType = "application/json".toMediaType()

    private fun authHeader(): Pair<String, String>? {
        val auth = server.auth.trim()
        if (auth.isEmpty()) return null
        val colon = auth.indexOf(':')
        return if (colon > 0 && !auth.substring(0, colon).contains(' ')) {
            auth.substring(0, colon).trim() to auth.substring(colon + 1).trim()
        } else {
            "Authorization" to if (auth.startsWith("Bearer ", true) || auth.startsWith("Basic ", true)) auth else "Bearer $auth"
        }
    }

    private suspend fun rpc(method: String, params: JsonObject?, notification: Boolean = false): JsonObject? =
        withContext(Dispatchers.IO) {
            val id = if (notification) null else nextId++
            val body = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                if (params != null) put("params", params)
                if (id != null) put("id", id)
            }
            val request = Request.Builder()
                .url(server.url)
                .post(body.toString().toRequestBody(jsonType))
                .header("Accept", "application/json, text/event-stream")
                .apply {
                    sessionId?.let { header("Mcp-Session-Id", it) }
                    protocol?.let { header("MCP-Protocol-Version", it) }
                    authHeader()?.let { (k, v) -> header(k, v) }
                }
                .build()
            Http.client.newCall(request).execute().use { response ->
                response.header("Mcp-Session-Id")?.let { sessionId = it }
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IOException("${server.name}: HTTP ${response.code} ${text.take(300)}")
                if (notification || text.isBlank()) return@use null
                val message: JsonObject = if (response.header("Content-Type").orEmpty().contains("event-stream")) {
                    text.lineSequence()
                        .filter { it.startsWith("data:") }
                        .mapNotNull { runCatching { Http.json.parseToJsonElement(it.removePrefix("data:").trim()).jsonObject }.getOrNull() }
                        .lastOrNull { it["id"] != null }
                        ?: throw IOException("${server.name}: no reply in event stream")
                } else {
                    Http.json.parseToJsonElement(text).jsonObject
                }
                (message["error"] as? JsonObject)?.let { err ->
                    throw IOException("${server.name}: ${(err["message"] as? JsonPrimitive)?.contentOrNull ?: err}")
                }
                message["result"] as? JsonObject
            }
        }

    suspend fun connect() {
        val result = rpc("initialize", buildJsonObject {
            put("protocolVersion", "2025-06-18")
            putJsonObject("capabilities") { }
            putJsonObject("clientInfo") {
                put("name", "ASD Coworker")
                put("version", "1.0")
            }
        })
        protocol = (result?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull ?: "2025-06-18"
        rpc("notifications/initialized", null, notification = true)
    }

    suspend fun listTools(): List<McpToolDef> {
        val tools = mutableListOf<McpToolDef>()
        var cursor: String? = null
        do {
            val result = rpc("tools/list", cursor?.let { c -> buildJsonObject { put("cursor", c) } })
            (result?.get("tools") as? JsonArray)?.forEach { el ->
                val o = el.jsonObject
                val name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                val schema = (o["inputSchema"] as? JsonObject) ?: buildJsonObject { put("type", "object") }
                tools += McpToolDef(name, (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(), schema)
            }
            cursor = (result?.get("nextCursor") as? JsonPrimitive)?.contentOrNull
        } while (cursor != null && tools.size < 300)
        return tools
    }

    suspend fun callTool(name: String, arguments: JsonObject): String {
        val result = rpc("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        }) ?: return "(no result)"
        val parts = (result["content"] as? JsonArray)?.map { el: JsonElement ->
            val o = el.jsonObject
            when ((o["type"] as? JsonPrimitive)?.contentOrNull) {
                "text" -> (o["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                "image" -> "[image]"
                "resource" -> o["resource"].toString()
                else -> o.toString()
            }
        }.orEmpty()
        val text = parts.joinToString("\n").ifBlank { (result["structuredContent"] ?: result).toString() }
        val isError = (result["isError"] as? JsonPrimitive)?.contentOrNull == "true"
        return if (isError) "Error: $text" else text
    }
}
