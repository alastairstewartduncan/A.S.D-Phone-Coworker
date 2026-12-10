package com.asd.coworker.ai

import com.asd.coworker.CoworkerApp
import com.asd.coworker.settings.ApiStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException

/** Speech to text through any OpenAI-compatible /audio/transcriptions endpoint (OpenAI, or Whisper on a home server). */
object Transcriber {
    private const val MAX_BYTES = 25L * 1024 * 1024

    suspend fun transcribe(app: CoworkerApp, file: File): String = withContext(Dispatchers.IO) {
        val choice = app.settings.transcription()
        val provider = app.settings.provider(choice.provider)
        if (choice.provider.style != ApiStyle.OPENAI) {
            throw IOException("Transcription needs an OpenAI-compatible provider. Choose one in Settings → Meeting transcription.")
        }
        if (choice.provider.keyRequired && provider.apiKey.isBlank()) {
            throw IOException("Add an API key for ${choice.provider.label} in Settings to transcribe.")
        }
        if (file.length() > MAX_BYTES) {
            throw IOException("Recording is ${file.length() / 1_048_576} MB; the limit is 25 MB (about 100 minutes at the app's quality).")
        }
        val type = when (file.extension.lowercase()) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg", "oga" -> "audio/ogg"
            "webm" -> "audio/webm"
            else -> "audio/mp4"
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", choice.model)
            .addFormDataPart("response_format", "text")
            .addFormDataPart("file", file.name, file.asRequestBody(type.toMediaType()))
            .build()
        val request = Request.Builder()
            .url("${provider.baseUrl}/audio/transcriptions")
            .post(body)
            .apply { if (provider.apiKey.isNotBlank()) header("Authorization", "Bearer ${provider.apiKey}") }
            .build()
        Http.client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Transcription failed (HTTP ${response.code}): ${text.take(300)}")
            // Some servers ignore response_format=text and return JSON.
            if (text.trimStart().startsWith("{")) {
                runCatching {
                    (Http.json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)["text"]
                        ?.let { (it as kotlinx.serialization.json.JsonPrimitive).content }
                }.getOrNull() ?: text
            } else text.trim()
        }
    }
}
