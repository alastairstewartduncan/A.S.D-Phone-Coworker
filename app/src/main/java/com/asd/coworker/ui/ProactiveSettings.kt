package com.asd.coworker.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.asd.coworker.app
import com.asd.coworker.work.CrashReporter
import com.asd.coworker.work.PrepWorker
import com.asd.coworker.work.ProactiveSettings
import kotlinx.coroutines.launch
import java.io.File

/** Settings → Proactive assistant: prep packs before meetings and the email watch. */
@Composable
fun ProactiveCard() {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var prep by remember { mutableStateOf(false) }
    var minutes by remember { mutableStateOf(30) }
    var watch by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) prep = false
    }
    LaunchedEffect(Unit) {
        prep = ProactiveSettings.prepOn(app); minutes = ProactiveSettings.prepMinutes(app)
        watch = ProactiveSettings.watchOn(app); words = app.settings.secret(ProactiveSettings.WATCH_WORDS)
    }
    fun save() = scope.launch {
        app.settings.setSecret(ProactiveSettings.PREP, if (prep) "1" else "")
        app.settings.setSecret(ProactiveSettings.PREP_MINUTES, minutes.toString())
        app.settings.setSecret(ProactiveSettings.WATCH, if (watch) "1" else "")
        app.settings.setSecret(ProactiveSettings.WATCH_WORDS, words)
        PrepWorker.schedule(context, prep)
        saved = true
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("⚡ Proactive assistant", style = MaterialTheme.typography.titleSmall)
            Text("Works for you before you ask. Uses your Chat model; nothing is sent on your behalf.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Meeting prep packs")
                    Text("Before each calendar meeting: background from the matching project, open items, risks, questions and an agenda.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(prep, {
                    prep = it; saved = false
                    if (it && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
                        askCalendar.launch(Manifest.permission.READ_CALENDAR)
                    }
                })
            }
            if (prep) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Minutes before:", style = MaterialTheme.typography.bodySmall)
                listOf(15, 30, 60).forEach { m -> FilterChip(minutes == m, { minutes = m; saved = false }, label = { Text("$m") }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Email watch")
                    Text("When a Gmail/Outlook notification mentions a project or a watched name, get a one-line summary and next step, filed in that project.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(watch, { watch = it; saved = false })
            }
            if (watch) {
                OutlinedTextField(words, { words = it; saved = false }, label = { Text("Watch for (comma-separated)") },
                    placeholder = { Text("e.g. Jetchem, St Austell, invoice, go-live") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Allow notification access") }
                Text("Check your employer's policy before letting an app read work email notifications.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { save() }) { Text(if (saved) "Saved ✓" else "Save") }
        }
    }
}

/** Settings → Crash reports. */
@Composable
fun CrashCard() {
    val context = LocalContext.current
    var reports by remember { mutableStateOf(CrashReporter.reports(context)) }
    var issued by remember { mutableStateOf(CrashReporter.issued(context)) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("🩺 Crash reports", style = MaterialTheme.typography.titleSmall)
            Text(if (reports.isEmpty()) "No crashes recorded. 🎉" else "Open a report as a GitHub issue (you check it and press Submit), or share it to paste to Claude. Nothing is sent automatically.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            reports.take(5).forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.readLines().getOrNull(1)?.removePrefix("Time: ") ?: f.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        runCatching { CrashReporter.fileIssue(context, f) }
                            .onFailure { android.widget.Toast.makeText(context, "Couldn't open GitHub: ${it.message}", android.widget.Toast.LENGTH_LONG).show() }
                        issued = CrashReporter.issued(context)
                    }) { Text(if (f.name in issued) "Issue ✓" else "GitHub issue") }
                    TextButton(onClick = { CrashReporter.share(context, f) }) { Text("Share") }
                }
            }
            if (reports.isNotEmpty()) TextButton(onClick = { CrashReporter.clear(context); reports = emptyList() }) { Text("Clear all") }
        }
    }
}

/** Shown once at launch after a crash. */
@Composable
fun CrashPrompt() {
    val context = LocalContext.current
    var report by remember { mutableStateOf<File?>(CrashReporter.unseen(context).firstOrNull()) }
    report?.let { f ->
        AlertDialog(
            onDismissRequest = { CrashReporter.markSeen(context); report = null },
            title = { Text("Sorry, the app crashed") },
            text = { Text("A crash report was saved. Open it as a GitHub issue (you check it before submitting) or share it, so it can be fixed.\n\n" +
                f.readText().lines().drop(5).take(4).joinToString("\n").take(300)) },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        runCatching { CrashReporter.fileIssue(context, f) }
                        CrashReporter.markSeen(context); report = null
                    }) { Text("GitHub issue") }
                    TextButton(onClick = { CrashReporter.share(context, f); CrashReporter.markSeen(context); report = null }) { Text("Share") }
                }
            },
            dismissButton = { TextButton(onClick = { CrashReporter.markSeen(context); report = null }) { Text("Not now") } },
        )
    }
}
