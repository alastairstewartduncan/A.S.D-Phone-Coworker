@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.asd.coworker.app
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

private data class Lang(val label: String, val locale: Locale, val code: String)

private val languages = listOf(
    Lang("English", Locale.UK, TranslateLanguage.ENGLISH),
    Lang("French", Locale.FRANCE, TranslateLanguage.FRENCH),
    Lang("Spanish", Locale("es", "ES"), TranslateLanguage.SPANISH),
    Lang("German", Locale.GERMANY, TranslateLanguage.GERMAN),
    Lang("Italian", Locale.ITALY, TranslateLanguage.ITALIAN),
    Lang("Polish", Locale("pl", "PL"), TranslateLanguage.POLISH),
    Lang("Portuguese", Locale("pt", "PT"), TranslateLanguage.PORTUGUESE),
    Lang("Dutch", Locale("nl", "NL"), TranslateLanguage.DUTCH),
)

private data class Caption(val text: String, val translated: String?)

/** Real-time captions from the microphone (on the phone), with optional on-device translation. */
@Composable
fun CaptionsScreen(projectId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var hear by remember { mutableStateOf(languages[0]) }
    var translateTo by remember { mutableStateOf<Lang?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var partial by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf<Caption>() }
    var status by remember { mutableStateOf<String?>(null) }
    var translator by remember { mutableStateOf<Translator?>(null) }
    val list = rememberLazyListState()
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    DisposableEffect(Unit) { onDispose { job?.cancel(); translator?.close() } }
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.size - 1) }

    suspend fun translate(text: String): String? {
        val t = translator ?: return null
        return suspendCancellableCoroutine { c -> t.translate(text).addOnSuccessListener { c.resume(it) }.addOnFailureListener { c.resume(null) } }
    }

    fun start() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mic.launch(Manifest.permission.RECORD_AUDIO); return
        }
        job = scope.launch {
            translator?.close(); translator = null
            translateTo?.takeIf { it.code != hear.code }?.let { target ->
                status = "Getting the ${target.label} translation model (first time only)…"
                val tr = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(hear.code).setTargetLanguage(target.code).build())
                val ok = suspendCancellableCoroutine { c -> tr.downloadModelIfNeeded().addOnSuccessListener { c.resume(true) }.addOnFailureListener { c.resume(false) } }
                if (ok) translator = tr else status = "Couldn't download the translation model (needs internet once)."
            }
            status = "Listening…"
            val options = com.google.mlkit.genai.speechrecognition.speechRecognizerOptions {
                locale = hear.locale
                preferredMode = com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions.Mode.MODE_ADVANCED
            }
            val recognizer = com.google.mlkit.genai.speechrecognition.SpeechRecognition.getClient(options)
            try {
                if (recognizer.checkStatus() == com.google.mlkit.genai.common.FeatureStatus.DOWNLOADABLE) {
                    status = "Downloading speech model…"; recognizer.download().collect { }
                }
                status = null
                val request = com.google.mlkit.genai.speechrecognition.speechRecognizerRequest {
                    audioSource = com.google.mlkit.genai.common.audio.AudioSource.fromMic()
                }
                recognizer.startRecognition(request).collect { r: com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse ->
                    when (r) {
                        is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.PartialTextResponse -> partial = r.text
                        is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.FinalTextResponse -> {
                            partial = ""
                            if (r.text.isNotBlank()) lines += Caption(r.text, translate(r.text))
                        }
                        is com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse.ErrorResponse -> status = "Speech error: ${r.e.message}"
                        else -> {}
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) status = "Stopped: ${e.message}"
            } finally {
                runCatching { recognizer.stopRecognition() }
                runCatching { recognizer.close() }
            }
        }
    }

    fun save(ask: Boolean) {
        job?.cancel(); job = null
        if (lines.isEmpty()) return
        scope.launch {
            val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.UK).format(Date())
            val path = "captions/captions_$stamp.md"
            val body = lines.joinToString("\n\n") { c -> c.text + (c.translated?.let { "\n> $it" } ?: "") }
            withContext(Dispatchers.IO) { app.files.write(projectId, path, "# Captions ${hear.label}${translateTo?.let { " → ${it.label}" } ?: ""}\n\n$body\n") }
            if (ask) app.pendingPrompts[projectId] = "I captured live captions saved at $path. Read them and give me a summary, key points and any actions."
            onBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Live captions") },
                navigationIcon = { IconButton(onClick = { job?.cancel(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (job?.isActive != true) {
                Text("I'll hear", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    languages.forEach { l -> FilterChip(selected = hear == l, onClick = { hear = l }, label = { Text(l.label) }) }
                }
                Text("Translate to", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = translateTo == null, onClick = { translateTo = null }, label = { Text("No translation") })
                    languages.filter { it != hear }.forEach { l -> FilterChip(selected = translateTo == l, onClick = { translateTo = l }, label = { Text(l.label) }) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().background(Brand.Navy, RoundedCornerShape(24.dp)).padding(16.dp)) {
                LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                    items(lines) { c ->
                        Column {
                            Text(c.text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                            c.translated?.let { Text(it, color = Brand.Mint, fontSize = 18.sp) }
                        }
                    }
                    if (partial.isNotBlank()) item { Text(partial, color = Color.White.copy(alpha = 0.6f), fontSize = 20.sp) }
                    if (lines.isEmpty() && partial.isBlank()) item {
                        Text(if (job?.isActive == true) "Listening…" else "Tap Start. Captions appear here as people speak.", color = Color.White.copy(alpha = 0.7f))
                    }
                }
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { if (job?.isActive == true) { job?.cancel(); job = null } else start() }) {
                    Icon(if (job?.isActive == true) Icons.Filled.Stop else Icons.Filled.Mic, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (job?.isActive == true) "Stop" else "Start")
                }
                OutlinedButton(onClick = { save(false) }, enabled = lines.isNotEmpty()) { Text("Save") }
                OutlinedButton(onClick = { save(true) }, enabled = lines.isNotEmpty()) { Text("Save & summarise") }
            }
        }
    }
}
