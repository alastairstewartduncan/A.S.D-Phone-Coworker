package com.asd.coworker.ai

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.util.UUID

/**
 * Gemini Nano running on the phone through ML Kit's Prompt API (AICore).
 * Works offline. Limits: roughly a 4K-token window and foreground use only. Tools use a text protocol.
 */
class NanoProvider : LlmProvider {

    private val model by lazy { Generation.getClient() }

    /** Human-readable model status; starts the download if the model can be downloaded. */
    suspend fun ensureReady(): String {
        val status = model.checkStatus()
        return when (status) {
            FeatureStatus.AVAILABLE -> "Ready: Gemini Nano is on this phone"
            FeatureStatus.DOWNLOADING -> "Downloading Gemini Nano… try again in a few minutes"
            FeatureStatus.DOWNLOADABLE -> {
                try {
                    model.download().collect { }
                } catch (e: Exception) {
                    throw IOException("Gemini Nano download failed: ${e.message}")
                }
                if (model.checkStatus() == FeatureStatus.AVAILABLE) "Ready: Gemini Nano downloaded"
                else "Downloading Gemini Nano… try again in a few minutes"
            }
            else -> throw IOException(
                "Gemini Nano isn't available on this phone yet. Make sure Android and the AICore app are up to date, then try again."
            )
        }
    }

    override suspend fun complete(request: LlmRequest): LlmResponse {
        if (model.checkStatus() != FeatureStatus.AVAILABLE) {
            throw IOException("Gemini Nano isn't ready. Open Settings → On-device (Gemini Nano) and tap Check / download.")
        }
        val response = try {
            model.generateContent(buildPrompt(request))
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            throw IOException(
                when {
                    msg.contains("BACKGROUND", ignoreCase = true) -> "Gemini Nano only runs while the app is open."
                    msg.contains("QUOTA", ignoreCase = true) -> "Gemini Nano's battery quota for this app is used up. Try again later or switch model."
                    else -> "Gemini Nano error: $msg"
                }
            )
        }
        val text = response.candidates.firstOrNull()?.text.orEmpty().trim()
        return parseToolCall(text)
    }

    /**
     * Nano has no native tool calling here, so tools use a text protocol: the model replies with one line
     * `TOOL {"name": "...", "args": {...}}`. Anything else is a normal answer.
     */
    private fun parseToolCall(text: String): LlmResponse {
        val marker = Regex("TOOL\\s*:?\\s*\\{").find(text) ?: return LlmResponse(text, emptyList(), 0, 0)
        val jsonStart = marker.range.last
        val jsonEnd = text.lastIndexOf('}')
        if (jsonEnd <= jsonStart) return LlmResponse(text, emptyList(), 0, 0)
        val obj = runCatching { Http.json.parseToJsonElement(text.substring(jsonStart, jsonEnd + 1)).jsonObject }.getOrNull()
        val name = (obj?.get("name") as? JsonPrimitive)?.contentOrNull
        if (obj == null || name.isNullOrBlank()) return LlmResponse(text, emptyList(), 0, 0)
        val args = obj["args"] as? JsonObject ?: obj["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val before = text.substring(0, marker.range.first).trim()
        return LlmResponse(before, listOf(ToolCall("nano_${UUID.randomUUID().toString().take(8)}", name, args.toString())), 0, 0)
    }

    private fun toolGuide(tools: List<ToolSpec>): String = buildString {
        appendLine("You can act on the phone with tools. To use one, reply with ONLY this line and nothing else:")
        appendLine("TOOL {\"name\": \"tool_name\", \"args\": {\"param\": \"value\"}}")
        appendLine("You will then get the result and can answer. Only use a tool when the user wants an action or phone data.")
        appendLine("Tools:")
        tools.forEach { t ->
            val props = (t.schema["properties"] as? JsonObject)?.keys.orEmpty()
            appendLine("- ${t.name}(${props.joinToString(", ")}): ${t.description.substringBefore(". ").trimEnd('.')}")
        }
    }

    /** Flattens the conversation into one prompt that fits Nano's small window (newest turns kept). */
    private fun buildPrompt(request: LlmRequest): String {
        val turns = request.messages.mapNotNull { m ->
            when (m.role) {
                Role.USER -> {
                    val note = if (m.images.isNotEmpty()) " [attached ${m.attachments.joinToString()}; the on-device model can't see images, so suggest switching Chat to a cloud model to look at them]" else ""
                    (m.text.trim() + note).takeIf { it.isNotBlank() }?.let { "User: $it" }
                }
                Role.ASSISTANT -> {
                    val calls = m.toolCalls.joinToString("\n") { "TOOL {\"name\": \"${it.name}\", \"args\": ${it.argumentsJson}}" }
                    listOf(m.text.trim(), calls).filter { it.isNotBlank() }.joinToString("\n")
                        .takeIf { it.isNotBlank() }?.let { "Assistant: $it" }
                }
                Role.TOOL -> "Tool result (${m.toolName}): ${m.text.take(1_200)}"
            }
        }
        val budget = if (request.tools.isEmpty()) 7_000 else 5_000
        val kept = ArrayDeque<String>()
        var used = 0
        for (turn in turns.asReversed()) {
            if (used + turn.length > budget && kept.isNotEmpty()) break
            kept.addFirst(turn.takeLast(budget))
            used += turn.length
        }
        val system = request.system.take(1_800)
        return buildString {
            appendLine(system)
            appendLine("You are running on the phone itself (Gemini Nano).")
            if (request.tools.isNotEmpty()) append(toolGuide(request.tools))
            appendLine()
            kept.forEach { appendLine(it) }
            append("Assistant:")
        }
    }

    override suspend fun listModels(): List<String> {
        ensureReady()
        return listOf(MODEL_ID)
    }

    companion object {
        const val MODEL_ID = "gemini-nano"
    }
}
