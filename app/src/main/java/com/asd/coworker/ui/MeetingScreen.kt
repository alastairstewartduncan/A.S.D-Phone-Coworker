@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.provider.OpenableColumns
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.asd.coworker.agent.MeetingAdvisor
import com.asd.coworker.agent.MeetingProcessor
import com.asd.coworker.agent.meetingOutputs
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

@Composable
fun MeetingScreen(projectId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val rec by RecordingService.state.collectAsState()
    val scope = rememberCoroutineScope()
    val project by app.db.projects().observe(projectId).collectAsState(initial = null)
    val mine = rec.projectId == projectId && rec.folder != null

    var topic by remember { mutableStateOf("") }
    var agenda by remember { mutableStateOf("") }
    var planned by remember { mutableStateOf("") }
    var live by remember { mutableStateOf(true) }
    var chosen by remember { mutableStateOf(setOf("Minutes", "Tasks", "Contradictions")) }
    var working by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    /** An imported recording (whole file), transcribed here rather than by the service. */
    var imported by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(rec.recording) {
        while (rec.recording) {
            now = System.currentTimeMillis(); delay(500)
        }
    }
    LaunchedEffect(Unit) {
        app.pendingMeetingFiles.remove(projectId)?.let { path ->
            topic = File(path).nameWithoutExtension
            transcribeImported(app, projectId, File(path), { working = it }, { error = it })?.let { imported = it }
            working = null
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) error = "Microphone permission is needed to record."
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val target = withContext(Dispatchers.IO) {
                val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: "recording.m4a"
                val f = app.files.resolve(projectId, "meetings/imported/${name.replace('/', '_')}")
                f.parentFile?.mkdirs()
                context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
                f
            }
            if (topic.isBlank()) topic = target.nameWithoutExtension
            transcribeImported(app, projectId, target, { working = it }, { error = it })?.let { imported = it }
            working = null
        }
    }

    fun newFolder(): Pair<File, String> {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.UK).format(Date())
        val slug = topic.replace(Regex("[^A-Za-z0-9 ]"), "").trim().replace(' ', '-').take(30)
        val rel = "meetings/$stamp" + if (slug.isNotBlank()) "_$slug" else ""
        return app.files.resolve(projectId, rel).apply { mkdirs() } to rel
    }

    fun start() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        error = null
        imported = null
        val (folder, rel) = newFolder()
        if (agenda.isNotBlank()) File(folder, "agenda.md").writeText("# Agenda: ${topic.ifBlank { "meeting" }}\n\n$agenda\n")
        RecordingService.start(context, projectId, folder, rel, agenda, planned.toIntOrNull(), live)
    }

    fun process(relFolder: String, name: String, agendaText: String) {
        scope.launch {
            working = "Preparing notes, tasks and checks…"
            error = null
            try {
                val message = MeetingProcessor.prepare(app, projectId, relFolder, name, agendaText, chosen.toList())
                if (message != null) app.pendingPrompts[projectId] = message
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
                title = {
                    Column {
                        Text("Meeting")
                        project?.let { Text(it.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ---------- Recording header ----------
            Box(
                Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(24.dp)).padding(20.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    val secs = (if (mine) rec.elapsed(now) else 0L) / 1000
                    Text(
                        "%02d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60),
                        style = MaterialTheme.typography.displaySmall, color = Color.White, fontWeight = FontWeight.Bold,
                    )
                    Text(
                        when {
                            mine && rec.recording && rec.paused -> "Paused"
                            mine && rec.recording -> "Recording · ${rec.parts.size - rec.pending}/${rec.parts.size} min transcribed"
                            mine && rec.pending > 0 -> "Finishing transcript… ${rec.pending} part(s) left"
                            mine && rec.done -> "Meeting recorded"
                            else -> "Ready"
                        },
                        color = Color.White.copy(alpha = 0.9f),
                    )
                    Spacer(Modifier.size(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        val white = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Brand.Violet)
                        if (!(mine && rec.recording)) {
                            FilledIconButton(onClick = { start() }, modifier = Modifier.size(72.dp), colors = white, enabled = working == null) {
                                Icon(Icons.Filled.FiberManualRecord, "Record", Modifier.size(36.dp), tint = Brand.Coral)
                            }
                        } else {
                            FilledIconButton(
                                onClick = { RecordingService.send(context, if (rec.paused) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE) },
                                modifier = Modifier.size(60.dp), colors = white,
                            ) { Icon(if (rec.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (rec.paused) "Resume" else "Pause") }
                            FilledIconButton(onClick = { RecordingService.send(context, RecordingService.ACTION_STOP) }, modifier = Modifier.size(72.dp), colors = white) {
                                Icon(Icons.Filled.Stop, "Stop", Modifier.size(36.dp), tint = Brand.Coral)
                            }
                        }
                    }
                }
            }

            // ---------- Live assistant ----------
            if (mine && (rec.recording || rec.advice != null)) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AgentAvatar(28.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Live assistant", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (rec.advising) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            else TextButton(onClick = { RecordingService.send(context, RecordingService.ACTION_ADVISE) }) { Text("Check now") }
                        }
                        val advice = rec.advice
                        if (advice == null) {
                            Text(
                                if (rec.liveAssist) "Listening… advice appears every couple of minutes as the transcript builds."
                                else "Live assist is off. Tap Check now for advice.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            MarkdownText(advice)
                            Text(
                                "Updated ${SimpleDateFormat("HH:mm", Locale.UK).format(Date(rec.adviceAt))}",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            }
            if (mine && rec.transcript.isNotBlank()) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Transcript (latest)", style = MaterialTheme.typography.titleSmall)
                        Text("…" + rec.transcript.takeLast(700), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            rec.error?.takeIf { mine }?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            // ---------- Set-up (before recording) ----------
            if (!(mine && (rec.recording || rec.pending > 0))) {
                OutlinedTextField(topic, { topic = it }, label = { Text("Meeting name / topic") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    agenda, { agenda = it },
                    label = { Text("Agenda (optional)") },
                    placeholder = { Text("1. Progress update (10 min)\n2. Warehouse scanning decision (15 min)\n3. Next steps (5 min)") },
                    minLines = 4, modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        planned, { planned = it }, label = { Text("Minutes") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(110.dp),
                    )
                    OutlinedButton(onClick = {
                        scope.launch {
                            working = "Drafting an agenda from the project's history…"
                            agenda = runCatching { MeetingAdvisor.suggestAgenda(app, projectId, topic, planned.toIntOrNull()) }
                                .getOrElse { error = it.message; agenda }
                            working = null
                        }
                    }) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Suggest agenda")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Live assistant")
                        Text(
                            "Keeps the meeting on track against the agenda, suggests questions using the project's skills, and warns of contradictions with project history.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = live, onCheckedChange = { live = it })
                }
                OutlinedButton(onClick = { importer.launch(arrayOf("audio/*")) }, enabled = working == null) {
                    Icon(Icons.Outlined.UploadFile, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import a recording")
                }
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.padding(12.dp)) {
                        Icon(Icons.Outlined.Call, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Phone calls: Android doesn't let apps capture call audio directly. Put the call on speaker and " +
                                "record here for the live assistant, or record with your phone's recorder and share the file to A.S.D Coworker.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // ---------- After the meeting ----------
            val ready = (mine && rec.done) || imported != null
            if (ready) {
                Text("Make from this meeting", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meetingOutputs.forEach { (label, _) ->
                        FilterChip(
                            selected = label in chosen,
                            onClick = { chosen = if (label in chosen) chosen - label else chosen + label },
                            label = { Text(label) },
                        )
                    }
                }
                Button(
                    onClick = {
                        val rel = if (imported != null) imported!!.first else rec.relFolder ?: return@Button
                        process(rel, topic.ifBlank { rel.substringAfterLast('/') }, if (imported != null) agenda else rec.agenda)
                    },
                    enabled = working == null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Create notes, tasks & checks") }
            }

            working?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(it)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Transcribes a whole imported file into its own meeting folder. Returns (relative folder, transcript). */
private suspend fun transcribeImported(
    app: com.asd.coworker.CoworkerApp,
    projectId: Long,
    file: File,
    progress: (String) -> Unit,
    onError: (String) -> Unit,
): Pair<String, String>? = try {
    progress("Transcribing ${file.name}…")
    val text = Transcriber.transcribe(app, file)
    val rel = "meetings/" + SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.UK).format(Date()) + "_" +
        file.nameWithoutExtension.replace(Regex("[^A-Za-z0-9]"), "-").take(30)
    withContext(Dispatchers.IO) { app.files.write(projectId, "$rel/transcript.md", "# Transcript: ${file.name}\n\n$text\n") }
    rel to text
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    onError(e.message ?: e.toString())
    null
}
