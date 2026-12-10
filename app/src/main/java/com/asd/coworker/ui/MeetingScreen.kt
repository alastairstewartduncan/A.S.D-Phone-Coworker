@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.asd.coworker.ai.Transcriber
import com.asd.coworker.app
import com.asd.coworker.work.RecordingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What to make from a transcript. Each becomes an instruction for the project's agent. */
private val meetingOutputs = listOf(
    "Minutes" to "write clear meeting minutes: purpose, attendees if known, discussion by topic, decisions, and actions with owners and dates",
    "Actions & owners" to "list every action item as a table with owner, due date if mentioned, and context",
    "Decisions & risks" to "list the decisions made, open questions, and risks or issues raised",
    "Follow-up email" to "draft a concise follow-up email summarising outcomes and actions (don't send it)",
    "Fit/gap (BC)" to "produce a Business Central fit/gap table: functional area, requirement, as-is, to-be, fit or gap, proposed solution, effort (S/M/L)",
)

@Composable
fun MeetingScreen(projectId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val rec by RecordingService.state.collectAsState()
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var file by remember { mutableStateOf<String?>(null) }
    val chosen = remember { mutableStateOf(setOf("Minutes", "Actions & owners")) }
    var working by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(rec.recording) {
        while (rec.recording) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    LaunchedEffect(rec.recording, rec.path) {
        if (!rec.recording && rec.path != null) file = rec.path
        rec.error?.let { error = it }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) error = "Microphone permission is needed to record."
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            file = withContext(Dispatchers.IO) {
                val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: "recording.m4a"
                val target = app.files.resolve(projectId, "meetings/${name.replace('/', '_')}")
                target.parentFile?.mkdirs()
                context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
                target.path
            }
        }
    }

    fun startRecording() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.UK).format(Date())
        val target = app.files.resolve(projectId, "meetings/meeting_$stamp.m4a")
        target.parentFile?.mkdirs()
        file = null
        error = null
        RecordingService.send(context, RecordingService.ACTION_START, target.path)
    }

    fun process() {
        val audio = File(file ?: return)
        scope.launch {
            error = null
            try {
                working = "Transcribing… (about a minute per 10 minutes of audio)"
                val transcript = Transcriber.transcribe(app, audio)
                val base = audio.nameWithoutExtension
                val transcriptPath = "meetings/${base}_transcript.md"
                withContext(Dispatchers.IO) { app.files.write(projectId, transcriptPath, "# Transcript: $base\n\n$transcript\n") }
                val wanted = meetingOutputs.filter { it.first in chosen.value }
                if (wanted.isNotEmpty()) {
                    app.pendingPrompts[projectId] = buildString {
                        append("I recorded a meeting. The transcript is saved at $transcriptPath. Read it with read_file, then:\n")
                        wanted.forEach { (label, how) -> append("- $label: $how\n") }
                        append("Save the results to meetings/${base}_notes.md and give me a short summary here.")
                    }
                }
                RecordingService.reset()
                onBack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message
            } finally {
                working = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Meeting recorder") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val secs = rec.elapsed(now) / 1000
            Text(
                "%02d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60),
                style = MaterialTheme.typography.displayMedium,
            )
            Text(
                when {
                    rec.recording && rec.paused -> "Paused"
                    rec.recording -> "Recording — keeps going with the screen off"
                    file != null -> "Ready: ${File(file!!).name}"
                    else -> "Record a meeting, or import an audio file"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!rec.recording) {
                    FilledIconButton(onClick = { startRecording() }, modifier = Modifier.size(72.dp)) {
                        Icon(Icons.Filled.FiberManualRecord, "Record", Modifier.size(36.dp))
                    }
                } else {
                    FilledIconButton(
                        onClick = {
                            RecordingService.send(context, if (rec.paused) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE)
                        },
                        modifier = Modifier.size(64.dp),
                    ) { Icon(if (rec.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (rec.paused) "Resume" else "Pause") }
                    FilledIconButton(onClick = { RecordingService.send(context, RecordingService.ACTION_STOP) }, modifier = Modifier.size(72.dp)) {
                        Icon(Icons.Filled.Stop, "Stop", Modifier.size(36.dp))
                    }
                }
            }
            if (!rec.recording) {
                OutlinedButton(onClick = { importer.launch(arrayOf("audio/*")) }) {
                    Icon(Icons.Outlined.UploadFile, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import recording")
                }
            }

            Text("After transcribing, make:", style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                meetingOutputs.forEach { (label, _) ->
                    FilterChip(
                        selected = label in chosen.value,
                        onClick = { chosen.value = if (label in chosen.value) chosen.value - label else chosen.value + label },
                        label = { Text(label) },
                    )
                }
            }
            Text(
                "The transcript is saved in the project's meetings folder. The chat's agent then writes the notes, " +
                    "using its skills if it has them. Transcription uses the provider in Settings → Meeting transcription.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (working != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(working!!)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Button(
                onClick = { process() },
                enabled = file != null && !rec.recording && working == null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (chosen.value.isEmpty()) "Transcribe" else "Transcribe & summarise") }
        }
    }
}
