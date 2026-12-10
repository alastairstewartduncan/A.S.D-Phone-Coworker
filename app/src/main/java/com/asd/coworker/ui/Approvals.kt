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
        // If the user is in another app (e.g. the agent is operating it), ask with a notification too.
        val id = ApprovalBroker.register(req.answer)
        val app = ApprovalBroker.app
        if (app != null && !app.inForeground) ApprovalBroker.notify(app, id, call.name, details)
        return try {
            req.answer.await()
        } finally {
            _pending.value = null
            ApprovalBroker.done(id)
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

/** Lets "Ask first" approvals be answered from a notification (Allow / Deny buttons). */
object ApprovalBroker {
    var app: com.asd.coworker.CoworkerApp? = null
    private val pending = java.util.concurrent.ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val nextId = java.util.concurrent.atomic.AtomicInteger(5000)

    fun register(d: CompletableDeferred<Boolean>): Int = nextId.incrementAndGet().also { pending[it] = d }

    fun done(id: Int) {
        pending.remove(id)
        app?.let { androidx.core.app.NotificationManagerCompat.from(it).cancel(id) }
    }

    fun answer(id: Int, allow: Boolean) {
        pending.remove(id)?.complete(allow)
        app?.let { androidx.core.app.NotificationManagerCompat.from(it).cancel(id) }
    }

    fun notify(context: android.content.Context, id: Int, tool: String, details: String) {
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("approvals", "Approvals", android.app.NotificationManager.IMPORTANCE_HIGH))
        fun action(allow: Boolean) = android.app.PendingIntent.getBroadcast(
            context, id * 2 + if (allow) 1 else 0,
            android.content.Intent(context, ApprovalReceiver::class.java).putExtra("id", id).putExtra("allow", allow),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = androidx.core.app.NotificationCompat.Builder(context, "approvals")
            .setSmallIcon(com.asd.coworker.R.drawable.ic_stat_agent)
            .setContentTitle("Allow ${tool.replace('_', ' ')}?")
            .setContentText(details.lineSequence().firstOrNull().orEmpty())
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(details))
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .addAction(0, "Allow", action(true))
            .addAction(0, "Deny", action(false))
            .setAutoCancel(true)
            .build()
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).notify(id, n) }
    }
}

class ApprovalReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
        ApprovalBroker.answer(intent.getIntExtra("id", -1), intent.getBooleanExtra("allow", false))
    }
}
