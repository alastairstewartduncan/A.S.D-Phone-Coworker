package com.asd.coworker.ai

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Continuous live speech-to-text from the microphone. Tries, in order:
 *  1. Android's on-device recogniser (the Pixel's own, as used by Recorder and Live Caption) – works offline;
 *  2. Android's standard recogniser (Google app; may use the network);
 *  3. ML Kit GenAI speech (basic, then advanced mode) where the phone supports it.
 * Stops trying an engine as soon as it reports it can't work, and moves to the next.
 */
class LiveSpeech(
    private val context: Context,
    private val locale: Locale,
    private val onPartial: (String) -> Unit,
    private val onFinal: suspend (String) -> Unit,
    private val onStatus: (String?) -> Unit,
) {
    /** Name of the engine in use, for the status line. */
    var engine: String = ""
        private set

    private enum class Outcome { OK, RETRY, BROKEN }

    /** Runs until [keepGoing] returns false. Returns false if no engine could work at all. */
    suspend fun run(keepGoing: () -> Boolean, paused: () -> Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            engine = "on this phone"
            if (platform(onDevice = true, keepGoing, paused)) return true
        }
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            engine = "Google speech"
            if (platform(onDevice = false, keepGoing, paused)) return true
        }
        for (mode in listOf(
            com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode.MODE_BASIC,
            com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode.MODE_ADVANCED,
        )) {
            engine = "ML Kit"
            if (mlkit(mode, keepGoing, paused)) return true
        }
        return false
    }

    // ---------- Android SpeechRecognizer, restarted after each sentence ----------

    private suspend fun platform(onDevice: Boolean, keepGoing: () -> Boolean, paused: () -> Boolean): Boolean {
        val recognizer = withContext(Dispatchers.Main) {
            runCatching {
                if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else SpeechRecognizer.createSpeechRecognizer(context)
            }.getOrNull()
        } ?: return false
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
        var heardAnything = false
        var retries = 0
        try {
            while (keepGoing()) {
                if (paused()) { delay(300); continue }
                when (listenOnce(recognizer, intent) { heardAnything = true }) {
                    Outcome.OK -> retries = 0
                    Outcome.RETRY -> { retries++; delay(if (retries > 3) 1_000 else 250) }
                    Outcome.BROKEN -> if (!heardAnything) return false else delay(1_000)
                }
                if (retries > 8 && !heardAnything) return false
            }
            return true
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { runCatching { recognizer.cancel() }; runCatching { recognizer.destroy() } }
        }
    }

    private suspend fun listenOnce(recognizer: SpeechRecognizer, intent: Intent, heard: () -> Unit): Outcome {
        var finalText: String? = null
        val outcome = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { onStatus(null) }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                    override fun onPartialResults(partialResults: Bundle?) {
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                            ?.takeIf { it.isNotBlank() }?.let { heard(); onPartial(it) }
                    }
                    override fun onResults(results: Bundle?) {
                        finalText = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (cont.isActive) cont.resume(Outcome.OK)
                    }
                    override fun onError(error: Int) {
                        val o = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Outcome.OK
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { onStatus("Microphone permission is off"); Outcome.BROKEN }
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                            SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> Outcome.BROKEN
                            else -> Outcome.RETRY // busy, client, network, audio: try again
                        }
                        if (cont.isActive) cont.resume(o)
                    }
                })
                try {
                    recognizer.startListening(intent)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(Outcome.BROKEN)
                }
                cont.invokeOnCancellation { android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { recognizer.cancel() } } }
            }
        }
        finalText?.trim()?.takeIf { it.isNotEmpty() }?.let { heard(); onPartial(""); onFinal(it) }
        return outcome
    }

    // ---------- ML Kit GenAI speech ----------

    private suspend fun mlkit(
        mode: com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode,
        keepGoing: () -> Boolean, paused: () -> Boolean,
    ): Boolean {
        val options = com.google.mlkit.genai.speechrecognition.speechRecognizerOptions {
            this.locale = this@LiveSpeech.locale
            preferredMode = mode
        }
        val rec = runCatching { com.google.mlkit.genai.speechrecognition.SpeechRecognition.getClient(options) }.getOrNull() ?: return false
        try {
            when (runCatching { rec.checkStatus() }.getOrDefault(com.google.mlkit.genai.common.FeatureStatus.UNAVAILABLE)) {
                com.google.mlkit.genai.common.FeatureStatus.AVAILABLE -> {}
                com.google.mlkit.genai.common.FeatureStatus.DOWNLOADABLE, com.google.mlkit.genai.common.FeatureStatus.DOWNLOADING -> {
                    onStatus("Downloading the speech model (first time only)…")
                    runCatching { rec.download().collect { } }
                    if (rec.checkStatus() != com.google.mlkit.genai.common.FeatureStatus.AVAILABLE) return false
                }
                else -> return false
            }
            onStatus(null)
            var heardAnything = false
            var errors = 0
            while (keepGoing()) {
                if (paused()) { delay(300); continue }
                var broke = false
                try {
                    val request = com.google.mlkit.genai.speechrecognition.speechRecognizerRequest {
                        audioSource = com.google.mlkit.genai.common.audio.AudioSource.fromMic()
                    }
                    rec.startRecognition(request).collect { r: com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse ->
                        when (r) {
                            is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.PartialTextResponse -> {
                                heardAnything = true; onPartial(r.text)
                            }
                            is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.FinalTextResponse -> {
                                heardAnything = true; onPartial("")
                                if (r.text.isNotBlank()) onFinal(r.text.trim())
                            }
                            is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.ErrorResponse -> broke = true
                            else -> {}
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    broke = true
                }
                if (broke) {
                    errors++
                    // An engine that fails before hearing anything (e.g. ERROR_TYPE_SODA) isn't supported here.
                    if (!heardAnything || errors > 5) return heardAnything
                    delay(500)
                }
                delay(150)
            }
            return true
        } finally {
            runCatching { rec.stopRecognition() }
            runCatching { rec.close() }
        }
    }
}
