@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.CoworkerApp
import com.asd.coworker.agent.WorkflowStep
import com.asd.coworker.agent.decodeSteps
import com.asd.coworker.agent.encodeSteps
import com.asd.coworker.agent.stepTitle
import com.asd.coworker.agent.workflowActionSpecs
import com.asd.coworker.ai.ToolSpec
import com.asd.coworker.data.Project
import com.asd.coworker.data.Workflow
import com.asd.coworker.widget.WorkflowWidget
import com.asd.coworker.data.Trigger
import com.asd.coworker.work.TriggerManager
import androidx.compose.material.icons.outlined.Bolt
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

class WorkflowsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CoworkerApp
    val workflows = app.db.workflows().observeAll()
    val projects = app.db.projects().observeAll()
    val actionSpecs: List<ToolSpec> = workflowActionSpecs(app)

    suspend fun get(id: Long): Workflow? = app.db.workflows().get(id)

    fun save(workflow: Workflow) {
        viewModelScope.launch {
            if (workflow.id == 0L) app.db.workflows().insert(workflow) else app.db.workflows().update(workflow)
            WorkflowWidget.refresh(app)
        }
    }

    fun delete(workflow: Workflow) {
        viewModelScope.launch {
            app.db.triggers().forWorkflow(workflow.id).forEach { app.db.triggers().delete(it.id) }
            app.db.workflows().delete(workflow.id)
            WorkflowWidget.refresh(app)
            TriggerManager.sync(app)
        }
    }

    val triggers = app.db.triggers().observeAll()

    fun saveTrigger(trigger: Trigger) {
        viewModelScope.launch {
            if (trigger.id == 0L) app.db.triggers().insert(trigger) else app.db.triggers().update(trigger)
            TriggerManager.sync(app)
        }
    }

    fun deleteTrigger(trigger: Trigger) {
        viewModelScope.launch {
            app.db.triggers().delete(trigger.id)
            androidx.work.WorkManager.getInstance(app).cancelUniqueWork("trigger_${trigger.id}")
            TriggerManager.sync(app)
        }
    }
}

@Composable
fun WorkflowsScreen(onBack: () -> Unit, onEdit: (Long) -> Unit, vm: WorkflowsViewModel = viewModel()) {
    val context = LocalContext.current
    val workflows by vm.workflows.collectAsState(initial = emptyList())
    val projects by vm.projects.collectAsState(initial = emptyList())
    var deleting by remember { mutableStateOf<Workflow?>(null) }
    var triggering by remember { mutableStateOf<Workflow?>(null) }
    val allTriggers by vm.triggers.collectAsState(initial = emptyList())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Workflows") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            if (projects.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { onEdit(0L) },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("New workflow") },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    if (projects.isEmpty()) "Create a project first. Workflows run inside a project."
                    else "Chain AI steps and phone actions into one tap. Add the A.S.D Coworker widget to your home screen " +
                        "(long-press the home screen → Widgets) to get a button for each workflow. You can also ask in chat: " +
                        "\"make a workflow that…\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(workflows, key = { it.id }) { wf ->
                val steps = remember(wf.stepsJson) { decodeSteps(wf.stepsJson) }
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(wf.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${steps.size} steps · ${projects.firstOrNull { it.id == wf.projectId }?.name ?: "?"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("Widget", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(end = 6.dp))
                            Switch(checked = wf.onWidget, onCheckedChange = { vm.save(wf.copy(onWidget = it)) })
                        }
                        steps.take(4).forEachIndexed { i, s ->
                            Text(
                                "${i + 1}. ${stepTitle(s)}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (steps.size > 4) Text("…", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            IconButton(onClick = { context.startActivity(RunWorkflowActivity.intent(context, wf.id)) }) {
                                Icon(Icons.Outlined.PlayArrow, "Run")
                            }
                            val count = allTriggers.count { it.workflowId == wf.id && it.enabled }
                            TextButton(onClick = { triggering = wf }) {
                                Icon(Icons.Outlined.Bolt, null)
                                Text(if (count > 0) " $count" else " Triggers")
                            }
                            IconButton(onClick = { onEdit(wf.id) }) { Icon(Icons.Outlined.Edit, "Edit") }
                            IconButton(onClick = { deleting = wf }) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    }
                }
            }
        }
    }

    triggering?.let { wf -> TriggersDialog(wf, vm, onDismiss = { triggering = null }) }
    deleting?.let { wf ->
        ConfirmDialog("Delete workflow?", "\"${wf.name}\" and its widget button will be removed.", "Delete",
            onConfirm = { vm.delete(wf); deleting = null }, onDismiss = { deleting = null })
    }
}

