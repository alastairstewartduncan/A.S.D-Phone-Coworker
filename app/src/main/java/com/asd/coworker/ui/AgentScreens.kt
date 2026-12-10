@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.app.Application
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.CoworkerApp
import com.asd.coworker.agent.AgentDraft
import com.asd.coworker.agent.Drafting
import com.asd.coworker.agent.SkillDraft
import com.asd.coworker.agent.allToolSpecs
import com.asd.coworker.ai.ToolSpec
import com.asd.coworker.data.AgentProfile
import com.asd.coworker.data.Skill
import com.asd.coworker.data.decodeIds
import com.asd.coworker.data.decodeMap
import com.asd.coworker.data.encodeIds
import com.asd.coworker.data.encodeMap
import com.asd.coworker.settings.ProviderKind
import com.asd.coworker.settings.ToolAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AgentsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CoworkerApp
    val agents = app.db.agents().observeAll()
    val skills = app.db.skills().observeAll()
    val toolSpecs: List<ToolSpec> = allToolSpecs(app)

    suspend fun agent(id: Long) = app.db.agents().get(id)
    suspend fun skill(id: Long) = app.db.skills().get(id)

    fun saveAgent(agent: AgentProfile) {
        viewModelScope.launch { if (agent.id == 0L) app.db.agents().insert(agent) else app.db.agents().update(agent) }
    }

    fun deleteAgent(agent: AgentProfile) {
        viewModelScope.launch {
            app.db.agents().detachFromProjects(agent.id)
            app.db.agents().delete(agent.id)
        }
    }

    fun saveSkill(skill: Skill) {
        viewModelScope.launch { if (skill.id == 0L) app.db.skills().insert(skill) else app.db.skills().update(skill) }
    }

    fun addLibraryAgent(agent: com.asd.coworker.templates.LibraryAgent) {
        viewModelScope.launch { com.asd.coworker.templates.Library.addAgent(app, agent) }
    }

    fun addLibrarySkill(spec: com.asd.coworker.templates.SkillSpec) {
        viewModelScope.launch { com.asd.coworker.templates.Library.addSkill(app, spec) }
    }

    fun deleteSkill(skill: Skill) {
        viewModelScope.launch { app.db.skills().delete(skill.id) }
    }

    suspend fun draftAgent(idea: String): Result<AgentDraft> = runDraft { Drafting.agent(app, idea) }
    suspend fun draftSkill(idea: String): Result<SkillDraft> = runDraft { Drafting.skill(app, idea) }

    private suspend fun <T> runDraft(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun readText(uri: android.net.Uri): Pair<String, String> = withContext(Dispatchers.IO) {
        val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "skill"
        val text = app.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        name.substringBeforeLast('.') to text
    }
}

@Composable
fun AgentsScreen(
    onBack: () -> Unit,
    onEditAgent: (Long) -> Unit,
    onEditSkill: (Long) -> Unit,
    vm: AgentsViewModel = viewModel(),
) {
    val agents by vm.agents.collectAsState(initial = emptyList())
    val skills by vm.skills.collectAsState(initial = emptyList())
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var deleteAgent by remember { mutableStateOf<AgentProfile?>(null) }
    var deleteSkill by remember { mutableStateOf<Skill?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Agents & skills") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (tab == 1) onEditSkill(0L) else onEditAgent(0L) },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (tab == 1) "New skill" else "New agent") },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Agents") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Skills") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Library") })
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (tab == 0) {
                    item {
                        Text(
                            "An agent is a reusable assistant with its own instructions, model, skills and tool permissions. " +
                                "Pick one for a project from the project menu. Tip: tap New agent → Draft with AI.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(agents, key = { it.id }) { a ->
                        ListCard(
                            title = a.name,
                            subtitle = listOfNotNull(
                                a.description.ifBlank { null },
                                a.model?.takeIf { it.isNotBlank() },
                                decodeIds(a.skillIds).size.takeIf { it > 0 }?.let { "$it skills" },
                            ).joinToString(" · "),
                            onEdit = { onEditAgent(a.id) },
                            onDelete = { deleteAgent = a },
                        )
                    }
                } else if (tab == 2) {
                    item {
                        Text(
                            "Ready-made agents and skills. Add one to get your own copy, then edit it however you like.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item { Text("Agents", style = MaterialTheme.typography.titleMedium) }
                    items(com.asd.coworker.templates.Library.agents, key = { "la_" + it.spec.name }) { la ->
                        val added = agents.any { it.name.equals(la.spec.name, true) }
                        LibraryRow(
                            emoji = la.emoji,
                            title = la.spec.name,
                            subtitle = la.spec.description + if (la.skills.isNotEmpty()) " · skills: ${la.skills.joinToString()}" else "",
                            added = added,
                            onAdd = { vm.addLibraryAgent(la) },
                        )
                    }
                    item { Text("Skills", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                    items(com.asd.coworker.templates.Library.skills, key = { "ls_" + it.name }) { sk ->
                        LibraryRow(
                            emoji = "📘",
                            title = sk.name,
                            subtitle = sk.description,
                            added = skills.any { it.name.equals(sk.name, true) },
                            onAdd = { vm.addLibrarySkill(sk) },
                        )
                    }
                } else {
                    item {
                        Text(
                            "A skill is a set of instructions for one kind of task. Agents see its description and load the " +
                                "full text only when needed. Import SKILL.md files or draft with AI.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(skills, key = { it.id }) { sk ->
                        ListCard(sk.name, sk.description, onEdit = { onEditSkill(sk.id) }, onDelete = { deleteSkill = sk })
                    }
                }
            }
        }
    }

    deleteAgent?.let { a ->
        ConfirmDialog("Delete agent?", "\"${a.name}\" will be removed. Projects using it go back to the default assistant.", "Delete",
            onConfirm = { vm.deleteAgent(a); deleteAgent = null }, onDismiss = { deleteAgent = null })
    }
    deleteSkill?.let { sk ->
        ConfirmDialog("Delete skill?", "\"${sk.name}\" will be removed from every agent and project.", "Delete",
            onConfirm = { vm.deleteSkill(sk); deleteSkill = null }, onDismiss = { deleteSkill = null })
    }
}

@Composable
private fun ListCard(title: String, subtitle: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    ElevatedCard(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Edit") }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Delete") }
        }
    }
}

