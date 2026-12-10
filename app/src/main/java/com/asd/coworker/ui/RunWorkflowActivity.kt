@file:OptIn(ExperimentalMaterial3Api::class)

package com.asd.coworker.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.CoworkerApp
import com.asd.coworker.CoworkerTheme
import com.asd.coworker.agent.StepState
import com.asd.coworker.agent.StepStatus
import com.asd.coworker.agent.WorkflowRunner
import com.asd.coworker.app
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Runs one workflow on screen (so phone actions are allowed). Opened from the widget, the app or chat. */
class RunWorkflowActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        val input = intent.getStringExtra(EXTRA_INPUT).orEmpty()
        setContent {
            CoworkerTheme {
                RunWorkflowScreen(id, input, onClose = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_ID = "workflowId"
        const val EXTRA_INPUT = "input"
        fun intent(context: Context, workflowId: Long): Intent =
            Intent(context, RunWorkflowActivity::class.java).putExtra(EXTRA_ID, workflowId)
    }
}

class RunWorkflowViewModel(private val app: CoworkerApp, private val workflowId: Long, private val input: String) : ViewModel() {
    private val _title = MutableStateFlow("Workflow")
    val title: StateFlow<String> = _title.asStateFlow()
    private val _steps = MutableStateFlow<List<StepState>>(emptyList())
    val steps: StateFlow<List<StepState>> = _steps.asStateFlow()
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()
    val approvals = Approvals()
    private val _running = MutableStateFlow(true)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val wf = app.db.workflows().get(workflowId) ?: run {
                    _status.value = "This workflow no longer exists."
                    return@launch
                }
                _title.value = wf.name
                if (wf.stepsJson == "[]") {
                    _status.value = "This workflow has no steps yet."
                    return@launch
                }
                val ok = WorkflowRunner(app).run(wf, approvals::request, input) { _steps.value = it }
                _status.value = if (ok) "Done" else "Finished with errors"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _status.value = "Stopped: ${e.message}"
            } finally {
                _running.value = false
            }
        }
    }
}

@Composable
private fun RunWorkflowScreen(workflowId: Long, input: String, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val vm: RunWorkflowViewModel = viewModel(key = "run_$workflowId") { RunWorkflowViewModel(app, workflowId, input) }
    val title by vm.title.collectAsState()
    val steps by vm.steps.collectAsState()
    val status by vm.status.collectAsState()
    val running by vm.running.collectAsState()
    val pending by vm.approvals.pending.collectAsState()
    pending?.let { ApprovalDialog(it, onAnswer = { ok -> vm.approvals.answer(ok) }) }

    Scaffold(topBar = { TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(steps, key = { it.index }) { StepRow(it) }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Running…", Modifier.weight(1f))
                    OutlinedButton(onClick = onClose) { Text("Stop") }
                } else {
                    Text(status.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Button(onClick = onClose) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun StepRow(step: StepState) {
    var expanded by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
        Row(Modifier.padding(14.dp)) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                when (step.status) {
                    StepStatus.RUNNING -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    StepStatus.DONE -> Icon(Icons.Outlined.CheckCircle, "Done", tint = MaterialTheme.colorScheme.primary)
                    StepStatus.FAILED -> Icon(Icons.Outlined.ErrorOutline, "Failed", tint = MaterialTheme.colorScheme.error)
                    StepStatus.SKIPPED -> Icon(Icons.Outlined.RemoveCircleOutline, "Skipped", tint = MaterialTheme.colorScheme.outline)
                    StepStatus.PENDING -> Icon(Icons.Outlined.RadioButtonUnchecked, "Waiting", tint = MaterialTheme.colorScheme.outline)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("${step.index + 1}. ${step.title}", style = MaterialTheme.typography.titleSmall)
                if (step.output.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            step.output,
                            maxLines = if (expanded) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (step.status == StepStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
