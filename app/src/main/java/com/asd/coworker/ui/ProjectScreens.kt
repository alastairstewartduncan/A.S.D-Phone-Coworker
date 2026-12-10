@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import android.graphics.Bitmap
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.asd.coworker.ai.attachmentList
import com.asd.coworker.data.AgentProfile
import com.asd.coworker.data.Media
import com.asd.coworker.data.Project
import com.asd.coworker.data.Skill
import com.asd.coworker.data.UsageTotal
import com.asd.coworker.data.decodeIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Stop
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.material.icons.outlined.SmartToy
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
    onAgents: () -> Unit,
    onNewChat: () -> Unit,
    vm: ProjectsViewModel = viewModel(),
) {
    var showAllChats by remember { mutableStateOf(false) }
    val projects by vm.projects.collectAsState(initial = emptyList())
    val agents by vm.agents.collectAsState(initial = emptyList())
    val skills by vm.skills.collectAsState(initial = emptyList())
    val usageByProject by vm.usageByProject.collectAsState(initial = emptyList())
    var showNew by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("A.S.D Coworker") },
                actions = {
                    IconButton(onClick = onAgents) { Icon(Icons.Outlined.SmartToy, "Agents & skills") }
                    IconButton(onClick = onWorkflows) { Icon(Icons.Outlined.AccountTree, "Workflows") }
                    IconButton(onClick = onSchedules) { Icon(Icons.Outlined.Schedule, "Scheduled tasks") }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onNewChat() },
                icon = { Icon(Icons.Outlined.ChatBubbleOutline, null) },
                text = { Text("New chat") },
            )
        },
    ) { padding ->
        val chats = projects.filter { it.kind == Project.KIND_CHAT }
        val realProjects = projects.filter { it.kind != Project.KIND_CHAT }
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Chats", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onNewChat() }) { Text("+ Chat") }
                }
            }
            if (chats.isEmpty()) {
                item {
                    Text(
                        "Quick chats that aren't part of a project. Tap New chat, or use the Quick Settings tile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(chats.take(if (showAllChats) chats.size else 5), key = { it.id }) { chat ->
                ElevatedCard(onClick = { onOpen(chat.id) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(chat.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                            usageByProject.firstOrNull { it.projectId == chat.id }?.let { u ->
                                Text(usageLine(u.tokensIn, u.tokensOut), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (chats.size > 5) {
                item {
                    TextButton(onClick = { showAllChats = !showAllChats }) {
                        Text(if (showAllChats) "Show fewer" else "Show all ${chats.size} chats")
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Projects", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showNew = true }) { Text("+ Project") }
                }
            }
            if (realProjects.isEmpty()) {
                item {
                    Text(
                        "Projects keep chat, files, an agent and skills together. Add an API key in Settings to get started.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(realProjects, key = { it.id }) { project ->
                ElevatedCard(onClick = { onOpen(project.id) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(project.name, style = MaterialTheme.typography.titleMedium)
                        usageByProject.firstOrNull { it.projectId == project.id }?.let { u ->
                            Text(
                                usageLine(u.tokensIn, u.tokensOut) + " · ${u.turns} runs",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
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

    if (showNew) {
        ProjectDialog(
            title = "New project",
            initial = null,
            agents = agents,
            skills = skills,
            onDismiss = { showNew = false },
            onSave = { name, instructions, agentId, skillIds ->
                vm.create(name, instructions, agentId, skillIds)
                showNew = false
            },
        )
    }
}

@Composable
fun ProjectDialog(
    title: String,
    initial: Project?,
    agents: List<AgentProfile>,
    skills: List<Skill>,
    onDismiss: () -> Unit,
    onSave: (String, String, Long?, List<Long>) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var instructions by remember { mutableStateOf(initial?.instructions.orEmpty()) }
    var agentId by remember { mutableStateOf(initial?.agentId) }
    val skillIds = remember { mutableStateListOf<Long>().apply { addAll(decodeIds(initial?.skillIds)) } }
    var agentMenu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    instructions, { instructions = it },
                    label = { Text("Instructions (optional)") },
                    placeholder = { Text("e.g. I'm a BC solution architect. Keep notes in notes/.") },
                    minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
                )
                Text("Agent", style = MaterialTheme.typography.labelLarge)
                Box {
                    OutlinedButton(onClick = { agentMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(agents.firstOrNull { it.id == agentId }?.name ?: "Default assistant", modifier = Modifier.weight(1f))
                    }
                    DropdownMenu(expanded = agentMenu, onDismissRequest = { agentMenu = false }) {
                        DropdownMenuItem(text = { Text("Default assistant") }, onClick = { agentId = null; agentMenu = false })
                        agents.forEach { a ->
                            DropdownMenuItem(text = { Text(a.name) }, onClick = { agentId = a.id; agentMenu = false })
                        }
                    }
                }
                if (skills.isNotEmpty()) {
                    Text("Skills", style = MaterialTheme.typography.labelLarge)
                    skills.forEach { sk ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = sk.id in skillIds,
                                onCheckedChange = { if (it) skillIds.add(sk.id) else skillIds.remove(sk.id) },
                            )
                            Text(sk.name)
                        }
                    }
                } else {
                    Text("Create agents and skills from the robot icon on the home screen.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, instructions, agentId, skillIds.toList()) }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ProjectScreen(projectId: Long, onBack: () -> Unit, onRecord: () -> Unit, startVoice: Boolean = false) {
    val app = LocalContext.current.app
    val vm: ChatViewModel = viewModel(key = "chat_$projectId") { ChatViewModel(app, projectId) }
    val project by vm.project.collectAsState(initial = null)
    val messages by vm.messages.collectAsState(initial = emptyList())
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val agents by vm.agents.collectAsState(initial = emptyList())
    val skills by vm.skills.collectAsState(initial = emptyList())
    val pending by vm.pending.collectAsState()
    val approval by vm.approvals.pending.collectAsState()
    val usageTotal by vm.usageTotal.collectAsState(initial = UsageTotal(0, 0, 0))
    approval?.let { ApprovalDialog(it, onAnswer = { ok -> vm.approvals.answer(ok) }) }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val speaking by vm.speakReplies.collectAsState()
    val isChat = project?.kind == Project.KIND_CHAT
    val noun = if (isChat) "chat" else "project"

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(project?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val agentName = agents.firstOrNull { it.id == project?.agentId }?.name
                        val skillCount = decodeIds(project?.skillIds).size
                        val tokens = (usageTotal.tokensIn + usageTotal.tokensOut).takeIf { it > 0 }?.let { "${fmtTokens(it)} tokens" }
                        if (agentName != null || skillCount > 0 || tokens != null) {
                            Text(
                                listOfNotNull(agentName, if (skillCount > 0) "$skillCount skills" else null, tokens).joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(if (isChat) "Name, agent & skills" else "Project, agent & skills") },
                                onClick = { menuOpen = false; editing = true },
                            )
                            DropdownMenuItem(
                                text = { Text(if (speaking) "Stop reading replies aloud" else "Read replies aloud") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.VolumeUp, null) },
                                onClick = { menuOpen = false; vm.toggleSpeak() },
                            )
                            DropdownMenuItem(
                                text = { Text("Record meeting") },
                                leadingIcon = { Icon(Icons.Outlined.Mic, null) },
                                onClick = { menuOpen = false; onRecord() },
                            )
                            DropdownMenuItem(text = { Text("Clear chat") }, onClick = { menuOpen = false; confirmClear = true })
                            DropdownMenuItem(text = { Text("Delete $noun") }, onClick = { menuOpen = false; confirmDelete = true })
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
            if (!isChat) {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Chat") })
                    Tab(selected = tab == 1, onClick = { tab = 1; vm.refreshFiles() }, text = { Text("Files") })
                }
            }
            if (tab == 0 || isChat) {
                ChatPane(vm, messages, busy, error, pending, onRecord, startVoice, modifier = Modifier.weight(1f))
            } else {
                FilesPane(vm, Modifier.weight(1f))
            }
        }
    }

    val current = project
    if (editing && current != null) {
        ProjectDialog(
            title = "Project, agent & skills",
            initial = current,
            agents = agents,
            skills = skills,
            onDismiss = { editing = false },
            onSave = { name, instructions, agentId, skillIds -> vm.updateProject(name, instructions, agentId, skillIds); editing = false },
        )
    }
    if (confirmClear) {
        ConfirmDialog("Clear chat?", "Messages in this project are removed. Files are kept.", "Clear",
            onConfirm = { vm.clearChat(); confirmClear = false }, onDismiss = { confirmClear = false })
    }
    if (confirmDelete) {
        ConfirmDialog("Delete $noun?", "This permanently deletes the chat, its files, workflows and scheduled tasks.", "Delete",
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
    vm: ChatViewModel,
    messages: List<MessageEntity>,
    busy: Boolean,
    error: String?,
    pending: List<String>,
    onRecord: () -> Unit,
    startVoice: Boolean,
    modifier: Modifier,
) {
    var input by rememberSaveable { mutableStateOf(vm.initialDraft) }
    val pushed by vm.draftPush.collectAsState()
    LaunchedEffect(pushed) {
        pushed?.let {
            input = (it + input).trim() + " "
            vm.draftConsumed()
        }
    }
    var autoSendVoice by rememberSaveable { mutableStateOf(false) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            if (autoSendVoice) vm.send(spoken) else input = (input + " " + spoken).trim()
        }
        autoSendVoice = false
    }
    fun listen(autoSend: Boolean) {
        autoSendVoice = autoSend
        runCatching {
            voice.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask A.S.D Coworker")
            )
        }
    }
    var voiceStarted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startVoice) {
        if (startVoice && !voiceStarted) {
            voiceStarted = true
            listen(autoSend = true)
        }
    }
    val attachAny = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.attachFiles(uris)
    }
    var attachMenu by remember { mutableStateOf(false) }
    var capturing by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val usageList by vm.usage.collectAsState(initial = emptyList())
    val usageMap = remember(usageList) { usageList.associateBy { it.messageId } }
    val total = messages.size + if (busy) 1 else 0
    LaunchedEffect(total) {
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        capturing?.let { vm.onCaptured(it, ok) }
        capturing = null
    }
    val takeVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        capturing?.let { vm.onCaptured(it, ok) }
        capturing = null
    }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        if (uris.isNotEmpty()) vm.addFromGallery(uris)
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
                            "\"add dentist Friday 3pm\", \"open Spotify\", \"what's in this photo?\" (tap the camera), " +
                            "\"make a skill for writing meeting minutes\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
            items(messages, key = { it.id }) { m ->
                Column(Modifier.fillMaxWidth()) {
                    MessageBubble(m, vm)
                    usageMap[m.id]?.let { u ->
                        Text(
                            "${u.model} · ${usageLine(u.tokensIn.toLong(), u.tokensOut.toLong(), isEstimated(u.provider))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(start = 8.dp, top = 2.dp),
                        )
                    }
                }
            }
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
                    TextButton(onClick = { vm.clearError() }) { Text("Dismiss") }
                }
            }
        }
        if (pending.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(pending, key = { it }) { path ->
                    Box {
                        MediaThumb(vm.fileFor(path), Modifier.size(72.dp))
                        IconButton(onClick = { vm.removePending(path) }, modifier = Modifier.size(24.dp).align(Alignment.TopEnd)) {
                            Icon(Icons.Filled.Close, "Remove", tint = Color.White)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            Box {
                IconButton(onClick = { attachMenu = true }) { Icon(Icons.Outlined.AddAPhoto, "Add photo or video") }
                DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Take photo") },
                        leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) },
                        onClick = {
                            attachMenu = false
                            val (path, uri) = vm.newCapture(video = false)
                            capturing = path
                            takePhoto.launch(uri)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Record video") },
                        leadingIcon = { Icon(Icons.Outlined.Videocam, null) },
                        onClick = {
                            attachMenu = false
                            val (path, uri) = vm.newCapture(video = true)
                            capturing = path
                            takeVideo.launch(uri)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Attach file (PDF, docs…)") },
                        leadingIcon = { Icon(Icons.Outlined.AttachFile, null) },
                        onClick = {
                            attachMenu = false
                            attachAny.launch(arrayOf("*/*"))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Record meeting") },
                        leadingIcon = { Icon(Icons.Outlined.Mic, null) },
                        onClick = {
                            attachMenu = false
                            onRecord()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Choose from gallery") },
                        leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) },
                        onClick = {
                            attachMenu = false
                            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        },
                    )
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (pending.isEmpty()) "Message" else "Ask about the photo…") },
                maxLines = 6,
            )
            if (!busy && input.isBlank() && pending.isEmpty()) {
                IconButton(onClick = { listen(autoSend = false) }) { Icon(Icons.Outlined.Mic, "Speak") }
            }
            if (busy) {
                IconButton(onClick = { vm.stop() }) { Icon(Icons.Filled.Stop, "Stop") }
            } else {
                IconButton(
                    onClick = {
                        vm.send(input.trim())
                        input = ""
                    },
                    enabled = input.isNotBlank() || pending.isNotEmpty(),
                ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
            }
        }
    }
}

/** Thumbnail for a photo or video; tap to open it full screen. */
@Composable
fun MediaThumb(file: File, modifier: Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) { runCatching { Media.thumbnail(file) }.getOrNull() }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { runCatching { Media.open(context, file) } },
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (Media.isVideo(file.name)) Icon(Icons.Filled.PlayCircle, "Video", tint = Color.White, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun MessageBubble(m: MessageEntity, vm: ChatViewModel) {
    when (m.role) {
        "USER" -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val media = m.attachmentList()
            if (media.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    media.take(4).forEach { MediaThumb(vm.fileFor(it), Modifier.size(110.dp)) }
                }
            }
            if (m.text.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(max = 320.dp),
                ) {
                    SelectionContainer { Text(m.text, Modifier.padding(12.dp)) }
                }
            }
        }
        "ASSISTANT" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m.text.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(max = 340.dp),
                ) {
                    SelectionContainer { MarkdownText(m.text, Modifier.padding(12.dp)) }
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