/** Asks for a one-line idea, then lets the AI write the draft. */
@Composable
private fun DraftDialog(what: String, onDismiss: () -> Unit, onDraft: suspend (String) -> String?) {
    var idea by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Draft $what with AI") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    idea, { idea = it },
                    label = { Text("Describe it") },
                    placeholder = {
                        Text(if (what == "an agent") "e.g. A scout leader assistant that plans weekly meetings and badge activities" else "e.g. Write meeting minutes from a transcript with actions and owners")
                    },
                    minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth(),
                )
                if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Writing…")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = idea.isNotBlank() && !busy, onClick = {
                scope.launch {
                    busy = true
                    error = onDraft(idea.trim())
                    busy = false
                }
            }) { Text("Draft") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
fun AgentEditScreen(agentId: Long, onBack: () -> Unit, vm: AgentsViewModel = viewModel()) {
    val initial by produceState<AgentProfile?>(null, agentId) {
        value = if (agentId == 0L) AgentProfile(name = "") else vm.agent(agentId)
    }
    val skills by vm.skills.collectAsState(initial = emptyList())
    val agent = initial ?: return
    key(agent.id) { AgentEditor(agent, skills, vm, onBack) }
}

@Composable
private fun AgentEditor(initial: AgentProfile, skills: List<Skill>, vm: AgentsViewModel, onBack: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var description by remember { mutableStateOf(initial.description) }
    var instructions by remember { mutableStateOf(initial.instructions) }
    var provider by remember { mutableStateOf(ProviderKind.entries.firstOrNull { it.name == initial.provider }) }
    var model by remember { mutableStateOf(initial.model.orEmpty()) }
    val skillIds = remember { mutableStateListOf<Long>().apply { addAll(decodeIds(initial.skillIds)) } }
    val access = remember {
        mutableStateMapOf<String, ToolAccess>().apply {
            decodeMap(initial.toolAccess).forEach { (k, v) -> ToolAccess.parse(v)?.let { put(k, it) } }
        }
    }
    var providerMenu by remember { mutableStateOf(false) }
    var drafting by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (initial.id == 0L) "New agent" else "Edit agent") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(enabled = name.isNotBlank(), onClick = {
                        vm.saveAgent(
                            initial.copy(
                                name = name.trim(),
                                description = description.trim(),
                                instructions = instructions.trim(),
                                provider = provider?.name,
                                model = if (provider == null) null else model.trim(),
                                skillIds = encodeIds(skillIds.toList()),
                                toolAccess = encodeMap(access.mapValues { it.value.name }),
                            )
                        )
                        onBack()
                    }) { Text("Save") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                FilledTonalButton(onClick = { drafting = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Draft with AI")
                }
            }
            item { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(description, { description = it }, label = { Text("What it's for (one line)") }, modifier = Modifier.fillMaxWidth()) }
            item {
                OutlinedTextField(
                    instructions, { instructions = it },
                    label = { Text("Instructions") },
                    placeholder = { Text("Role, tone, how it should work, what to save…") },
                    minLines = 6, maxLines = 20, modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Text("Model", style = MaterialTheme.typography.titleSmall)
                Box {
                    OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(provider?.label ?: "Use the app's Chat model", modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                        DropdownMenuItem(text = { Text("Use the app's Chat model") }, onClick = { provider = null; providerMenu = false })
                        ProviderKind.entries.forEach { kind ->
                            DropdownMenuItem(text = { Text(kind.label) }, onClick = {
                                provider = kind
                                if (kind == ProviderKind.GEMINI_NANO) model = "gemini-nano"
                                providerMenu = false
                            })
                        }
                    }
                }
                if (provider != null) {
                    OutlinedTextField(
                        model, { model = it },
                        label = { Text("Model id") },
                        placeholder = { Text("e.g. claude-sonnet-5-5") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
            item {
                Text("Skills", style = MaterialTheme.typography.titleSmall)
                if (skills.isEmpty()) Text("No skills yet. Create some on the Skills tab.", style = MaterialTheme.typography.bodySmall)
                skills.forEach { sk ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sk.id in skillIds, onCheckedChange = { if (it) skillIds.add(sk.id) else skillIds.remove(sk.id) })
                        Column {
                            Text(sk.name)
                            if (sk.description.isNotBlank()) Text(sk.description, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            item {
                Text("Tool access for this agent", style = MaterialTheme.typography.titleSmall)
                Text(
                    "\"App setting\" follows Settings → Tool access.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(vm.toolSpecs, key = { "t_" + it.name }) { spec ->
                ToolAccessRow(
                    name = spec.name,
                    description = spec.description,
                    current = access[spec.name],
                    options = listOf<Pair<ToolAccess?, String>>(null to "App setting") + ToolAccess.entries.map { it to it.label },
                    onChange = { value -> if (value == null) access.remove(spec.name) else access.put(spec.name, value) },
                )
            }
        }
    }

    if (drafting) {
        DraftDialog("an agent", onDismiss = { drafting = false }) { idea ->
            vm.draftAgent(idea).fold(
                onSuccess = { d ->
                    if (d.name.isNotBlank()) name = d.name
                    if (d.description.isNotBlank()) description = d.description
                    if (d.instructions.isNotBlank()) instructions = d.instructions
                    d.access.forEach { (tool, level) -> if (vm.toolSpecs.any { it.name == tool }) access.put(tool, level) }
                    drafting = false
                    null
                },
                onFailure = { it.message ?: "Couldn't draft" },
            )
        }
    }
}

@Composable
fun SkillEditScreen(skillId: Long, onBack: () -> Unit, vm: AgentsViewModel = viewModel()) {
    val initial by produceState<Skill?>(null, skillId) {
        value = if (skillId == 0L) Skill(name = "") else vm.skill(skillId)
    }
    val skill = initial ?: return
    key(skill.id) { SkillEditor(skill, vm, onBack) }
}

@Composable
private fun SkillEditor(initial: Skill, vm: AgentsViewModel, onBack: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var description by remember { mutableStateOf(initial.description) }
    var content by remember { mutableStateOf(initial.content) }
    var drafting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val (fileName, text) = vm.readText(uri)
            val parsed = Drafting.parseSkillMd(text, fileName)
            name = parsed.name
            description = parsed.description
            content = parsed.content
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (initial.id == 0L) "New skill" else "Edit skill") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(enabled = name.isNotBlank() && content.isNotBlank(), onClick = {
                        vm.saveSkill(initial.copy(name = name.trim(), description = description.trim(), content = content))
                        onBack()
                    }) { Text("Save") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { drafting = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Draft with AI")
                    }
                    OutlinedButton(onClick = { importer.launch(arrayOf("text/*", "application/octet-stream")) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.UploadFile, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Import .md")
                    }
                }
            }
            item { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item {
                OutlinedTextField(
                    description, { description = it },
                    label = { Text("When to use it") },
                    placeholder = { Text("e.g. Use when the user asks for meeting minutes") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                OutlinedTextField(
                    content, { content = it },
                    label = { Text("Instructions (Markdown)") },
                    minLines = 12, maxLines = 40, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (drafting) {
        DraftDialog("a skill", onDismiss = { drafting = false }) { idea ->
            vm.draftSkill(idea).fold(
                onSuccess = { d ->
                    if (d.name.isNotBlank()) name = d.name
                    if (d.description.isNotBlank()) description = d.description
                    if (d.content.isNotBlank()) content = d.content
                    drafting = false
                    null
                },
                onFailure = { it.message ?: "Couldn't draft" },
            )
        }
    }
}

@Composable
private fun LibraryRow(emoji: String, title: String, subtitle: String, added: Boolean, onAdd: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(emoji, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (added) Text("Added ✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            else FilledTonalButton(onClick = onAdd) { Text("Add") }
        }
    }
}
