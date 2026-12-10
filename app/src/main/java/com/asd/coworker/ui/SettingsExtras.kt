package com.asd.coworker.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asd.coworker.data.McpServer
import com.asd.coworker.settings.ApiStyle
import com.asd.coworker.settings.JobModel
import com.asd.coworker.settings.ProviderKind
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
private fun SectionCard(title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            content()
        }
    }
}

@Composable
fun MemoryCard(state: SettingsState, vm: SettingsViewModel) {
    var fact by remember { mutableStateOf("") }
    SectionCard(
        "Memory",
        "Facts every chat, project and agent knows about you. The AI can add to it when you say \"remember…\".",
    ) {
        if (state.memory.isEmpty()) Text("Nothing saved yet.", style = MaterialTheme.typography.bodySmall)
        state.memory.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { vm.removeMemory(item) }) { Icon(Icons.Outlined.Delete, "Forget") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(fact, { fact = it }, label = { Text("Add a fact") }, modifier = Modifier.weight(1f), singleLine = true)
            TextButton(onClick = { vm.addMemory(fact); fact = "" }, enabled = fact.isNotBlank()) { Text("Add") }
        }
    }
}

@Composable
fun TranscriptionCard(state: SettingsState, vm: SettingsViewModel) {
    val current = state.transcription ?: return
    var provider by remember(current) { mutableStateOf(current.provider) }
    var model by remember(current) { mutableStateOf(current.model) }
    var open by remember { mutableStateOf(false) }
    SectionCard(
        "Meeting transcription",
        "Used by the meeting recorder. On the phone works offline and free (Google's on-device speech recognition); " +
            "OpenAI (whisper-1 or gpt-4o-transcribe) is usually more accurate; or a Whisper server on your laptop via the home-server provider.",
    ) {
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(if (provider.style == ApiStyle.ON_DEVICE) "On the phone (offline, free)" else provider.label, Modifier.weight(1f))
                Icon(Icons.Filled.ArrowDropDown, null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                ProviderKind.entries.filter { it.style == ApiStyle.OPENAI || it.style == ApiStyle.ON_DEVICE }.forEach { kind ->
                    DropdownMenuItem(
                        text = { Text(if (kind.style == ApiStyle.ON_DEVICE) "On the phone (offline, free)" else kind.label) },
                        onClick = { provider = kind; if (kind.style == ApiStyle.ON_DEVICE) model = "on-device"; open = false },
                    )
                }
            }
        }
        OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(
            onClick = { vm.setTranscription(JobModel(provider, model)) },
            enabled = model.isNotBlank() && (provider != current.provider || model != current.model),
            modifier = Modifier.align(Alignment.End),
        ) { Text("Save") }
    }
}

@Composable
fun McpCard(vm: SettingsViewModel) {
    val servers by vm.mcpServers.collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<McpServer?>(null) }
    SectionCard(
        "MCP servers",
        "Connect remote MCP servers (Streamable HTTP) to give agents more tools: Jira, GitHub, your own servers over Tailscale… " +
            "Their tools appear as server__tool in chat and scheduled runs.",
    ) {
        servers.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.name)
                    Text(s.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Switch(checked = s.enabled, onCheckedChange = { vm.saveServer(s.copy(enabled = it)) })
                TextButton(onClick = { editing = s }) { Text("Edit") }
            }
        }
        OutlinedButton(onClick = { editing = McpServer(name = "", url = "") }) { Text("+ Add server") }
        Text("Suggested", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
        com.asd.coworker.templates.mcpSuggestions.forEach { sug ->
            val added = servers.any { it.url.trimEnd('/') == sug.url.trimEnd('/') }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sug.name)
                    Text("${sug.what} Auth: ${sug.auth}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (added) Text("Added", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                else TextButton(onClick = { editing = McpServer(name = sug.name, url = sug.url, askFirst = sug.auth != "None") }) { Text("Add") }
            }
        }
        Text(
            "Tip: tap Test after adding to check the connection. Servers marked \"Ask me\" need your OK for each tool call; " +
                "an agent's tool access can also switch individual server__tool names off.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    editing?.let { server ->
        McpServerDialog(server, vm, onDismiss = { editing = null })
    }
}

