@file:OptIn(ExperimentalMaterial3Api::class)

package com.asd.coworker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.data.Project
import com.asd.coworker.data.RunLog
import com.asd.coworker.data.Schedule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val stamp = SimpleDateFormat("EEE d MMM HH:mm", Locale.UK)

@Composable
fun SchedulesScreen(onBack: () -> Unit, vm: SchedulesViewModel = viewModel()) {
    val schedules by vm.schedules.collectAsState(initial = emptyList())
    val projects by vm.projects.collectAsState(initial = emptyList())
    val runs by vm.runs.collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<Schedule?>(null) }
    var deleting by remember { mutableStateOf<Schedule?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scheduled tasks") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            if (projects.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { editing = Schedule(projectId = projects.first().id, name = "", prompt = "") },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("New task") },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (projects.isEmpty()) {
                item { Text("Create a project first. Scheduled tasks run inside a project and save their results there.") }
            } else if (schedules.isEmpty()) {
                item {
                    Text(
                        "No tasks yet. Example: daily at 07:00, \"Summarise the BBC News headlines and the Preston weather into today.md\".",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(schedules, key = { it.id }) { s ->
                ScheduleCard(
                    schedule = s,
                    projectName = projects.firstOrNull { it.id == s.projectId }?.name ?: "?",
                    onToggle = { vm.save(s.copy(enabled = it)) },
                    onEdit = { editing = s },
                    onRun = { vm.runNow(s) },
                    onDelete = { deleting = s },
                )
            }
            if (runs.isNotEmpty()) {
                item { Text("Recent runs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                items(runs.take(30), key = { "run_${it.id}" }) { run ->
                    RunCard(run, schedules.firstOrNull { it.id == run.scheduleId }?.name ?: if (run.workflowId != null) "Workflow" else "Deleted task")
                }
            }
        }
    }

    editing?.let { s ->
        ScheduleDialog(s, projects, onDismiss = { editing = null }, onSave = { vm.save(it); editing = null })
    }
    deleting?.let { s ->
        ConfirmDialog("Delete task?", "\"${s.name}\" will stop running. Past results stay in the project.", "Delete",
            onConfirm = { vm.delete(s); deleting = null }, onDismiss = { deleting = null })
    }
}

private fun describe(s: Schedule): String = when (s.mode) {
    Schedule.MODE_INTERVAL -> "Every ${s.intervalMinutes.coerceAtLeast(15)} min"
    else -> "Daily at %02d:%02d".format(s.hour, s.minute)
}

@Composable
private fun ScheduleCard(
    schedule: Schedule,
    projectName: String,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onRun: () -> Unit,
    onDelete: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(schedule.name, style = MaterialTheme.typography.titleMedium)
                    Text("${describe(schedule)} · $projectName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = schedule.enabled, onCheckedChange = onToggle)
            }
            Text(schedule.prompt, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            schedule.lastRunAt?.let {
                Text(
                    "Last run ${stamp.format(Date(it))}: ${schedule.lastResult.orEmpty()}",
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = onRun) { Icon(Icons.Outlined.PlayArrow, "Run now") }
                IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Edit") }
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Delete") }
            }
        }
    }
}

@Composable
private fun RunCard(run: RunLog, name: String) {
    var expanded by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "${if (run.ok) "✓" else "✗"} $name · ${stamp.format(Date(run.startedAt))}",
                style = MaterialTheme.typography.titleSmall,
                color = if (run.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
            )
            Text(
                listOfNotNull(
                    run.model.ifBlank { null },
                    "${run.toolCalls} tool calls",
                    "${run.tokensIn + run.tokensOut} tokens",
                    "${(run.finishedAt - run.startedAt) / 1000}s",
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                run.output,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ScheduleDialog(
    initial: Schedule,
    projects: List<Project>,
    onDismiss: () -> Unit,
    onSave: (Schedule) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var prompt by remember { mutableStateOf(initial.prompt) }
    var projectId by remember { mutableStateOf(initial.projectId) }
    var mode by remember { mutableStateOf(initial.mode) }
    var interval by remember { mutableStateOf(initial.intervalMinutes.toString()) }
    var time by remember { mutableStateOf("%02d:%02d".format(initial.hour, initial.minute)) }
    var notify by remember { mutableStateOf(initial.notify) }
    var projectMenu by remember { mutableStateOf(false) }

    val parsedTime = Regex("^(\\d{1,2}):(\\d{2})$").find(time.trim())?.destructured?.let { (h, m) ->
        val hh = h.toInt()
        val mm = m.toInt()
        if (hh in 0..23 && mm in 0..59) hh to mm else null
    }
    val parsedInterval = interval.toIntOrNull()?.takeIf { it >= 15 }
    val valid = name.isNotBlank() && prompt.isNotBlank() &&
        (if (mode == Schedule.MODE_DAILY) parsedTime != null else parsedInterval != null)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "New scheduled task" else "Edit task") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Box {
                    OutlinedButton(onClick = { projectMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Project: " + (projects.firstOrNull { it.id == projectId }?.name ?: "?"), modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                        projects.forEach { p ->
                            DropdownMenuItem(text = { Text(p.name) }, onClick = { projectId = p.id; projectMenu = false })
                        }
                    }
                }
                OutlinedTextField(
                    prompt, { prompt = it },
                    label = { Text("What should the agent do?") },
                    minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == Schedule.MODE_DAILY, onClick = { mode = Schedule.MODE_DAILY }, label = { Text("Daily") })
                    FilterChip(selected = mode == Schedule.MODE_INTERVAL, onClick = { mode = Schedule.MODE_INTERVAL }, label = { Text("Repeat every") })
                }
                if (mode == Schedule.MODE_DAILY) {
                    OutlinedTextField(
                        time, { time = it },
                        label = { Text("Time (HH:MM, 24h)") },
                        isError = parsedTime == null, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        interval, { interval = it },
                        label = { Text("Minutes (15 or more)") },
                        isError = parsedInterval == null, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = notify, onCheckedChange = { notify = it })
                    Text("Notify me with the result")
                }
                Text(
                    "Android may delay runs by a few minutes to save battery. Runs need a network connection.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            prompt = prompt.trim(),
                            projectId = projectId,
                            mode = mode,
                            intervalMinutes = parsedInterval ?: initial.intervalMinutes,
                            hour = parsedTime?.first ?: initial.hour,
                            minute = parsedTime?.second ?: initial.minute,
                            notify = notify,
                        )
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
