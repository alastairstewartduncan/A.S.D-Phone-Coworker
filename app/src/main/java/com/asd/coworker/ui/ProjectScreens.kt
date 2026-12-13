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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.ui.focus.focusRequester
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
fun ProjectScreen(
    projectId: Long,
    onBack: () -> Unit,
    onRecord: () -> Unit,
    onMonitor: () -> Unit = {},
    onCaptions: () -> Unit = {},
    startVoice: Boolean = false,
    startAction: String = "",
) {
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
    var pickModel by remember { mutableStateOf(false) }
    var pickBrand by remember { mutableStateOf(false) }
    if (pickBrand) ProjectBrandDialog(projectId, onDismiss = { pickBrand = false }, onManage = { pickBrand = false; app.openRoute.value = "brands" })
    var editing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val speaking by vm.speakReplies.collectAsState()
    val tasks by vm.tasks.collectAsState(initial = emptyList())
    var savingTemplate by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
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
                        ModelChip(projectId, Modifier.padding(top = 2.dp), forceOpen = pickModel, onClosed = { pickModel = false })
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
                                text = { Text("Brand…") },
                                onClick = { menuOpen = false; pickBrand = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Switch model…") },
                                leadingIcon = { Icon(Icons.Filled.AutoAwesome, null) },
                                onClick = { menuOpen = false; pickModel = true },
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
                            DropdownMenuItem(
                                text = { Text("Share ${noun}") },
                                leadingIcon = { Icon(Icons.Outlined.Share, null) },
                                onClick = { menuOpen = false; vm.shareProject() },
                            )
                            DropdownMenuItem(
                                text = { Text("Save as template") },
                                leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) },
                                onClick = { menuOpen = false; savingTemplate = true },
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
                val openTasks = tasks.count { it.status == com.asd.coworker.data.TaskItem.STATUS_OPEN }
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Chat") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(if (openTasks > 0) "Tasks ($openTasks)" else "Tasks") })
                    Tab(selected = tab == 2, onClick = { tab = 2; vm.refreshFiles() }, text = { Text("Files") })
                }
            }
            when {
                tab == 0 || isChat -> ChatPane(vm, messages, busy, error, pending, onRecord, onMonitor, onCaptions, startVoice, startAction, modifier = Modifier.weight(1f))
                tab == 1 -> TasksPane(vm, tasks, Modifier.weight(1f))
                else -> FilesPane(vm, Modifier.weight(1f))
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
    if (savingTemplate) {
        SaveTemplateDialog(
            projectName = project?.name.orEmpty(),
            onSave = { title, description, emoji ->
                savingTemplate = false
                scope.launch {
                    val msg = vm.saveAsTemplate(title, description, emoji)
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { savingTemplate = false },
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
    onMonitor: () -> Unit,
    onCaptions: () -> Unit,
    startVoice: Boolean,
    startAction: String,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val inputFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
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
    val liveCamera = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data ?: return@rememberLauncherForActivityResult
        data.getStringExtra(CameraActivity.RESULT_TEXT)?.let { input = (input + "\n" + it).trim() + "\n" }
        data.getStringExtra(CameraActivity.RESULT_PATH)?.let { vm.addPendingPath(it) }
    }
    val attachAny = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.attachFiles(uris)
    }
    var attachMenu by remember { mutableStateOf(false) }
    var capturing by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val usageList by vm.usage.collectAsState(initial = emptyList())
    val starters by vm.starters.collectAsState()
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
    // The app declares the CAMERA permission (for the live camera), so Android requires it to be granted
    // before the system camera can be opened; ask first, then open it.
    fun openCamera(video: Boolean) {
        try {
            val (path, uri) = vm.newCapture(video)
            capturing = path
            if (video) takeVideo.launch(uri) else takePhoto.launch(uri)
        } catch (e: Exception) {
            capturing = null
            android.widget.Toast.makeText(context, "Couldn't open the camera: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    var wantVideo by remember { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera(wantVideo)
        else android.widget.Toast.makeText(context, "Camera permission is needed to take photos.", android.widget.Toast.LENGTH_LONG).show()
    }
    fun withCamera(video: Boolean) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) openCamera(video)
        else { wantVideo = video; cameraPermission.launch(android.Manifest.permission.CAMERA) }
    }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        if (uris.isNotEmpty()) vm.addFromGallery(uris)
    }
    // The home-screen widget opens a new chat straight into the camera or the keyboard.
    var actionDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startAction) {
        if (actionDone || startAction.isBlank()) return@LaunchedEffect
        actionDone = true
        when (startAction) {
            "photo" -> withCamera(false)
            "type" -> {
                kotlinx.coroutines.delay(300) // let the screen lay out first
                runCatching { inputFocus.requestFocus(); keyboard?.show() }
            }
        }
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
                    Column(
                        Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AgentAvatar(64.dp)
                        Text("How can I help?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Chat, plan, or ask me to act on your phone. Tap the camera for photos, files or a meeting.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        val suggestions = starters.ifEmpty {
                            listOf(
                                "What's on my calendar this week?",
                                "Set an alarm for 6:30",
                                "Make a skill for writing meeting minutes",
                                "Build me a morning briefing workflow",
                            )
                        }
                        suggestions.forEachIndexed { i, sText ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .clickable { vm.send(sText) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(10.dp).background(Brand.gradient(i), CircleShape))
                                Spacer(Modifier.width(10.dp))
                                Text(sText, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        AgentAvatar()
                        Spacer(Modifier.width(10.dp))
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
                            Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { TypingDots() }
                        }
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
                            withCamera(false)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Record video") },
                        leadingIcon = { Icon(Icons.Outlined.Videocam, null) },
                        onClick = {
                            attachMenu = false
                            withCamera(true)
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
                        text = { Text("Live camera (barcodes, text)") },
                        leadingIcon = { Icon(Icons.Outlined.QrCodeScanner, null) },
                        onClick = {
                            attachMenu = false
                            liveCamera.launch(Intent(context, CameraActivity::class.java).putExtra(CameraActivity.EXTRA_PROJECT, vm.projectIdValue))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Live captions & translation") },
                        leadingIcon = { Icon(Icons.Outlined.ClosedCaption, null) },
                        onClick = {
                            attachMenu = false
                            onCaptions()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Monitor device (sensors)") },
                        leadingIcon = { Icon(Icons.Outlined.Sensors, null) },
                        onClick = {
                            attachMenu = false
                            onMonitor()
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
                modifier = Modifier.weight(1f).focusRequester(inputFocus),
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
                Box(
                    Modifier
                        .widthIn(max = 320.dp)
                        .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                        .background(Brand.cool),
                ) {
                    SelectionContainer { Text(m.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = Color.White) }
                }
            }
        }
        "ASSISTANT" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m.text.isNotBlank()) {
                Row(verticalAlignment = Alignment.Top) {
                    AgentAvatar()
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(6.dp, 20.dp, 20.dp, 20.dp),
                        modifier = Modifier.widthIn(max = 330.dp),
                    ) {
                        SelectionContainer { MarkdownText(m.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                    }
                }
            }
            m.toolCalls().forEach { call ->
                AssistChip(
                    modifier = Modifier.padding(start = 38.dp),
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
        FileDialog(vm, name, text, onDismiss = { viewing = null; vm.refreshFiles() }, onReopen = { t -> viewing = name to t })
    }
}

/** View a file with share, export (PDF/Word), version history (undo) and delete. */
@Composable
private fun FileDialog(vm: ChatViewModel, path: String, text: String, onDismiss: () -> Unit, onReopen: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    val isMarkdown = path.endsWith(".md") || path.endsWith(".txt")
    val versions = remember(path, showHistory) { vm.versions(path) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(path, style = MaterialTheme.typography.titleSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { vm.shareFile(path) }) { Text("Share") }
                    if (isMarkdown) {
                        OutlinedButton(onClick = { scope.launch { status = vm.exportFile(path, "pdf") } }) { Text("PDF") }
                        OutlinedButton(onClick = { scope.launch { status = vm.exportFile(path, "docx") } }) { Text("Word") }
                        OutlinedButton(onClick = { scope.launch { status = vm.exportFile(path, "html") } }) { Text("Web") }
                    }
                    if (versions.isNotEmpty()) OutlinedButton(onClick = { showHistory = !showHistory }) { Text("History (${versions.size})") }
                    TextButton(onClick = { vm.deleteFile(path); onDismiss() }) { Text("Delete") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                if (showHistory) {
                    Text("Earlier versions (restoring keeps the current one, so it can be undone)", style = MaterialTheme.typography.labelMedium)
                    versions.forEach { (at, _) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(java.text.SimpleDateFormat("EEE d MMM HH:mm:ss", java.util.Locale.UK).format(java.util.Date(at)), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                scope.launch {
                                    vm.restore(path, at)
                                    onReopen(vm.readFile(path))
                                    showHistory = false
                                    status = "Restored"
                                }
                            }) { Text("Restore") }
                        }
                    }
                }
                if (Media.isImage(path) || Media.isVideo(path) || Media.isPdf(path)) {
                    MediaThumb(vm.fileFor(path), Modifier.fillMaxWidth().height(220.dp))
                } else if (isMarkdown) {
                    SelectionContainer { MarkdownText(text) }
                } else {
                    SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}


@Composable
private fun TasksPane(vm: ChatViewModel, tasks: List<com.asd.coworker.data.TaskItem>, modifier: Modifier) {
    var title by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf("") }
    var due by remember { mutableStateOf("") }
    var showDone by remember { mutableStateOf(false) }
    val open = tasks.filter { it.status == com.asd.coworker.data.TaskItem.STATUS_OPEN }
    val done = tasks.filter { it.status == com.asd.coworker.data.TaskItem.STATUS_DONE }
    val today = java.time.LocalDate.now().toString()
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("New task") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(owner, { owner = it }, label = { Text("Owner") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(due, { due = it }, label = { Text("Due yyyy-mm-dd") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    TextButton(
                        onClick = { vm.addTask(title, owner, due); title = ""; owner = ""; due = "" },
                        enabled = title.isNotBlank(),
                        modifier = Modifier.align(Alignment.End),
                    ) { Text("Add") }
                }
            }
        }
        if (open.isEmpty()) {
            item {
                Text(
                    "No open tasks. Meetings and chat add them automatically (\"add a task to…\").",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
        items(open, key = { it.id }) { t -> TaskRow(t, overdue = t.due.isNotBlank() && t.due < today, onToggle = { vm.toggleTask(t) }, onDelete = { vm.deleteTask(t) }) }
        if (done.isNotEmpty()) {
            item {
                TextButton(onClick = { showDone = !showDone }) { Text(if (showDone) "Hide done (${done.size})" else "Show done (${done.size})") }
            }
            if (showDone) items(done, key = { it.id }) { t -> TaskRow(t, overdue = false, onToggle = { vm.toggleTask(t) }, onDelete = { vm.deleteTask(t) }) }
        }
    }
}

@Composable
private fun TaskRow(t: com.asd.coworker.data.TaskItem, overdue: Boolean, onToggle: () -> Unit, onDelete: () -> Unit) {
    val done = t.status == com.asd.coworker.data.TaskItem.STATUS_DONE
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = done, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Text(
                    t.title,
                    style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                    color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                )
                val meta = listOfNotNull(
                    t.owner.ifBlank { null }?.let { "👤 $it" },
                    t.due.ifBlank { null }?.let { (if (overdue) "⚠️ " else "📅 ") + it },
                    t.source.ifBlank { null },
                )
                if (meta.isNotEmpty()) {
                    Text(
                        meta.joinToString("  ·  "),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Delete task", tint = MaterialTheme.colorScheme.outline) }
        }
    }
}
