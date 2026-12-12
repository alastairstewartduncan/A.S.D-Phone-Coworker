package com.asd.coworker.ai

import kotlinx.coroutines.sync.withLock
import com.google.mlkit.genai.common.FeatureStatus
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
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
/** AICore runs one Gemini Nano request at a time: queue them instead of overlapping. */
val onDeviceGate = kotlinx.coroutines.sync.Mutex()

class NanoProvider(
    /** When another model can take over, a cut-off tool call is an error rather than a message. */
    private val strict: Boolean = false,
) : LlmProvider {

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

    override suspend fun complete(request: LlmRequest): LlmResponse = onDeviceGate.withLock { completeNow(request) }

    private suspend fun completeNow(request: LlmRequest): LlmResponse {
        if (model.checkStatus() != FeatureStatus.AVAILABLE) {
            throw IOException("Gemini Nano isn't ready. Open Settings → On-device (Gemini Nano) and tap Check / download.")
        }
        // The first photo from the latest message that has any (this API version takes one image per request).
        val images = request.messages.lastOrNull { it.images.isNotEmpty() }?.images.orEmpty().take(1).mapNotNull { toBitmap(it) }
        val response = try {
            if (images.isNotEmpty()) {
                try {
                    model.generateContent(
                        generateContentRequest(ImagePart(images.first()), TextPart(buildPrompt(request, imagesSent = true))) { }
                    )
                } catch (e: Exception) {
                    // This phone's Nano may not take images: answer from the text instead.
                    model.generateContent(buildPrompt(request, imagesSent = false))
                }
            } else {
                model.generateContent(buildPrompt(request, imagesSent = false))
            }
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
        // Nano doesn't report usage, so estimate (~4 characters per token, ~260 per image).
        val estIn = buildPrompt(request, imagesSent = images.isNotEmpty()).length / 4 + images.size * 260
        val estOut = text.length / 4
        return parseToolCall(text).copy(inputTokens = estIn, outputTokens = estOut)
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
        if (obj == null || name.isNullOrBlank()) {
            // A tool line that was cut off or garbled: don't show raw JSON to the user.
            val before = text.substring(0, marker.range.first).trim()
            if (strict) throw IOException("Gemini Nano's reply was cut off")
            return LlmResponse(
                before.ifBlank { "I tried to use a tool but my reply was cut off. Try asking again more simply, or switch this chat to a cloud model for bigger tasks." },
                emptyList(), 0, 0,
            )
        }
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
            appendLine("- ${t.name}(${props.joinToString(", ")}): ${t.description.substringBefore(". ").trimEnd('.').take(90)}")
        }
    }

    /**
     * Nano's window is about 4K tokens, too small for every tool. Send only the tools that match what the
     * user is asking about now, plus any already used in this conversation.
     */
    private fun pickTools(request: LlmRequest): List<ToolSpec> {
        if (request.tools.size <= MAX_TOOLS) return request.tools
        fun words(t: String) = t.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 && it !in STOP }.map { it.take(5) }.toSet()
        val latest = request.messages.lastOrNull { it.role == Role.USER }?.text.orEmpty()
        val asked = words(latest)
        val used = request.messages.flatMap { m -> m.toolCalls.map { it.name } + listOfNotNull(m.toolName) }.toSet()
        val scored = request.tools.map { t ->
            val w = words(t.name.replace('_', ' ') + " " + t.description)
            t to (asked.count { it in w } + if (t.name in used) 5 else 0)
        }
        return scored.filter { it.second > 0 }.sortedByDescending { it.second }.take(MAX_TOOLS).map { it.first }
    }

    /** Flattens the conversation into one prompt that fits Nano's small window (newest turns kept). */
    private fun toBitmap(image: ImageData): Bitmap? = runCatching {
        val bytes = Base64.decode(image.base64, Base64.NO_WRAP)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= 768) bitmap
        else Bitmap.createScaledBitmap(bitmap, bitmap.width * 768 / longest, bitmap.height * 768 / longest, true)
    }.getOrNull()

    private fun buildPrompt(request: LlmRequest, imagesSent: Boolean): String {
        val turns = request.messages.mapNotNull { m ->
            when (m.role) {
                Role.USER -> {
                    val note = when {
                        m.attachments.isEmpty() -> ""
                        imagesSent && m.images.isNotEmpty() -> " [photo(s) attached above: ${m.attachments.joinToString()}]"
                        else -> " [attached ${m.attachments.joinToString()}; you can't see it this time, so say so briefly]"
                    }
                    (m.text.trim() + note).takeIf { it.isNotBlank() }?.let { "User: $it" }
                }
                Role.ASSISTANT -> {
                    val calls = m.toolCalls.joinToString("\n") { "TOOL {\"name\": \"${it.name}\", \"args\": ${it.argumentsJson}}" }
                    listOf(m.text.trim(), calls).filter { it.isNotBlank() }.joinToString("\n")
                        .takeIf { it.isNotBlank() }?.let { "Assistant: $it" }
                }
                Role.TOOL -> "Tool result (${m.toolName}): ${m.text.take(800)}"
            }
        }
        val tools = pickTools(request)
        val budget = if (tools.isEmpty()) 6_000 else 3_000
        val kept = ArrayDeque<String>()
        var used = 0
        for (turn in turns.asReversed()) {
            if (used + turn.length > budget && kept.isNotEmpty()) break
            kept.addFirst(turn.takeLast(budget))
            used += turn.length
        }
        val system = request.system.take(if (tools.isEmpty()) 1_800 else 1_200)
        return buildString {
            appendLine(system)
            appendLine("You are running on the phone itself (Gemini Nano).")
            if (tools.isNotEmpty()) append(toolGuide(tools))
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
        private const val MAX_TOOLS = 6
        private val STOP = setOf("the", "and", "can", "you", "tell", "please", "for", "with", "this", "that", "what", "how", "from", "into", "want", "need", "help", "make", "use", "get", "about", "the", "my", "and", "are", "will", "would")
    }
}