@Composable
fun WorkflowEditScreen(workflowId: Long, onBack: () -> Unit, vm: WorkflowsViewModel = viewModel()) {
    val projects by vm.projects.collectAsState(initial = emptyList())
    val initial by produceState<Workflow?>(initialValue = null, workflowId, projects.isEmpty()) {
        value = if (workflowId == 0L) {
            projects.firstOrNull()?.let { Workflow(projectId = it.id, name = "", stepsJson = "[]") }
        } else vm.get(workflowId)
    }
    val wf = initial
    if (wf == null) {
        Scaffold(topBar = {
            TopAppBar(
                title = { Text("Workflow") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        }) { padding -> Box(Modifier.padding(padding).fillMaxSize()) }
        return
    }
    key(wf.id) {
        WorkflowEditor(wf, projects, vm.actionSpecs, onBack = onBack, onSave = { vm.save(it); onBack() })
    }
}

@Composable
private fun WorkflowEditor(
    initial: Workflow,
    projects: List<Project>,
    specs: List<ToolSpec>,
    onBack: () -> Unit,
    onSave: (Workflow) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var projectId by remember { mutableStateOf(initial.projectId) }
    var onWidget by remember { mutableStateOf(initial.onWidget) }
    val steps = remember { mutableStateListOf<WorkflowStep>().apply { addAll(decodeSteps(initial.stepsJson)) } }
    var projectMenu by remember { mutableStateOf(false) }
    val valid = name.isNotBlank() && steps.isNotEmpty() &&
        steps.all { if (it.type == WorkflowStep.TYPE_AI) it.prompt.isNotBlank() else it.tool.isNotBlank() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (initial.id == 0L) "New workflow" else "Edit workflow") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(
                        enabled = valid,
                        onClick = {
                            onSave(initial.copy(name = name.trim(), projectId = projectId, onWidget = onWidget, stepsJson = encodeSteps(steps.toList())))
                        },
                    ) { Text("Save") }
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
                OutlinedTextField(name, { name = it }, label = { Text("Workflow name (button label)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item {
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
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show on home-screen widget", Modifier.weight(1f))
                    Switch(checked = onWidget, onCheckedChange = { onWidget = it })
                }
                Text(
                    "Each step gets the previous step's result. In any text you can use {{previous}}, {{date}}, {{time}} and {{day}}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            itemsIndexed(steps) { index, step ->
                StepEditor(
                    index = index,
                    step = step,
                    specs = specs,
                    canMoveUp = index > 0,
                    canMoveDown = index < steps.lastIndex,
                    onChange = { steps[index] = it },
                    onMoveUp = { steps.add(index - 1, steps.removeAt(index)) },
                    onMoveDown = { steps.add(index + 1, steps.removeAt(index)) },
                    onDelete = { steps.removeAt(index) },
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { steps.add(WorkflowStep(WorkflowStep.TYPE_AI)) }) { Text("+ AI step") }
                    OutlinedButton(onClick = {
                        steps.add(WorkflowStep(WorkflowStep.TYPE_ACTION, tool = specs.firstOrNull()?.name.orEmpty()))
                    }) { Text("+ Phone action") }
                }
            }
        }
    }
}

private fun JsonObject.properties(): List<Pair<String, String>> =
    (this["properties"] as? JsonObject)?.map { (name, value) ->
        name to ((value as? JsonObject)?.get("description") as? JsonPrimitive)?.contentOrNull.orEmpty()
    }.orEmpty()

private fun JsonObject.required(): Set<String> =
    (this["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()

@Composable
private fun StepEditor(
    index: Int,
    step: WorkflowStep,
    specs: List<ToolSpec>,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onChange: (WorkflowStep) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    var toolMenu by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Step ${index + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onMoveUp, enabled = canMoveUp) { Icon(Icons.Outlined.ArrowUpward, "Move up") }
                IconButton(onClick = onMoveDown, enabled = canMoveDown) { Icon(Icons.Outlined.ArrowDownward, "Move down") }
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Remove step") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = step.type == WorkflowStep.TYPE_AI,
                    onClick = { onChange(step.copy(type = WorkflowStep.TYPE_AI)) },
                    label = { Text("Ask AI") },
                )
                FilterChip(
                    selected = step.type == WorkflowStep.TYPE_ACTION,
                    onClick = {
                        onChange(step.copy(type = WorkflowStep.TYPE_ACTION, tool = step.tool.ifBlank { specs.firstOrNull()?.name.orEmpty() }))
                    },
                    label = { Text("Phone action") },
                )
            }
            if (step.type == WorkflowStep.TYPE_AI) {
                OutlinedTextField(
                    value = step.prompt,
                    onValueChange = { onChange(step.copy(prompt = it)) },
                    label = { Text("Instruction") },
                    placeholder = { Text("e.g. Check my calendar for today and write a short plan to today.md") },
                    minLines = 2,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val spec = specs.firstOrNull { it.name == step.tool }
                Box {
                    OutlinedButton(onClick = { toolMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(step.tool.replace('_', ' ').ifBlank { "Choose action" }, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = toolMenu, onDismissRequest = { toolMenu = false }, modifier = Modifier.heightIn(max = 400.dp)) {
                        specs.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(s.name.replace('_', ' ')) },
                                onClick = { onChange(step.copy(tool = s.name, args = emptyMap())); toolMenu = false },
                            )
                        }
                    }
                }
                if (spec != null) {
                    Text(spec.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val required = spec.schema.required()
                    spec.schema.properties().forEach { (param, description) ->
                        OutlinedTextField(
                            value = step.args[param].orEmpty(),
                            onValueChange = { onChange(step.copy(args = step.args + (param to it))) },
                            label = { Text(param + if (param in required) "" else " (optional)") },
                            supportingText = { if (description.isNotBlank()) Text(description) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = step.continueOnError, onCheckedChange = { onChange(step.copy(continueOnError = it)) })
                Text("Carry on if this step fails", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
