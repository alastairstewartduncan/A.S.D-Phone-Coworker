package com.asd.coworker.ai

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import java.io.IOException

/**
 * Gemini Nano running on the phone through ML Kit's Prompt API (AICore).
 * Works offline. Limits: roughly a 4K-token window, foreground use only, no tool calling here yet.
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
        return LlmResponse(text, emptyList(), 0, 0)
    }

    /** Flattens the conversation into one prompt that fits Nano's small window (newest turns kept). */
    private fun buildPrompt(request: LlmRequest): String {
        val turns = request.messages
            .filter { it.role != Role.TOOL && it.text.isNotBlank() }
            .map { (if (it.role == Role.USER) "User: " else "Assistant: ") + it.text.trim() }
        val budget = 7_000
        val kept = ArrayDeque<String>()
        var used = 0
        for (turn in turns.asReversed()) {
            if (used + turn.length > budget && kept.isNotEmpty()) break
            kept.addFirst(turn.takeLast(budget))
            used += turn.length
        }
        val system = request.system.take(1_200)
        return buildString {
            appendLine(system)
            appendLine("You are running offline on the phone and cannot use tools or files in this mode.")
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
