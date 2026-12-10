package com.asd.coworker.agent

import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.ChatMsg
import com.asd.coworker.ai.LlmProvider
import com.asd.coworker.ai.LlmRequest
import com.asd.coworker.ai.NanoProvider
import com.asd.coworker.settings.ApiStyle
import com.asd.coworker.settings.ProviderKind
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.asd.coworker.ai.Providers
import com.asd.coworker.ai.Role
import com.asd.coworker.ai.parseArgs
import com.asd.coworker.ai.toChatMsg
import com.asd.coworker.ai.toEntity
import com.asd.coworker.data.Project
import com.asd.coworker.data.RunLog
import com.asd.coworker.data.Schedule
import com.asd.coworker.settings.Job
import com.asd.coworker.settings.JobModel
import kotlinx.coroutines.CancellationException
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

data class AgentResult(val finalText: String, val toolCalls: Int, val tokensIn: Int, val tokensOut: Int)

/** The agent loop: call the model, run any tools it asks for, feed results back, repeat. */
class Agent(
    private val provider: LlmProvider,
    private val model: String,
    private val tools: List<AgentTool>,
    private val maxSteps: Int = 15,
) {
    suspend fun run(
        system: String,
        history: List<ChatMsg>,
        onMessage: suspend (ChatMsg) -> Unit,
    ): AgentResult {
        val convo = history.toMutableList()
        var tokensIn = 0
        var tokensOut = 0
        var toolCalls = 0
        var lastText = ""

        repeat(maxSteps) {
            val response = provider.complete(LlmRequest(model, system, convo, tools.map { it.spec }))
            tokensIn += response.inputTokens
            tokensOut += response.outputTokens

            val assistant = ChatMsg(Role.ASSISTANT, response.text, response.toolCalls)
            convo += assistant
            onMessage(assistant)
            if (response.text.isNotBlank()) lastText = response.text
            if (response.toolCalls.isEmpty()) return AgentResult(lastText, toolCalls, tokensIn, tokensOut)

            for (call in response.toolCalls) {
                toolCalls++
                val tool = tools.firstOrNull { it.spec.name == call.name }
                val output = try {
                    tool?.run(parseArgs(call.argumentsJson)) ?: "Error: unknown tool '${call.name}'"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Error: ${e.message ?: e.javaClass.simpleName}"
                }
                val result = ChatMsg(Role.TOOL, output.take(60_000), toolCallId = call.id, toolName = call.name)
                convo += result
                onMessage(result)
            }
        }
        return AgentResult(lastText.ifBlank { "Stopped after $maxSteps steps without a final answer." }, toolCalls, tokensIn, tokensOut)
    }
}

/** Builds agents from settings and runs them for chat and for scheduled tasks. */
class AgentRunner(private val app: CoworkerApp) {

