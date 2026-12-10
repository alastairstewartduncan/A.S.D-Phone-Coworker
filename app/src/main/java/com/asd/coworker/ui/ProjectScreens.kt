@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.ai.parseArgs
import com.asd.coworker.ai.toolCalls
import com.asd.coworker.app
import com.asd.coworker.data.MessageEntity
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

@Composable
fun ProjectsScreen(
    onOpen: (Long) -> Unit,
    onSettings: () -> Unit,
    onSchedules: () -> Unit,
    onWorkflows: () -> Unit,
    vm: ProjectsViewModel = viewModel(),
) {
    val projects by vm.projects.collectAsState(initial = emptyList())
    var showNew by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("A.S.D Coworker") },
                actions = {
                    IconButton(onClick = onWorkflows) { Icon(Icons.Outlined.AccountTree, "Workflows") }
                    IconButton(onClick = onSchedules) { Icon(Icons.Outlined.Schedule, "Scheduled tasks") }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showNew = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("New project") },
            )
        },
    ) { padding ->
        if (projects.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "No projects yet.\nCreate one, then add an API key in Settings to start chatting.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(projects, key = { it.id }) { project ->
                    ElevatedCard(onClick = { onOpen(project.id) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(project.name, style = MaterialTheme.typography.titleMedium)
                            if (project.instructions.isNotBlank()) {
                                Text(
                                    project.instructions,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNew) {
        ProjectDialog(
            title = "New project",
            initialName = "",
            initialInstructions = "",
            onDismiss = { showNew = false },
            onSave = { name, instructions ->
                vm.create(name, instructions)
                showNew = false
            },
        )
    }
}

@Composable
fun ProjectDialog(
    title: String,
    initialName: String,
    initialInstructions: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var instructions by remember { mutableStateOf(initialInstructions) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    instructions, { instructions = it },
                    label = { Text("Instructions (optional)") },
                    placeholder = { Text("e.g. I'm a BC solution architect. Keep notes in notes/.") },
                    minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, instructions) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ProjectScreen(projectId: Long, onBack: () -> Unit) {
    val app = LocalContext.current.app
    val vm: ChatViewModel = viewModel(key = "chat_$projectId") { ChatViewModel(app, projectId) }
    val project by vm.project.collectAsState(initial = null)
    val messages by vm.messages.collectAsState(initial = emptyList())
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(project?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Edit project & instructions") }, onClick = { menuOpen = false; editing = true })
                            DropdownMenuItem(text = { Text("Clear chat") }, onClick = { menuOpen = false; confirmClear = true })
                            DropdownMenuItem(text = { Text("Delete project") }, onClick = { menuOpen = false; confirmDelete = true })
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .fillMaxSize()
        ) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Chat") })
                Tab(selected = tab == 1, onClick = { tab = 1; vm.refreshFiles() }, text = { Text("Files") })
            }
            if (tab == 0) {
                ChatPane(messages, busy, error, onSend = { vm.send(it) }, onDismissError = { vm.clearError() }, modifier = Modifier.weight(1f))
            } else {
                FilesPane(vm, Modifier.weight(1f))
            }
        }
    }

    val current = project
    if (editing && current != null) {
        ProjectDialog(
            title = "Edit project",
            initialName = current.name,
            initialInstructions = current.instructions,
            onDismiss = { editing = false },
            onSave = { name, instructions -> vm.updateProject(name, instructions); editing = false },
        )
    }
    if (confirmClear) {
        ConfirmDialog("Clear chat?", "Messages in this project are removed. Files are kept.", "Clear",
            onConfirm = { vm.clearChat(); confirmClear = false }, onDismiss = { confirmClear = false })
    }
    if (confirmDelete) {
        ConfirmDialog("Delete project?", "This permanently deletes the chat, all project files and its scheduled tasks.", "Delete",
            onConfirm = { confirmDelete = false; vm.deleteProject(onBack) }, onDismiss = { confirmDelete = false })
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ChatPane(
    messages: List<MessageEntity>,
    busy: Boolean,
    error: String?,
    onSend: (String) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val total = messages.size + if (busy) 1 else 0
    LaunchedEffect(total) {
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    Column(modifier) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (messages.isEmpty() && !busy) {
                item {
                    Text(
                        "Chat about tasks, or ask it to do things: \"set an alarm for 6:30\", \"what's on my calendar this week?\", " +
                            "\"add dentist Friday 3pm\", \"open Spotify\", \"draft a text saying I'm running late\", " +
                            "\"every morning at 7 summarise the news into today.md\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
            items(messages, key = { it.id }) { MessageBubble(it) }
            if (busy) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Working…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (error != null) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(error, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onDismissError) { Text("Dismiss") }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message") },
                maxLines = 6,
            )
            IconButton(
                onClick = {
                    val text = input.trim()
                    if (text.isNotEmpty()) {
                        onSend(text)
                        input = ""
                    }
                },
                enabled = !busy && input.isNotBlank(),
            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }
}

@Composable
private fun MessageBubble(m: MessageEntity) {
    when (m.role) {
        "USER" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                SelectionContainer { Text(m.text, Modifier.padding(12.dp)) }
            }
        }
        "ASSISTANT" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m.text.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(max = 340.dp),
                ) {
                    SelectionContainer { Text(m.text, Modifier.padding(12.dp)) }
                }
            }
            m.toolCalls().forEach { call ->
                AssistChip(
                    onClick = {},
                    label = { Text("${call.name} ${toolArgSummary(call.argumentsJson)}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Outlined.Build, null, Modifier.size(16.dp)) },
                )
            }
        }
        else -> {
            var expanded by remember { mutableStateOf(false) }
            val shown = if (expanded || m.text.length <= 140) m.text else m.text.take(140) + "…"
            Text(
                "↳ ${m.toolName.orEmpty()}: $shown",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { expanded = !expanded }.padding(start = 12.dp, end = 12.dp),
            )
        }
    }
}

private fun toolArgSummary(json: String): String {
    val args = parseArgs(json)
    val first = listOf("path", "url").firstNotNullOfOrNull { (args[it] as? JsonPrimitive)?.content }
    return first ?: ""
}

@Composable
private fun FilesPane(vm: ChatViewModel, modifier: Modifier) {
    val files by vm.files.collectAsState()
    var viewing by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFile(uri)
    }
    LaunchedEffect(Unit) { vm.refreshFiles() }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                Icon(Icons.Outlined.UploadFile, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import file")
            }
            OutlinedButton(onClick = { vm.refreshFiles() }) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Refresh")
            }
        }
        if (files.isEmpty()) {
            Text(
                "No files yet. Ask the agent to create one, or import a file.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(files, key = { it }) { path ->
                    ListItem(
                        headlineContent = { Text(path) },
                        leadingContent = { Icon(Icons.Outlined.Description, null) },
                        modifier = Modifier.clickable { scope.launch { viewing = path to vm.readFile(path) } },
                    )
                }
            }
        }
    }

    viewing?.let { (name, text) ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(name) },
            text = {
                SelectionContainer {
                    Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("Close") } },
        )
    }
}
