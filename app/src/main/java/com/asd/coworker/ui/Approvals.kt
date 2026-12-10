package com.asd.coworker.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.asd.coworker.ai.ToolCall
import com.asd.coworker.ai.parseArgs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonPrimitive

class ApprovalRequest(val tool: String, val details: String, val answer: CompletableDeferred<Boolean>)

/** Bridges "Ask first" tool calls to a dialog: the agent waits until the user taps Allow or Deny. */
class Approvals {
    private val _pending = MutableStateFlow<ApprovalRequest?>(null)
    val pending: StateFlow<ApprovalRequest?> = _pending.asStateFlow()

    suspend fun request(call: ToolCall): Boolean {
        val details = parseArgs(call.argumentsJson).entries.joinToString("\n") { (k, v) ->
            val value = (v as? JsonPrimitive)?.content ?: v.toString()
            "$k: ${value.take(300)}"
        }
        val req = ApprovalRequest(call.name, details, CompletableDeferred())
        _pending.value = req
        return try {
            req.answer.await()
        } finally {
            _pending.value = null
        }
    }

    fun answer(allow: Boolean) {
        _pending.value?.answer?.complete(allow)
    }
}

@Composable
fun ApprovalDialog(request: ApprovalRequest, onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text("Allow ${request.tool.replace('_', ' ')}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The agent wants to use this tool. It's set to \"Ask first\" in tool access.", style = MaterialTheme.typography.bodySmall)
                if (request.details.isNotBlank()) Text(request.details, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Deny") } },
    )
}