    private fun isOnline(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    internal suspend fun agentFor(job: Job, projectId: Long): Pair<Agent, JobModel> {
        var jobModel = app.settings.jobModel(job)
        val onDevice = jobModel.provider.style == ApiStyle.ON_DEVICE
        if (onDevice && job == Job.SCHEDULED) {
            throw IllegalStateException(
                "Gemini Nano only runs while the app is open. Choose a cloud or home-server model for Scheduled tasks in Settings."
            )
        }
        // No signal in chat: fall back to the on-device model instead of failing.
        if (job == Job.CHAT && !onDevice && !isOnline()) {
            jobModel = JobModel(ProviderKind.GEMINI_NANO, NanoProvider.MODEL_ID)
        }
        // Phone tools need the app on screen, so only chat gets them.
        val tools = if (job == Job.CHAT) defaultTools(app, projectId) + phoneTools(app, projectId) + workflowTools(app, projectId) else defaultTools(app, projectId)
        if (jobModel.provider.style == ApiStyle.ON_DEVICE) {
            // Nano's window is small: give it the phone tools plus a couple of basics, not the full set.
            val nanoTools = tools.filter { it.spec.name !in setOf("append_file", "http_get", "list_files", "read_file", "create_workflow", "list_workflows") }
            return Agent(NanoProvider(), NanoProvider.MODEL_ID, nanoTools, maxSteps = 4) to jobModel
        }
        val provider = app.settings.provider(jobModel.provider)
        if (jobModel.provider.keyRequired && provider.apiKey.isBlank()) {
            throw IllegalStateException("No API key for ${jobModel.provider.label}. Add one in Settings.")
        }
        if (jobModel.model.isBlank()) throw IllegalStateException("No model chosen for ${job.label}. Pick one in Settings.")
        return Agent(Providers.create(provider), jobModel.model, tools) to jobModel
    }

    internal fun systemPrompt(project: Project, extra: String = ""): String = buildString {
        appendLine("You are A.S.D Coworker, an AI agent running on the user's Android phone.")
        appendLine("You are working inside the project \"${project.name}\". The project has its own folder of files;")
        appendLine("use the file tools to read, create and update them, and save anything worth keeping there.")
        appendLine("You can also act on the phone when the user asks: alarms, timers, calendar, opening apps and links,")
        appendLine("drafting texts and emails (the user sends them), directions, the torch, battery status, and creating")
        appendLine("scheduled tasks that run automatically. You can build reusable workflows (create_workflow) that the user")
        appendLine("runs from a home-screen widget button, and start saved ones (run_workflow).")
        appendLine("Or simply chat and help plan tasks when no action is needed.")
        appendLine("Current time: ${ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEE d MMM yyyy HH:mm VV"))}.")
        appendLine("Keep replies concise and easy to read on a phone screen.")
        if (project.instructions.isNotBlank()) {
            appendLine()
            appendLine("Project instructions from the user:")
            appendLine(project.instructions.trim())
        }
        if (extra.isNotBlank()) {
            appendLine()
            appendLine(extra)
        }
    }

    /** Keep the recent conversation, always starting at a user message so tool pairs stay intact. */
    private fun trimHistory(history: List<ChatMsg>, max: Int = 60): List<ChatMsg> {
        var trimmed = history.takeLast(max)
        while (trimmed.isNotEmpty() && trimmed.first().role != Role.USER) trimmed = trimmed.drop(1)
        return trimmed
    }

    suspend fun chat(projectId: Long, userText: String) {
        val project = app.db.projects().get(projectId) ?: throw IllegalStateException("Project not found")
        app.db.messages().insert(ChatMsg(Role.USER, userText).toEntity(projectId))
        val history = trimHistory(app.db.messages().list(projectId).map { it.toChatMsg() })
        val (agent, _) = agentFor(Job.CHAT, projectId)
        agent.run(systemPrompt(project), history) { message ->
            app.db.messages().insert(message.toEntity(projectId))
        }
    }

    suspend fun runSchedule(schedule: Schedule): RunLog {
        val started = System.currentTimeMillis()
        var modelLabel = ""
        val log = try {
            val project = app.db.projects().get(schedule.projectId)
                ?: throw IllegalStateException("The project for this task no longer exists")
            val (agent, jobModel) = agentFor(Job.SCHEDULED, project.id)
            modelLabel = "${jobModel.provider.label} · ${jobModel.model}"
            val result = agent.run(
                systemPrompt(
                    project,
                    "This is an unattended scheduled run of the task \"${schedule.name}\". Nobody is watching, so do not " +
                        "ask questions: make sensible assumptions and finish the job. End with a short result " +
                        "(2–4 sentences) suitable for a phone notification.",
                ),
                listOf(ChatMsg(Role.USER, schedule.prompt)),
            ) { }
            val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.UK).format(Date(started))
            val safeName = schedule.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-').ifBlank { "task" }
            app.files.write(
                project.id,
                "runs/${safeName}_$stamp.md",
                "# ${schedule.name}\n\n_${modelLabel} · ${stamp.replace('_', ' ')}_\n\n${result.finalText}\n",
            )
            RunLog(
                scheduleId = schedule.id, projectId = project.id, startedAt = started,
                finishedAt = System.currentTimeMillis(), ok = true, output = result.finalText.ifBlank { "(no output)" },
                model = modelLabel, toolCalls = result.toolCalls, tokensIn = result.tokensIn, tokensOut = result.tokensOut,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RunLog(
                scheduleId = schedule.id, projectId = schedule.projectId, startedAt = started,
                finishedAt = System.currentTimeMillis(), ok = false, output = e.message ?: e.toString(),
                model = modelLabel, toolCalls = 0, tokensIn = 0, tokensOut = 0,
            )
        }
        app.db.runs().insert(log)
        app.db.schedules().get(schedule.id)?.let {
            app.db.schedules().update(it.copy(lastRunAt = log.finishedAt, lastResult = log.output.take(500)))
        }
        return log
    }
}
