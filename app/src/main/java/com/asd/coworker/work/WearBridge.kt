package com.asd.coworker.work

import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.asd.coworker.app
import com.asd.coworker.data.Project
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Answers the Pixel Watch app: questions go to a "Watch" chat, workflows can be listed and started, and today's nudge read. */
class WearBridge : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        val text = String(event.data)
        val node = event.sourceNodeId
        scope.launch {
            val app = applicationContext.app
            val reply: Pair<String, String> = try {
                when (event.path) {
                    "/ask" -> {
                        val chat = app.db.projects().all().firstOrNull { it.kind == Project.KIND_CHAT && it.name == "Watch" }?.id
                            ?: app.db.projects().insert(Project(name = "Watch", kind = Project.KIND_CHAT))
                        app.runner.chat(chat, "$text\n\n(Asked from my watch: reply in 1-3 short sentences.)")
                        "/reply" to (app.db.messages().list(chat).lastOrNull { it.role == "ASSISTANT" && it.text.isNotBlank() }?.text ?: "Done.")
                    }
                    "/workflows" -> "/workflows" to app.db.workflows().all().joinToString("\n") { it.name }.ifEmpty { "" }
                    "/run" -> {
                        val wf = app.db.workflows().all().firstOrNull { it.name == text }
                        if (wf == null) "/reply" to "Workflow not found."
                        else {
                            WorkManager.getInstance(app).enqueue(
                                OneTimeWorkRequestBuilder<WorkflowWorker>().setInputData(workDataOf("workflowId" to wf.id)).build()
                            )
                            "/reply" to "Started ${wf.name}. You'll get a notification when it's done."
                        }
                    }
                    "/nudge" -> "/reply" to (app.settings.lastNudge() ?: "No nudge yet today. Turn on Daily nudges in the phone's Settings.")
                    else -> return@launch
                }
            } catch (e: Exception) {
                "/reply" to "Sorry: ${e.message}"
            }
            runCatching { Wearable.getMessageClient(applicationContext).sendMessage(node, reply.first, reply.second.take(4000).toByteArray()).await() }
        }
    }
}