@Composable
private fun McpServerDialog(initial: McpServer, vm: SettingsViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var url by remember { mutableStateOf(initial.url) }
    var auth by remember { mutableStateOf(initial.auth) }
    var ask by remember { mutableStateOf(initial.askFirst) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun current() = initial.copy(name = name.trim(), url = url.trim(), auth = auth.trim(), askFirst = ask)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "Add MCP server" else "Edit MCP server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(
                    url, { url = it }, label = { Text("URL") }, singleLine = true,
                    placeholder = { Text("https://example.com/mcp") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    auth, { auth = it }, label = { Text("Auth (optional)") }, singleLine = true,
                    placeholder = { Text("token, or Header-Name: value") },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = ask, onCheckedChange = { ask = it })
                    Text("Ask me before each tool call")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { scope.launch { result = "Testing…"; result = vm.testServer(current()) } }, enabled = url.isNotBlank()) {
                        Text("Test")
                    }
                    if (initial.id != 0L) TextButton(onClick = { vm.deleteServer(initial); onDismiss() }) { Text("Delete") }
                }
                result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.saveServer(current()); onDismiss() }, enabled = name.isNotBlank() && url.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun BudgetRow(state: SettingsState, vm: SettingsViewModel) {
    var text by remember(state.budget) { mutableStateOf(state.budget?.let { "%.2f".format(it) }.orEmpty()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it },
            label = { Text("Monthly budget £") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { vm.setBudget(text.toDoubleOrNull()) }) { Text("Save") }
    }
}

@Composable
fun PriceDialog(model: String, current: Pair<Double, Double>?, onSave: (Double?, Double?) -> Unit, onDismiss: () -> Unit) {
    var input by remember { mutableStateOf(current?.first?.toString().orEmpty()) }
    var output by remember { mutableStateOf(current?.second?.toString().orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Price for $model") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("£ per million tokens, from your provider's pricing page.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(input, { input = it }, label = { Text("Input £ / 1M") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(output, { output = it }, label = { Text("Output £ / 1M") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        },
        confirmButton = { TextButton(onClick = { onSave(input.toDoubleOrNull(), output.toDoubleOrNull()) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null, null) }) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
fun BackupCard(vm: SettingsViewModel) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf<android.net.Uri?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch { status = "Backing up…"; status = vm.backup(uri) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> confirmRestore = uri }
    SectionCard(
        "Backup & restore",
        "Saves chats, projects, files, agents, skills, workflows and settings to a zip. Choose Google Drive or your home " +
            "server in the save screen. API keys stay locked to this phone, so re-enter them after restoring on a new one.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { save.launch("asd-coworker-backup-${LocalDate.now()}.zip") }) { Text("Back up now") }
            OutlinedButton(onClick = { open.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Restore") }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    confirmRestore?.let { uri ->
        ConfirmDialog(
            "Restore this backup?",
            "Everything in the app is replaced with the backup, then the app restarts.",
            "Restore",
            onConfirm = { confirmRestore = null; scope.launch { status = "Restoring…"; status = vm.restore(uri) } },
            onDismiss = { confirmRestore = null },
        )
    }
}

@Composable
fun LockCard(state: SettingsState, vm: SettingsViewModel) {
    SectionCard("App lock", "Ask for your fingerprint, face or screen lock when opening the app (after a minute away).") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Lock A.S.D Coworker", Modifier.weight(1f))
            Switch(checked = state.lock, onCheckedChange = { vm.setLock(it) })
        }
    }
}

@Composable
fun RoutingCard(state: SettingsState, vm: SettingsViewModel) {
    val current = state.routing ?: return
    var enabled by remember(current) { mutableStateOf(current.first) }
    var provider by remember(current) { mutableStateOf(current.second.provider) }
    var model by remember(current) { mutableStateOf(current.second.model) }
    var open by remember { mutableStateOf(false) }
    SectionCard(
        "Smart model choice",
        "Quick, simple messages go to a fast, cheap model (or free Gemini Nano); real work goes to your Chat model. " +
            "Once your monthly budget is reached, everything uses the quick model. Agents with their own model aren't affected.",
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Use smart choice", Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Quick model: ${provider.label}", Modifier.weight(1f))
                Icon(Icons.Filled.ArrowDropDown, null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                ProviderKind.entries.forEach { kind ->
                    DropdownMenuItem(text = { Text(kind.label) }, onClick = {
                        provider = kind
                        if (kind.style == ApiStyle.ON_DEVICE) model = "gemini-nano"
                        open = false
                    })
                }
            }
        }
        OutlinedTextField(model, { model = it }, label = { Text("Quick model id (e.g. claude-haiku-5-5)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.setRouting(enabled, JobModel(provider, model)) }, modifier = Modifier.align(Alignment.End)) { Text("Save") }
    }
}

@Composable
fun NudgesCard(state: SettingsState, vm: SettingsViewModel) {
    val current = state.nudges ?: return
    var enabled by remember(current) { mutableStateOf(current.first) }
    var time by remember(current) { mutableStateOf(current.second) }
    SectionCard(
        "Daily nudges",
        "Each morning the agent looks at overdue and due-today tasks across your projects, today's calendar and open risks, " +
            "and sends a short \"what to focus on\" notification.",
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Send daily nudges", Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(time, { time = it }, label = { Text("Time (HH:MM)") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.setNudges(enabled, time) }, enabled = Regex("^\\d{1,2}:\\d{2}$").matches(time.trim())) { Text("Save") }
        }
    }
}
