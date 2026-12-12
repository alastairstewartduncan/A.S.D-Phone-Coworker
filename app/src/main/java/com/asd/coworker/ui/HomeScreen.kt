package com.asd.coworker.ui

import com.asd.coworker.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.data.Project
import com.asd.coworker.data.UsageTotal
import com.asd.coworker.templates.BuiltInTemplates
import com.asd.coworker.templates.Template
import java.time.LocalTime

/** The home dashboard: hero, quick actions, templates, recent chats and projects. */
@Composable
fun ProjectsScreen(
    onOpen: (Long) -> Unit,
    onSettings: () -> Unit,
    onSchedules: () -> Unit,
    onWorkflows: () -> Unit,
    onAgents: () -> Unit,
    onNewChat: () -> Unit,
    onTemplates: () -> Unit,
    onVoiceChat: () -> Unit,
    onRecordMeeting: (Long?) -> Unit,
    vm: ProjectsViewModel = viewModel(),
    templatesVm: TemplatesViewModel = viewModel(),
) {
    val projects by vm.projects.collectAsState(initial = emptyList())
    val agents by vm.agents.collectAsState(initial = emptyList())
    val skills by vm.skills.collectAsState(initial = emptyList())
    val workflows by vm.workflows.collectAsState(initial = emptyList())
    val usageByProject by vm.usageByProject.collectAsState(initial = emptyList())
    val month by vm.usageMonth.collectAsState(initial = UsageTotal(0, 0, 0))
    val custom by templatesVm.custom.collectAsState()
    var showNew by remember { mutableStateOf(false) }
    var showAllChats by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf<Template?>(null) }
    var pickMeeting by remember { mutableStateOf(false) }

    val chats = projects.filter { it.kind == Project.KIND_CHAT }
    val realProjects = projects.filter { it.kind != Project.KIND_CHAT }
    val templates = custom + BuiltInTemplates.all

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Hero(
                    chats = chats.size,
                    projects = realProjects.size,
                    workflows = workflows.size,
                    tokens = month.tokensIn + month.tokensOut,
                    onAsk = onNewChat,
                    onVoice = onVoiceChat,
                    onSettings = onSettings,
                )
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTile("New chat", Icons.Outlined.ChatBubbleOutline, Brand.gradient(0), Modifier.weight(1f), onNewChat)
                        ActionTile("Record meeting", Icons.Outlined.GraphicEq, Brand.gradient(6), Modifier.weight(1f), { pickMeeting = true })
                        ActionTile("Templates", Icons.Outlined.AutoAwesome, Brand.gradient(1), Modifier.weight(1f), onTemplates)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTile("Workflows", Icons.Outlined.AccountTree, Brand.gradient(2), Modifier.weight(1f), onWorkflows, "${workflows.size}")
                        ActionTile("Agents & skills", Icons.Outlined.SmartToy, Brand.gradient(3), Modifier.weight(1f), onAgents, "${agents.size + skills.size}")
                        ActionTile("Schedules", Icons.Outlined.Schedule, Brand.gradient(4), Modifier.weight(1f), onSchedules)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        ActionTile("Hands-free", Icons.Outlined.RecordVoiceOver, Brand.gradient(5), Modifier.weight(1f), { ctx.app.openRoute.value = "voice" })
                        ActionTile("Brands", Icons.Outlined.Palette, Brand.gradient(7), Modifier.weight(1f), { ctx.app.openRoute.value = "brands" })
                        ActionTile("Research", Icons.Outlined.TravelExplore, Brand.gradient(8), Modifier.weight(1f), {
                            ctx.app.openRoute.value = "research"
                        })
                    }
                }
            }
            item { SectionHeader("Start from a template", "See all", onTemplates) }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(templates.take(8), key = { _, t -> t.id }) { i, t ->
                        TemplateCard(t, templates.indexOf(t), Modifier.width(190.dp).height(200.dp)) { template = t }
                    }
                }
            }
            item { SectionHeader("Chats", "+ New", onNewChat) }
            if (chats.isEmpty()) {
                item { EmptyHint("Quick chats live here. Tap New chat, the mic, or the Quick Settings tile.") }
            }
            items(chats.take(if (showAllChats) chats.size else 4), key = { it.id }) { chat ->
                ListRow(
                    title = chat.name,
                    subtitle = usageByProject.firstOrNull { it.projectId == chat.id }?.let { usageLine(it.tokensIn, it.tokensOut) }
                        ?: agents.firstOrNull { it.id == chat.agentId }?.name,
                    brush = Brand.gradientFor(chat.name),
                    icon = Icons.Outlined.ChatBubbleOutline,
                    onClick = { onOpen(chat.id) },
                )
            }
            if (chats.size > 4) {
                item {
                    TextButton(onClick = { showAllChats = !showAllChats }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(if (showAllChats) "Show fewer" else "Show all ${chats.size} chats")
                    }
                }
            }
            item { SectionHeader("Projects", "+ New", { showNew = true }) }
            if (realProjects.isEmpty()) {
                item { EmptyHint("Projects keep a chat, files, an agent, skills and workflows together. Try a template above.") }
            }
            items(realProjects, key = { it.id }) { p ->
                val agentName = agents.firstOrNull { it.id == p.agentId }?.name
                val u = usageByProject.firstOrNull { it.projectId == p.id }
                ListRow(
                    title = p.name,
                    subtitle = listOfNotNull(
                        agentName,
                        workflows.count { it.projectId == p.id }.takeIf { it > 0 }?.let { "$it workflows" },
                        u?.let { "${fmtTokens(it.tokensIn + it.tokensOut)} tokens" },
                    ).joinToString(" · ").ifEmpty { p.instructions.take(60) },
                    brush = Brand.gradientFor(p.name + "p"),
                    initial = p.name.firstOrNull()?.uppercase() ?: "P",
                    onClick = { onOpen(p.id) },
                )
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
    if (pickMeeting) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pickMeeting = false },
            title = { Text("Which project is this meeting for?") },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "The assistant uses the project's history, tasks and skills, and files the notes and tasks there.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    realProjects.forEachIndexed { i, p ->
                        ListRow(p.name, null, Brand.gradientFor(p.name + "p"), { pickMeeting = false; onRecordMeeting(p.id) }, initial = p.name.take(1).uppercase())
                    }
                    ListRow("Quick meeting (new chat)", null, Brand.gradient(6), { pickMeeting = false; onRecordMeeting(null) }, icon = Icons.Outlined.GraphicEq)
                }
            },
            confirmButton = { TextButton(onClick = { pickMeeting = false }) { Text("Cancel") } },
        )
    }
    template?.let { t ->
        TemplateDialog(t, templatesVm, onDismiss = { template = null }, onOpened = { template = null; onOpen(it) }, onDeleted = { template = null })
    }
}

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

