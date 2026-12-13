package com.asd.coworker.ai

import com.asd.coworker.settings.ApiStyle
import com.asd.coworker.settings.ProviderSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.UUID

object Providers {
    fun create(settings: ProviderSettings): LlmProvider = when (settings.kind.style) {
        ApiStyle.ANTHROPIC -> AnthropicProvider(settings)
        ApiStyle.OPENAI -> OpenAiCompatProvider(settings)
        ApiStyle.ON_DEVICE -> NanoProvider()
        ApiStyle.LITERT -> GemmaProvider()
    }
}

internal fun parseArgs(json: String): JsonObject =
    runCatching { Http.json.parseToJsonElement(json).jsonObject }.getOrElse { JsonObject(emptyMap()) }

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

/** Anthropic Messages API with tool use. */
class AnthropicProvider(private val settings: ProviderSettings) : LlmProvider {

    private fun headers() = mapOf(
        "x-api-key" to settings.apiKey,
        "anthropic-version" to "2023-06-01",
    )

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val body = buildJsonObject {
            put("model", request.model)
            put("max_tokens", request.maxTokens)
            if (request.system.isNotBlank()) put("system", request.system)
            put("messages", toMessages(request.messages))
            if (request.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    request.tools.forEach { tool ->
                        addJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("input_schema", tool.schema)
                        }
                    }
                }
            }
        }
        val res = Http.postJson("${settings.baseUrl}/v1/messages", headers(), body)
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        (res["content"] as? JsonArray)?.forEach { element ->
            val block = element.jsonObject
            when (block.str("type")) {
                "text" -> text.append(block.str("text").orEmpty())
                "tool_use" -> calls += ToolCall(
                    id = block.str("id") ?: UUID.randomUUID().toString(),
                    name = block.str("name").orEmpty(),
                    argumentsJson = (block["input"] ?: JsonObject(emptyMap())).toString(),
                )
            }
        }
        val usage = res["usage"] as? JsonObject
        return LlmResponse(text.toString(), calls, usage?.int("input_tokens") ?: 0, usage?.int("output_tokens") ?: 0)
    }

    private fun toMessages(messages: List<ChatMsg>): JsonArray {
        val out = mutableListOf<JsonObject>()
        val pendingResults = mutableListOf<JsonObject>()
        fun flushResults() {
            if (pendingResults.isEmpty()) return
            out += buildJsonObject {
                put("role", "user")
                put("content", JsonArray(pendingResults.toList()))
            }
            pendingResults.clear()
        }
        for (m in messages) {
            when (m.role) {
                Role.TOOL -> pendingResults += buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", m.toolCallId.orEmpty())
                    put("content", m.text.ifEmpty { "(empty)" })
                }
                Role.USER -> {
                    flushResults()
                    out += buildJsonObject {
                        put("role", "user")
                        if (m.images.isEmpty()) put("content", m.text.ifBlank { "(no text)" })
                        else putJsonArray("content") {
                            m.images.forEach { img ->
                                addJsonObject {
                                    put("type", "image")
                                    putJsonObject("source") {
                                        put("type", "base64")
                                        put("media_type", img.mediaType)
                                        put("data", img.base64)
                                    }
                                }
                            }
                            addJsonObject {
                                put("type", "text")
                                put("text", m.text.ifBlank { "(see attached)" })
                            }
                        }
                    }
                }
                Role.ASSISTANT -> {
                    flushResults()
                    val blocks = buildJsonArray {
                        if (m.text.isNotBlank()) addJsonObject {
                            put("type", "text")
                            put("text", m.text)
                        }
                        m.toolCalls.forEach { call ->
                            addJsonObject {
                                put("type", "tool_use")
                                put("id", call.id)
                                put("name", call.name)
                                put("input", parseArgs(call.argumentsJson))
                            }
                        }
                    }
                    if (blocks.isNotEmpty()) out += buildJsonObject {
                        put("role", "assistant")
                        put("content", blocks)
                    }
                }
            }
        }
        flushResults()
        return JsonArray(out)
    }

    override suspend fun listModels(): List<String> {
        val res = Http.getJson("${settings.baseUrl}/v1/models?limit=100", headers())
        return (res["data"] as? JsonArray)?.mapNotNull { it.jsonObject.str("id") } ?: emptyList()
    }
}

