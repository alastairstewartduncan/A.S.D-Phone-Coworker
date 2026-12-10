package com.asd.coworker.ai

import com.asd.coworker.CoworkerApp
import com.asd.coworker.settings.ApiStyle
import com.asd.coworker.settings.JobModel
import com.asd.coworker.settings.ProviderKind
import okhttp3.RequestBody.Companion.toRequestBody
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

    /**
     * Tries the provider chosen in Settings first, then any other that can do audio:
     * Gemini (your key), OpenAI (your key), then the phone itself. Only fails if none work.
     */
    suspend fun transcribe(app: CoworkerApp, file: File): String = withContext(Dispatchers.IO) {
        val chosen = app.settings.transcription()
        val keys = app.settings.allProviders()
        val tries = buildList {
            add(chosen)
            if (keys[ProviderKind.GEMINI]?.apiKey?.isNotBlank() == true) add(JobModel(ProviderKind.GEMINI, "gemini-3.6-flash"))
            if (keys[ProviderKind.OPENAI]?.apiKey?.isNotBlank() == true) add(JobModel(ProviderKind.OPENAI, "whisper-1"))
            add(JobModel(ProviderKind.GEMINI_NANO, "on-device"))
        }.distinctBy { it.provider }
        val errors = mutableListOf<String>()
        for (choice in tries) {
            try {
                val text = when (choice.provider) {
                    ProviderKind.GEMINI -> gemini(app, choice, file)
                    ProviderKind.OPENROUTER -> throw IOException("OpenRouter can't transcribe audio")
                    else -> one(app, choice, file)
                }
                return@withContext text
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += "${choice.provider.label}: ${e.message?.take(120)}"
            }
        }
        throw IOException("Couldn't transcribe. " + errors.joinToString("; ") + ". Add a Gemini or OpenAI key in Settings, or pick a transcription provider.")
    }

    /** Gemini's own API takes audio directly (its OpenAI-style endpoint has no transcription). */
    private fun gemini(app: CoworkerApp, choice: JobModel, file: File): String {
        val key = kotlinx.coroutines.runBlocking { app.settings.provider(ProviderKind.GEMINI) }.apiKey
        if (key.isBlank()) throw IOException("No Gemini key")
        if (file.length() > 18L * 1024 * 1024) throw IOException("Recording too large for one Gemini request")
        val model = choice.model.takeIf { it.startsWith("gemini") } ?: "gemini-3.6-flash"
        val mime = when (file.extension.lowercase()) { "mp3" -> "audio/mp3"; "wav" -> "audio/wav"; "ogg", "oga" -> "audio/ogg"; "webm" -> "audio/webm"; else -> "audio/mp4" }
        val audio = android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP)
        val json = """{"contents":[{"parts":[{"text":"Transcribe this audio word for word in British English. Output only the transcript text, no commentary. If nobody speaks, output nothing."},{"inline_data":{"mime_type":"$mime","data":"$audio"}}]}]}"""
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(json.toRequestBody("application/json".toMediaType()))
            .build()
        Http.client.newCall(request).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} ${body.take(160)}")
            val root = Http.json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject
            return (root["candidates"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()
                ?.let { it as? kotlinx.serialization.json.JsonObject }?.get("content")
                ?.let { it as? kotlinx.serialization.json.JsonObject }?.get("parts")
                ?.let { it as? kotlinx.serialization.json.JsonArray }
                ?.joinToString(" ") { ((it as? kotlinx.serialization.json.JsonObject)?.get("text") as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() }
                ?.trim().orEmpty()
        }
    }

    private suspend fun one(app: CoworkerApp, choice: JobModel, file: File): String {
        if (choice.provider.style == ApiStyle.ON_DEVICE) return OnDeviceTranscriber.transcribe(file)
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
        return Http.client.newCall(request).execute().use { response ->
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

/** Offline transcription on the phone with ML Kit's GenAI Speech Recognition (basic mode works on most phones). */
object OnDeviceTranscriber {
    suspend fun transcribe(file: java.io.File, onProgress: (String) -> Unit = {}): String {
        var last: Exception? = null
        for (mode in listOf(
            com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode.MODE_BASIC,
            com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode.MODE_ADVANCED,
        )) {
            try { return transcribeWith(file, mode, onProgress) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { last = e }
        }
        throw last ?: IOException("On-device transcription failed")
    }

    private suspend fun transcribeWith(
        file: java.io.File,
        mode: com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode,
        onProgress: (String) -> Unit,
    ): String {
        val options = com.google.mlkit.genai.speechrecognition.speechRecognizerOptions {
            locale = java.util.Locale.UK
            preferredMode = mode
        }
        val recognizer = com.google.mlkit.genai.speechrecognition.SpeechRecognition.getClient(options)
        try {
            val status = recognizer.checkStatus()
            if (status == com.google.mlkit.genai.common.FeatureStatus.DOWNLOADABLE) {
                onProgress("Downloading the on-device speech model…")
                recognizer.download().collect { }
            } else if (status == com.google.mlkit.genai.common.FeatureStatus.UNAVAILABLE) {
                throw IOException("On-device transcription isn't available on this phone. Update Android and the AICore app, or choose a cloud provider.")
            }
            onProgress("Transcribing on the phone…")
            val source = com.google.mlkit.genai.common.audio.AudioSource.fromFile(file)
            val parts = mutableListOf<String>()
            try {
                val request = com.google.mlkit.genai.speechrecognition.speechRecognizerRequest { audioSource = source }
                recognizer.startRecognition(request).collect { response: com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse ->
                    when (response) {
                        is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.FinalTextResponse -> {
                            parts += response.text
                            onProgress("Transcribing on the phone… ${parts.joinToString(" ").length} characters so far")
                        }
                        is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.ErrorResponse ->
                            throw IOException("On-device transcription failed: ${response.e.message}")
                        else -> {}
                    }
                }
            } finally {
                runCatching { source.close() }
            }
            return parts.joinToString(" ").trim().ifEmpty { throw IOException("No speech was recognised in the recording.") }
        } finally {
            runCatching { recognizer.close() }
        }
    }
}