@Composable
private fun Hero(
    chats: Int,
    projects: Int,
    workflows: Int,
    tokens: Long,
    onAsk: () -> Unit,
    onVoice: () -> Unit,
    onSettings: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
            .background(Brand.hero)
            .statusBarsPadding()
            .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 22.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(Brand.Navy),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(com.asd.coworker.R.drawable.ic_launcher_foreground), "A.S.D Coworker",
                        modifier = Modifier.requiredSize(80.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("A.S.D COWORKER", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium, letterSpacing = 2.sp)
                    Text(greeting(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 28.sp)
                }
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings", tint = Color.White) }
            }
            UpdatePill(onOpen = onSettings)
            Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color.White)
                        .clickable(onClick = onAsk)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.AutoAwesome, null, tint = Brand.Violet, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Ask anything…", color = Color(0xFF4A5A70), style = MaterialTheme.typography.bodyLarge)
                }
                Spacer(Modifier.width(10.dp))
                val pulse by animateFloatAsState(1f, tween(400), label = "mic")
                Box(
                    Modifier
                        .size(52.dp)
                        .scale(pulse)
                        .clip(CircleShape)
                        .background(Brand.Navy)
                        .clickable(onClick = onVoice),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Mic, "Talk", tint = Brand.Mint) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(end = 8.dp)) {
                Stat("$chats", "chats", Modifier.weight(1f))
                Stat("$projects", "projects", Modifier.weight(1f))
                Stat("$workflows", "workflows", Modifier.weight(1f))
                Stat(fmtTokens(tokens), "tokens/mo", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.18f))
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        Text(label, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ActionTile(label: String, icon: ImageVector, brush: Brush, modifier: Modifier, onClick: () -> Unit, badge: String? = null) {
    Surface(
        modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                GradientIcon(icon, brush, 40.dp, 20.dp)
                Spacer(Modifier.weight(1f))
                if (badge != null && badge != "0") {
                    Text(badge, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String, onAction: () -> Unit) {
    Row(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        TextButton(onClick = onAction) {
            Text(action)
            if (action == "See all") Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(16.dp))
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
}

@Composable
private fun ListRow(
    title: String,
    subtitle: String?,
    brush: Brush,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    initial: String? = null,
) {
    Surface(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                GradientIcon(icon, brush, 42.dp, 20.dp)
            } else {
                Box(Modifier.size(42.dp).background(brush, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Text(initial ?: "", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
        }
    }
}

