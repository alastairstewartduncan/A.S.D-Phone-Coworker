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
        if (choice.provider.style == ApiStyle.ON_DEVICE) return@withContext OnDeviceTranscriber.transcribe(file)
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

/** Offline transcription on the phone with ML Kit's GenAI Speech Recognition (basic mode works on most phones). */
object OnDeviceTranscriber {
    suspend fun transcribe(file: java.io.File, onProgress: (String) -> Unit = {}): String {
        val options = com.google.mlkit.genai.speechrecognition.speechRecognizerOptions {
            locale = java.util.Locale.UK
            preferredMode = com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode.MODE_ADVANCED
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