/** OpenAI Chat Completions format: OpenAI, Gemini (OpenAI endpoint), OpenRouter, Ollama, LM Studio… */
class OpenAiCompatProvider(private val settings: ProviderSettings) : LlmProvider {
    private val isGemini get() = settings.baseUrl.contains("generativelanguage.googleapis.com")


    private fun headers(): Map<String, String> =
        if (settings.apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${settings.apiKey}")

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val body = buildJsonObject {
            put("model", request.model)
            putJsonArray("messages") {
                if (request.system.isNotBlank()) addJsonObject {
                    put("role", "system")
                    put("content", request.system)
                }
                request.messages.forEach { m ->
                    addJsonObject {
                        when (m.role) {
                            Role.USER -> {
                                put("role", "user")
                                if (m.images.isEmpty()) put("content", m.text)
                                else putJsonArray("content") {
                                    addJsonObject {
                                        put("type", "text")
                                        put("text", m.text.ifBlank { "(see attached)" })
                                    }
                                    m.images.forEach { img ->
                                        addJsonObject {
                                            put("type", "image_url")
                                            putJsonObject("image_url") { put("url", "data:${img.mediaType};base64,${img.base64}") }
                                        }
                                    }
                                }
                            }
                            Role.ASSISTANT -> {
                                put("role", "assistant")
                                if (m.text.isNotEmpty() || m.toolCalls.isEmpty()) put("content", m.text)
                                else put("content", JsonNull)
                                if (m.toolCalls.isNotEmpty()) putJsonArray("tool_calls") {
                                    val signed = m.toolCalls.any { it.extra != null }
                                    m.toolCalls.forEachIndexed { index, call ->
                                        addJsonObject {
                                            put("id", call.id)
                                            put("type", "function")
                                            putJsonObject("function") {
                                                put("name", call.name)
                                                put("arguments", call.argumentsJson)
                                            }
                                            // Gemini 3 rejects a turn's first tool call without the thought signature it was given
                                            // (parallel calls after the first carry none). A turn it didn't make (another
                                            // model's, or from before this fix) gets Google's documented placeholder.
                                            val extra = call.extra?.let { runCatching { Http.json.parseToJsonElement(it) as JsonObject }.getOrNull() }
                                            if (extra != null) put("extra_content", extra)
                                            else if (isGemini && !signed && index == 0) putJsonObject("extra_content") {
                                                putJsonObject("google") { put("thought_signature", "skip_thought_signature_validator") }
                                            }
                                        }
                                    }
                                }
                            }
                            Role.TOOL -> {
                                put("role", "tool")
                                put("tool_call_id", m.toolCallId.orEmpty())
                                put("content", m.text.ifEmpty { "(empty)" })
                            }
                        }
                    }
                }
            }
            if (request.tools.isNotEmpty()) putJsonArray("tools") {
                request.tools.forEach { tool ->
                    addJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", tool.schema)
                        }
                    }
                }
            }
        }
        val res = Http.postJson("${settings.baseUrl}/chat/completions", headers(), body)
        val message = ((res["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
            ?: throw IOException("No reply in response: ${res.toString().take(300)}")
        val text = message.str("content").orEmpty()
        val calls = (message["tool_calls"] as? JsonArray)?.mapIndexed { i, element ->
            val call = element.jsonObject
            val fn = call["function"]?.jsonObject ?: JsonObject(emptyMap())
            val args = fn["arguments"]?.let { if (it is JsonPrimitive) it.content else it.toString() } ?: "{}"
            ToolCall(
                id = call.str("id")?.takeIf { it.isNotBlank() } ?: "call_${i}_${UUID.randomUUID().toString().take(8)}",
                name = fn.str("name").orEmpty(),
                argumentsJson = args,
                extra = (call["extra_content"] as? JsonObject)?.toString(),
            )
        } ?: emptyList()
        val usage = res["usage"] as? JsonObject
        return LlmResponse(text, calls, usage?.int("prompt_tokens") ?: 0, usage?.int("completion_tokens") ?: 0)
    }

    override suspend fun listModels(): List<String> {
        val res = Http.getJson("${settings.baseUrl}/models", headers())
        return (res["data"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.str("id") }
            ?.sorted()
            ?: emptyList()
    }
}
