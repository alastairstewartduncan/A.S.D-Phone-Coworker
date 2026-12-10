@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.CoworkerApp
import com.asd.coworker.data.Project
import com.asd.coworker.templates.BuiltInTemplates
import com.asd.coworker.templates.Template
import com.asd.coworker.templates.TemplateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class TemplatesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CoworkerApp
    private val _custom = MutableStateFlow<List<Template>>(emptyList())
    val custom: StateFlow<List<Template>> = _custom.asStateFlow()
    val projects = app.db.projects().observeAll()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { _custom.value = TemplateStore.custom(app) }
    }

    fun delete(t: Template) {
        viewModelScope.launch {
            TemplateStore.deleteCustom(app, t.id)
            refresh()
        }
    }

    suspend fun import(uri: android.net.Uri): Pair<String, Long?> = try {
        com.asd.coworker.data.Bundles.import(app, uri).also { refresh() }
    } catch (e: Exception) {
        ("Import failed: ${e.message}") to null
    }

    fun shareTemplate(t: Template) {
        viewModelScope.launch { runCatching { com.asd.coworker.data.Exporter.share(app, com.asd.coworker.data.Bundles.exportTemplate(app, t)) } }
    }

    /** Returns the new project/chat id, or throws. */
    suspend fun use(t: Template, asChat: Boolean, into: Long?, tailor: String): Long {
        val tailored = if (tailor.isNotBlank()) TemplateStore.tailor(app, t, tailor) else null
        return TemplateStore.install(app, t, asChat, into, tailored)
    }
}

/** A colourful card for a template, used in the gallery and the home carousel. */
@Composable
fun TemplateCard(t: Template, index: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Brand.gradient(index))
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(t.emoji, fontSize = 34.sp)
            Text(t.title, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text(
                t.description,
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(t.summary(), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun TemplatesScreen(onBack: () -> Unit, onOpened: (Long) -> Unit, vm: TemplatesViewModel = viewModel()) {
    val custom by vm.custom.collectAsState()
    var category by remember { mutableStateOf("All") }
    var selected by remember { mutableStateOf<Template?>(null) }
    val all = custom + BuiltInTemplates.all
    val categories = listOf("All") + all.map { it.category }.distinct()
    val shown = if (category == "All") all else all.filter { it.category == category }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val (msg, id) = vm.import(uri)
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
            id?.let(onOpened)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Templates") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { TextButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Import") } },
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(2) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Start from a ready-made setup. You get your own copy of the agent, skills and workflows to change " +
                            "however you like, and you can save any project as a new template from its menu.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { c -> FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) }) }
                    }
                }
            }
            items(shown, key = { it.id }) { t ->
                TemplateCard(t, all.indexOf(t), Modifier.fillMaxWidth().height(210.dp)) { selected = t }
            }
        }
    }

    selected?.let { t ->
        TemplateDialog(
            t, vm,
            onDismiss = { selected = null },
            onOpened = { selected = null; onOpened(it) },
            onDeleted = { selected = null },
        )
    }
}

@Composable
fun TemplateDialog(
    t: Template,
    vm: TemplatesViewModel,
    onDismiss: () -> Unit,
    onOpened: (Long) -> Unit,
    onDeleted: () -> Unit = {},
) {
    val projects by vm.projects.collectAsState(initial = emptyList())
    var tailor by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickProject by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun use(asChat: Boolean, into: Long?) {
        scope.launch {
            busy = true
            error = null
            try {
                onOpened(vm.use(t, asChat, into, tailor))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("${t.emoji}  ${t.title}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t.description, style = MaterialTheme.typography.bodyMedium)
                t.agent?.let {
                    Text("Agent", style = MaterialTheme.typography.labelLarge)
                    Text("${it.name}: ${it.description}", style = MaterialTheme.typography.bodySmall)
                }
                if (t.skills.isNotEmpty()) {
                    Text("Skills", style = MaterialTheme.typography.labelLarge)
                    t.skills.forEach { Text("• ${it.name}: ${it.description}", style = MaterialTheme.typography.bodySmall) }
                }
                if (t.workflows.isNotEmpty()) {
                    Text("Workflows (widget buttons)", style = MaterialTheme.typography.labelLarge)
                    t.workflows.forEach { Text("• ${it.name} (${it.steps.size} steps)", style = MaterialTheme.typography.bodySmall) }
                }
                if (t.starters.isNotEmpty()) {
                    Text("Try asking", style = MaterialTheme.typography.labelLarge)
                    t.starters.forEach { Text("“$it”", style = MaterialTheme.typography.bodySmall) }
                }
                if (t.agent != null) {
                    OutlinedTextField(
                        tailor, { tailor = it },
                        label = { Text("Tailor it with AI (optional)") },
                        placeholder = { Text("e.g. I work in retail, keep it brief, use UK dates") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (busy) Row {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(if (tailor.isNotBlank()) "Tailoring and setting up…" else "Setting up…")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (pickProject) {
                    Text("Add to which project?", style = MaterialTheme.typography.labelLarge)
                    projects.filter { it.kind == Project.KIND_PROJECT }.forEach { p ->
                        TextButton(onClick = { pickProject = false; use(false, p.id) }) { Text(p.name) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { use(false, null) }, enabled = !busy) { Text("New project") }
                    OutlinedButton(onClick = { use(true, null) }, enabled = !busy) { Text("New chat") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { pickProject = !pickProject }, enabled = !busy) { Text("Add to a project…") }
                    TextButton(onClick = { vm.shareTemplate(t) }) { Text("Share") }
                    if (t.custom) TextButton(onClick = { vm.delete(t); onDeleted() }) { Text("Delete") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Close") } },
    )
}

/** "Save as template" from a project's menu: captures its agent, skills, workflows and starters. */
@Composable
fun SaveTemplateDialog(projectName: String, onSave: (String, String, String) -> Unit, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(projectName) }
    var emoji by remember { mutableStateOf("⭐") }
    var description by remember { mutableStateOf("") }
    val emojis = listOf("⭐", "🚀", "🧠", "📋", "💼", "🛠️", "📈", "🎯", "🧪", "🌱")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save as template") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Saves this project's agent, skills, workflows and instructions so you can start new projects from it.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(description, { description = it }, label = { Text("What it's for") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    emojis.forEach { e -> FilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e) }) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title, description, emoji) }, enabled = title.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
