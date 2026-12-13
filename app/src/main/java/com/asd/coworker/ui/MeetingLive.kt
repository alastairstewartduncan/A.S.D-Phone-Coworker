package com.asd.coworker.ui

import android.content.Intent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.asd.coworker.agent.MeetingNotes
import com.asd.coworker.agent.noteTemplates
import com.asd.coworker.app
import com.asd.coworker.work.RecState
import com.asd.coworker.work.RecordingService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun stamp(ms: Long) = "%02d:%02d".format(ms / 60_000, ms / 1000 % 60)

/** A pulsing dot and "Listening" line, so you can see the mic is hearing people. */
@Composable
fun ListeningBar(rec: RecState) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(300) } }
    val hearing = rec.recording && !rec.paused && now - rec.heardAt < 2_000
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        0.35f, 1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "a",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(10.dp).clip(CircleShape)
                .background(if (hearing) Brand.Mint else if (rec.paused) Brand.Amber else Color.Gray)
                .alpha(if (hearing) pulse else 1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            when {
                rec.paused -> "Paused"
                rec.status != null -> rec.status
                hearing -> "Hearing speech" + if (rec.live) " · live on this phone" else ""
                rec.live -> "Listening… start talking"
                else -> "Listening… text appears every 20 seconds"
            },
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** During the meeting: live transcript, your notes pad, and the AI, in tabs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveMeetingPanel(rec: RecState, projectId: Long) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ListeningBar(rec)
            PrimaryTabRow(selectedTabIndex = tab) {
                listOf("Transcript", "My notes", "AI").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
            }
            when (tab) {
                0 -> {
                    // A lazy list: only visible lines are drawn, so long meetings stay smooth.
                    val list = androidx.compose.foundation.lazy.rememberLazyListState()
                    val count = rec.lines.size
                    LaunchedEffect(count) { if (count > 0) list.animateScrollToItem(count) }
                    if (rec.lines.isEmpty() && rec.partial.isBlank() && rec.parts.none { !it.isNullOrBlank() }) {
                        Text("Nothing heard yet. Hold the phone near whoever's speaking.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.foundation.lazy.LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxWidth().height(320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (rec.lines.isNotEmpty()) {
                            items(rec.lines.size, key = { it }) { i ->
                                val l = rec.lines[i]
                                Row {
                                    Text(stamp(l.atMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.width(44.dp).padding(top = 2.dp))
                                    Text(l.text, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        } else {
                            items(rec.parts.size, key = { "p$it" }) { i ->
                                rec.parts[i]?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            }
                        }
                        item(key = "partial") {
                            PartialLine(rec.partial)
                        }
                    }
                }
                1 -> {
                    Text("Jot down what matters, roughly. Afterwards the AI keeps your points and fills in the detail from the transcript.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        rec.myNotes, { RecordingService.setNotes(it) },
                        placeholder = { Text("- budget agreed?\n- go-live date\n- Sam to send stock file") },
                        minLines = 8, modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AgentAvatar(24.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Live assistant", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (rec.advising) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else TextButton(onClick = { RecordingService.send(context, RecordingService.ACTION_ADVISE) }) { Text("Check now") }
                    }
                    rec.advice?.let { MarkdownText(it) }
                        ?: Text("Tips, questions to ask and agenda checks appear here as the meeting goes on.",
                            style = MaterialTheme.typography.bodySmall)
                    AskBox(hint = "Ask about the meeting so far") { q ->
                        MeetingNotes.ask(context.app, projectId, null, q, liveTranscript = rec.transcript, notes = rec.myNotes)
                    }
                }
            }
        }
    }
}

/** The words being heard right now; kept separate so only this line redraws as people speak. */
@Composable
private fun PartialLine(partial: String) {
    if (partial.isNotBlank()) Text(partial, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 44.dp))
}

/** A question box with answers listed underneath. */
@Composable
fun AskBox(hint: String, answer: suspend (String) -> String) {
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val qa = remember { mutableStateListOf<Pair<String, String>>() }
    qa.forEach { (question, a) ->
        Text("❓ $question", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        MarkdownText(a)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(q, { q = it }, placeholder = { Text(hint) }, modifier = Modifier.weight(1f), singleLine = true)
        if (busy) CircularProgressIndicator(Modifier.padding(8.dp).size(20.dp), strokeWidth = 2.dp)
        else IconButton(onClick = {
            val question = q.trim(); if (question.isEmpty()) return@IconButton
            q = ""; busy = true
            scope.launch {
                val a = runCatching { answer(question) }.getOrElse { "Couldn't answer: ${it.message}" }
                qa += question to a; busy = false
            }
        }) { Icon(Icons.AutoMirrored.Filled.Send, "Ask") }
    }
}

/** After the meeting: pick a template, enhance your notes, read the transcript and ask questions. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AfterMeetingPanel(projectId: Long, folder: String, title: String, myNotes: String, agenda: String, onOpenChat: (String) -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var template by remember { mutableStateOf("General") }
    var notes by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tasks by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) }
    var transcript by remember { mutableStateOf("") }
    LaunchedEffect(folder) {
        transcript = runCatching { app.files.read(projectId, "$folder/transcript.md", 400_000) }.getOrDefault("")
        notes = runCatching { app.files.read(projectId, "$folder/notes.md", 100_000) }.getOrNull()?.takeIf { it.isNotBlank() }
    }
    fun enhance() {
        busy = true; error = null
        scope.launch {
            runCatching { MeetingNotes.enhance(app, projectId, folder, title, template, myNotes, agenda) }
                .onSuccess { (n, t) -> notes = n; tasks = t; tab = 0 }
                .onFailure { error = it.message }
            busy = false
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("✨ Meeting notes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Template", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                noteTemplates.keys.forEach { t -> FilterChip(template == t, { template = t }, label = { Text(t) }) }
            }
            Button(onClick = { enhance() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White); Spacer(Modifier.width(8.dp)); Text("Writing notes…") }
                else { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (notes == null) "Enhance notes" else "Redo with this template") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (notes != null || transcript.isNotBlank()) {
                PrimaryTabRow(selectedTabIndex = tab) {
                    listOf("Notes", "Transcript", "Ask").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
                }
                when (tab) {
                    0 -> notes?.let { n ->
                        if (tasks > 0) Text("✅ $tasks task(s) added to the project", color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge)
                        MarkdownText(n)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, n), "Share notes"))
                            }) { Icon(Icons.Outlined.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
                            OutlinedButton(onClick = {
                                onOpenChat("Here are my notes from \"$title\" ($folder/notes.md). Draft a short follow-up email to the attendees with the outcomes and actions.")
                            }) { Text("Follow-up email") }
                        }
                        MeetingActionsPanel(title, n)
                    } ?: Text("Tap Enhance notes to write them.", style = MaterialTheme.typography.bodySmall)
                    1 -> Text(transcript.removePrefix("# Transcript").trim().ifBlank { "No transcript." }, style = MaterialTheme.typography.bodySmall)
                    else -> AskBox("e.g. What did we agree on dates?") { q -> MeetingNotes.ask(app, projectId, folder, q, notes = notes.orEmpty()) }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

/**
 * The meeting's actions, each with buttons that open the phone's own Calendar or email app already filled in.
 * Nothing is saved or sent until you do it there. (Actions are already added to the project's tasks.)
 */
@Composable
private fun MeetingActionsPanel(title: String, notes: String) {
    val context = LocalContext.current
    val actions = remember(notes) { com.asd.coworker.agent.MeetingActions.parse(notes) }
    if (actions.isEmpty()) return
    val done = remember(notes) { mutableStateListOf<String>() }
    fun open(intent: Intent, what: String) {
        runCatching { context.startActivity(intent) }
            .onFailure { android.widget.Toast.makeText(context, "No app found for $what", android.widget.Toast.LENGTH_SHORT).show() }
    }
    fun line(a: com.asd.coworker.agent.MeetingAction) =
        "• ${a.task}" + listOf(a.owner, a.due).filter { it.isNotBlank() }.joinToString(" · ").let { if (it.isBlank()) "" else " ($it)" }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("📤 Send the actions out", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("Each button opens your Calendar or email app filled in. Nothing is saved or sent until you do it there.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions.forEach { a ->
                Column {
                    Text(line(a), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            val day = com.asd.coworker.agent.MeetingActions.dueDate(a.due) ?: java.time.LocalDate.now().plusDays(1)
                            val start = day.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                            open(Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
                                .putExtra(android.provider.CalendarContract.Events.TITLE, a.task)
                                .putExtra(android.provider.CalendarContract.Events.DESCRIPTION,
                                    "Action from \"$title\"" + (if (a.owner.isNotBlank()) "\nOwner: ${a.owner}" else "") + (if (a.due.isNotBlank()) "\nDue: ${a.due}" else ""))
                                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, start + 86_400_000L)
                                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, true), "calendar")
                            done += a.task
                        }) { Text(if (a.task in done) "📅 Opened ✓" else "📅 Calendar") }
                        TextButton(onClick = {
                            open(Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:"))
                                .putExtra(Intent.EXTRA_SUBJECT, "Action: ${a.task}")
                                .putExtra(Intent.EXTRA_TEXT, "Hi${if (a.owner.isNotBlank()) " ${a.owner}" else ""},\n\nFrom \"$title\":\n${line(a)}\n\nThanks"), "email")
                        }) { Text("✉️ Email") }
                    }
                }
            }
            OutlinedButton(onClick = {
                val body = buildString {
                    append("Hi all,\n\nThanks for today. Actions from \"$title\":\n\n")
                    actions.forEach { append(line(it)).append("\n") }
                    append("\nShout if I've missed anything.\n")
                }
                open(Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:"))
                    .putExtra(Intent.EXTRA_SUBJECT, "Actions: $title")
                    .putExtra(Intent.EXTRA_TEXT, body), "email")
            }, modifier = Modifier.fillMaxWidth()) { Text("✉️ Email all ${actions.size} actions") }
        }
    }
}
