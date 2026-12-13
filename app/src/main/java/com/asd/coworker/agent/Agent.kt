package com.asd.coworker.agent

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.ChatMsg
import com.asd.coworker.ai.ImageData
import com.asd.coworker.ai.LlmProvider
import com.asd.coworker.ai.LlmRequest
import com.asd.coworker.ai.NanoProvider
import com.asd.coworker.ai.Providers
import com.asd.coworker.ai.Role
import com.asd.coworker.ai.ToolCall
import com.asd.coworker.ai.parseArgs
import com.asd.coworker.ai.toChatMsg
import com.asd.coworker.ai.toEntity
import com.asd.coworker.data.AgentProfile
import com.asd.coworker.data.Media
import com.asd.coworker.data.Project
import com.asd.coworker.data.RunLog
import com.asd.coworker.data.Schedule
import com.asd.coworker.data.Skill
import com.asd.coworker.data.UsageRecord
import com.asd.coworker.data.decodeIds
import com.asd.coworker.data.decodeMap
import com.asd.coworker.settings.ApiStyle
import com.asd.coworker.settings.Job
import com.asd.coworker.settings.JobModel
import com.asd.coworker.settings.ProviderKind
import com.asd.coworker.settings.ToolAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

data class AgentResult(val finalText: String, val toolCalls: Int, val tokensIn: Int, val tokensOut: Int)

/** Running token total for one agent setup; survives errors part-way through a run. */
class TokenCounter {
    @Volatile var tokensIn = 0
    @Volatile var tokensOut = 0
    fun add(inTokens: Int, outTokens: Int) {
        tokensIn += inTokens
        tokensOut += outTokens
    }
}

/** Asks the user whether a tool call may go ahead. */
typealias Approver = suspend (ToolCall) -> Boolean

/** The agent loop: call the model, run any tools it asks for, feed results back, repeat. */
class Agent(
    private val provider: LlmProvider,
    private val model: String,
    private val tools: List<AgentTool>,
    private val maxSteps: Int = 15,
    /** Tools that need the user's OK before each use. */
    private val askFirst: Set<String> = emptySet(),
    private val approve: Approver = { false },
    private val counter: TokenCounter = TokenCounter(),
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
            counter.add(response.inputTokens, response.outputTokens)

            val assistant = ChatMsg(Role.ASSISTANT, response.text, response.toolCalls)
            convo += assistant
            onMessage(assistant)
            if (response.text.isNotBlank()) lastText = response.text
            if (response.toolCalls.isEmpty()) return AgentResult(lastText, toolCalls, tokensIn, tokensOut)

            for (call in response.toolCalls) {
                toolCalls++
                val tool = tools.firstOrNull { it.spec.name == call.name }
                val output = try {
                    when {
                        tool == null -> "Error: '${call.name}' isn't available (it may be switched off in tool access)."
                        call.name in askFirst && !approve(call) -> "The user declined this action. Don't retry it unless they ask."
                        else -> tool.run(parseArgs(call.argumentsJson))
                    }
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

/** Everything needed to run one agent turn: the loop itself plus who it is and what it knows. */
class AgentSetup(
    val agent: Agent,
    val jobModel: JobModel,
    val profile: AgentProfile?,
    val skills: List<Skill>,
    val onDevice: Boolean,
    val counter: TokenCounter,
    /** Project knowledge, open tasks and meeting records, for the system prompt. */
    val context: String = "",
    /** Set when Auto chose the model: says which one actually answered. */
    val chain: ChainProvider? = null,
) {
    val usedModel: JobModel get() = chain?.used ?: jobModel
}

/** Builds agents from settings, agent profiles and skills, and runs them for chat and scheduled tasks. */
class AgentRunner(private val app: CoworkerApp) {
    val router = AutoRouter(app)

    /** Memory items loaded with the last agent setup, for the system prompt. */
    @Volatile private var memory: List<String> = emptyList()

    private fun isOnline(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** The model for a job: an agent's own model if it has one, else Settings; Nano when chat is offline. */
    /** A quick request: short, single line, no attachments, and no words that signal real work. */
    private fun isSimple(hint: String?): Boolean {
        val h = hint?.trim() ?: return false
        if (h.length > 160 || h.contains('\n')) return false
        val heavy = listOf("plan", "analys", "analyz", "write", "report", "review", "compare", "research", "code", "fit/gap",
            "meeting", "summar", "explain", "draft", "agenda", "workflow", "skill", "agent", "photo", "image", "monitor")
        return heavy.none { h.contains(it, ignoreCase = true) }
    }

    /** Monthly spend in £ so far, or null if no prices or budget are set. */
    private suspend fun overBudget(): Boolean {
        val budget = app.settings.budget() ?: return false
        val prices = app.settings.prices()
        if (prices.isEmpty()) return false
        val spent = app.db.usage().byModelSince(monthStartMillis()).sumOf { costGbp(prices, it.model, it.tokensIn, it.tokensOut) ?: 0.0 }
        return spent >= budget
    }

    private suspend fun resolveModel(job: Job, profile: AgentProfile?, hint: String? = null): JobModel {
        var jobModel = app.settings.jobModel(job)
        val agentProvider = ProviderKind.entries.firstOrNull { it.name == profile?.provider }
        val agentModel = profile?.model
        if (job == Job.CHAT && agentProvider != null && !agentModel.isNullOrBlank()) {
            jobModel = JobModel(agentProvider, agentModel)
        } else if (job == Job.CHAT) {
            // Smart choice: the quick model for simple requests, and always once the monthly budget is used up.
            app.settings.fastModel()?.let { fast -> if (isSimple(hint) || overBudget()) jobModel = fast }
        }
        val onDevice = jobModel.provider.style == ApiStyle.ON_DEVICE
        if ((onDevice || jobModel.provider.style == ApiStyle.LITERT) && job == Job.SCHEDULED && jobModel.provider.style == ApiStyle.ON_DEVICE) {
            throw IllegalStateException(
                "Gemini Nano only runs while the app is open (an Android rule). Choose a cloud or home-server model for Scheduled tasks in Settings."
            )
        }
        if (job == Job.CHAT && !onDevice && jobModel.provider.style != ApiStyle.LITERT && !isOnline()) {
            jobModel = offlineModel()
        }
        return jobModel
    }

    /** With no signal: Gemma 4 if it's downloaded (bigger window, better at tools), otherwise Gemini Nano. */
    fun offlineModel(): JobModel =
        com.asd.coworker.ai.GemmaModels.preferred(app)?.let { JobModel(ProviderKind.GEMMA_LOCAL, it.id) }
            ?: JobModel(ProviderKind.GEMINI_NANO, NanoProvider.MODEL_ID)

    private suspend fun providerFor(jobModel: JobModel, job: Job): LlmProvider {
        if (jobModel.provider.style == ApiStyle.ON_DEVICE) return NanoProvider()
        if (jobModel.provider.style == ApiStyle.LITERT) {
            val gemma = com.asd.coworker.ai.GemmaProvider()
            if (!com.asd.coworker.ai.GemmaModels.cloudWhenLowMemory(app)) return gemma
            // When Gemma 4 won't fit in memory, the job's default cloud model answers instead (if it has a key).
            val cloud = app.settings.provider(job.defaultProvider)
            if (job.defaultProvider.keyRequired && cloud.apiKey.isBlank()) return gemma
            return LowMemoryFallback(gemma, Providers.create(cloud), job.defaultModel, job.defaultProvider.label)
        }
        val settings = app.settings.provider(jobModel.provider)
        if (jobModel.provider.keyRequired && settings.apiKey.isBlank()) {
            throw IllegalStateException("No API key for ${jobModel.provider.label}. Add one in Settings.")
        }
        if (jobModel.model.isBlank()) throw IllegalStateException("No model chosen for ${job.label}. Pick one in Settings.")
        return Providers.create(settings)
    }

    internal suspend fun agentFor(
        job: Job,
        projectId: Long,
        approve: Approver = { false },
        hint: String? = null,
        asAgent: AgentProfile? = null,
        depth: Int = 0,
        hasImages: Boolean = false,
    ): AgentSetup {
        val project = app.db.projects().get(projectId)
        val profile = asAgent ?: project?.agentId?.let { app.db.agents().get(it) }
        val choice = if (job == Job.CHAT && asAgent == null) app.settings.chatChoice(projectId) else null
        val agentHasModel = !profile?.provider.isNullOrBlank() && !profile?.model.isNullOrBlank()
        var chain: ChainProvider? = null
        var jobModel: JobModel
        if (job == Job.CHAT && choice == null && !agentHasModel && app.settings.autoModels()) {
            // Auto: free first, stepping up only when the task needs it; falls through the list if one fails.
            val task = com.asd.coworker.ai.ModelCatalog.classify(hint, hasImages)
            val ranked = router.rank(task, isOnline())
            if (ranked.isNotEmpty()) {
                val first = ranked.first()
                chain = router.chain(ranked) { next, why ->
                    val m = ranked.firstOrNull { it.provider == next.provider && it.id == next.model }
                    ModelRoutes.set(projectId, RouteInfo(next, m?.name ?: next.model, task, "Stepped up: ${why.take(60)}"))
                }
                jobModel = JobModel(first.provider, first.id)
                ModelRoutes.set(projectId, RouteInfo(jobModel, first.name, task, router.reason(task, first)))
            } else jobModel = resolveModel(job, profile, if (hasImages) null else hint)
        } else if (choice != null) {
            jobModel = if (choice.provider.style != ApiStyle.ON_DEVICE && choice.provider.style != ApiStyle.LITERT && !isOnline()) offlineModel() else choice
            val name = com.asd.coworker.ai.ModelCatalog.find(jobModel.provider, jobModel.model)?.name ?: jobModel.model
            ModelRoutes.set(projectId, RouteInfo(jobModel, name, com.asd.coworker.ai.TaskKind.CHAT, "Chosen for this chat"))
        } else {
            jobModel = resolveModel(job, profile, if (hasImages) null else hint)
        }
        val onDevice = jobModel.provider.style == ApiStyle.ON_DEVICE
        val provider = chain ?: providerFor(jobModel, job)

        val skillIds = (decodeIds(project?.skillIds) + decodeIds(profile?.skillIds)).distinct()
        val skills = if (skillIds.isEmpty()) emptyList() else app.db.skills().byIds(skillIds)

        val counter = TokenCounter()
        val vision: suspend (List<ImageData>, String) -> String = { images, question ->
            provider.complete(
                LlmRequest(jobModel.model, "Look carefully at the images and answer.", listOf(ChatMsg(Role.USER, question, images = images)), emptyList())
            ).also { counter.add(it.inputTokens, it.outputTokens) }.text
        }

        // Phone, media, workflow and builder tools need the app on screen, so only chat gets them.
        val mcp = mcpTools(app)
        val mcpAsk = mcp.filter { it.server.askFirst }.map { it.tool.spec.name }.toSet()
        val candidates = if (job == Job.CHAT) {
            defaultTools(app, projectId) + phoneTools(app, projectId) + workflowTools(app, projectId) +
                builderTools(app, projectId) + mediaTools(app, projectId, vision) + memoryTools(app) +
                projectTools(app, projectId) + deviceTools(app, projectId) + webTools(app, projectId) + documentTools(app, projectId) +
                com.asd.coworker.work.screenTools(app) + (if (depth == 0) teamTools(projectId, approve) else emptyList()) + mcp.map { it.tool }
        } else defaultTools(app, projectId) + memoryTools(app) + projectTools(app, projectId) + mcp.map { it.tool }

        val global = app.settings.toolAccess()
        val agentAccess = decodeMap(profile?.toolAccess).mapNotNull { (k, v) -> ToolAccess.parse(v)?.let { k to it } }.toMap()
        fun access(name: String) = agentAccess[name] ?: global[name]
            ?: if (name in mcpAsk) ToolAccess.ASK else ToolAccess.default(name)
        memory = app.settings.memory()

        val tools = candidates.filter { access(it.spec.name) != ToolAccess.OFF } + skillTools(skills)
        val askFirst = tools.map { it.spec.name }.filter { it != "use_skill" && access(it) == ToolAccess.ASK }.toSet()

        val agent = Agent(
            provider = provider,
            model = if (onDevice) NanoProvider.MODEL_ID else jobModel.model,
            tools = tools,
            maxSteps = if (onDevice) 6 else 15,
            askFirst = askFirst,
            approve = approve,
            counter = counter,
        )
        val context = projectContext(app, projectId, if (onDevice) 1_500 else 8_000)
        return AgentSetup(agent, jobModel, profile, skills, onDevice, counter, context, chain)
    }

    /** Saves what a run used so the chat, project and Settings can show it. */
    internal suspend fun recordUsage(setup: AgentSetup, projectId: Long?, source: String, messageId: Long? = null) {
        app.db.usage().insert(
            UsageRecord(
                projectId = projectId,
                source = source,
                provider = setup.usedModel.provider.label,
                model = setup.usedModel.model,
                tokensIn = setup.counter.tokensIn,
                tokensOut = setup.counter.tokensOut,
                messageId = messageId,
            )
        )
        runCatching { checkBudget(app) }
    }

    internal fun systemPrompt(project: Project, setup: AgentSetup, extra: String = ""): String = buildString {
        val profile = setup.profile
        if (profile != null) {
            appendLine("You are \"${profile.name}\", an AI agent in the A.S.D Coworker app on the user's Android phone.")
            if (profile.instructions.isNotBlank()) {
                appendLine()
                appendLine(profile.instructions.trim())
                appendLine()
            }
        } else {
            appendLine("You are A.S.D Coworker, an AI agent running on the user's Android phone.")
        }
        if (project.kind == Project.KIND_CHAT) {
            appendLine("This is a standalone chat (not a project). It still has a private folder for files and photos;")
        } else {
            appendLine("You are working inside the project \"${project.name}\". It has its own folder of files;")
        }
        appendLine("use the file tools to read and save anything worth keeping. Photos and videos the user attaches are saved under media/.")
        if (!setup.onDevice) {
            appendLine("You can act on the phone when asked: alarms, timers, calendar, apps and links, drafting texts and emails")
            appendLine("(the user sends them), directions, torch, battery, scheduled tasks, workflows for the home-screen widget,")
            appendLine("looking at photos, calls (dialler), contacts, location, sensors, monitoring vibration/sound, listening,")
            appendLine("media control, volume, and creating agents and skills. Or simply chat and help plan when no action is needed.")
            appendLine("Some tools need the user's approval; if they decline, accept it and carry on.")
            appendLine("For bigger jobs you can work as a team: ask_agent / ask_agents hand parts to the user's other agents.")
            appendLine("You can also operate other apps with screen_read / screen_tap / screen_type when the user asks (read first, then act).")
        } else {
            appendLine("When the user attaches a photo, describe or answer about what you see in it.")
        }
        appendLine("Current time: ${ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEE d MMM yyyy HH:mm VV"))}.")
        appendLine("Keep replies concise and easy to read on a phone screen.")
        com.asd.coworker.data.BrandStore.forProject(app, project.id)?.let { appendLine(); appendLine(it.promptBlock()) }
        if (memory.isNotEmpty()) {
            appendLine()
            appendLine("What you know about the user (saved memory; use remember/forget to update it):")
            memory.forEach { appendLine("- $it") }
        }
        if (setup.skills.isNotEmpty()) {
            appendLine()
            appendLine("Skills you have (call use_skill with the name to load one before a task it covers):")
            setup.skills.forEach { appendLine("- ${it.name}: ${it.description}") }
        }
        if (setup.context.isNotBlank()) {
            appendLine()
            appendLine(setup.context.trim())
            appendLine("Use search_project to look back through this project's files, past chats and tasks before answering")
            appendLine("questions about its history. Add actions with add_task. Keep context.md updated with key decisions and facts.")
        }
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

    /** A single model call with no tools, used for AI drafting. Uses the chat model (Nano when offline). */
    suspend fun complete(system: String, user: String, source: String = "draft", projectId: Long? = null, maxTokens: Int = 4096): String {
        val profile = projectId?.let { id -> app.db.projects().get(id)?.agentId?.let { app.db.agents().get(it) } }
        val jobModel = resolveModel(Job.CHAT, profile)
        val provider = providerFor(jobModel, Job.CHAT)
        val response = provider.complete(LlmRequest(jobModel.model, system, listOf(ChatMsg(Role.USER, user)), emptyList(), maxTokens = maxTokens))
        app.db.usage().insert(
            UsageRecord(
                projectId = projectId, source = source, provider = jobModel.provider.label, model = jobModel.model,
                tokensIn = response.inputTokens, tokensOut = response.outputTokens,
            )
        )
        return response.text
    }

    /**
     * For jobs that need a capable model and exact output (JSON, structured docs): if chat would run on Gemini Nano,
     * use the best available cloud/Gemma/home model instead (stepping down the list if one fails).
     */
    suspend fun completeCapable(system: String, user: String, source: String, projectId: Long? = null, maxTokens: Int = 2_000): String {
        val profile = projectId?.let { id -> app.db.projects().get(id)?.agentId?.let { app.db.agents().get(it) } }
        val chosen = resolveModel(Job.CHAT, profile)
        if (chosen.provider.style != ApiStyle.ON_DEVICE) return complete(system, user, source, projectId, maxTokens)
        val ranked = router.rank(com.asd.coworker.ai.TaskKind.WRITING, isOnline()).filter { it.provider != ProviderKind.GEMINI_NANO }
        if (ranked.isEmpty()) return complete(system, user, source, projectId, maxTokens)
        val chain = router.chain(ranked) { _, _ -> }
        val response = chain.complete(LlmRequest(ranked.first().id, system, listOf(ChatMsg(Role.USER, user)), emptyList(), maxTokens = maxTokens))
        app.db.usage().insert(UsageRecord(projectId = projectId, source = source, provider = chain.used.provider.label, model = chain.used.model,
            tokensIn = response.inputTokens, tokensOut = response.outputTokens))
        return response.text
    }

    /** Runs another agent on a task inside this project and returns its answer (a "team" helper). */
    private suspend fun runHelper(projectId: Long, agentName: String, task: String, approve: Approver): String {
        val all = app.db.agents().all()
        val helper = all.firstOrNull { it.name.equals(agentName, true) } ?: all.firstOrNull { it.name.contains(agentName, true) }
            ?: return "No agent called \"$agentName\". Available: ${all.joinToString { it.name }.ifEmpty { "none yet (create some in Agents & skills)" }}"
        val project = app.db.projects().get(projectId) ?: return "Project not found"
        val setup = agentFor(Job.CHAT, projectId, approve, asAgent = helper, depth = 1)
        return try {
            val result = setup.agent.run(
                systemPrompt(project, setup, "Another agent has handed you this task as part of a team. Do it fully, then reply with your result only."),
                listOf(ChatMsg(Role.USER, task)),
            ) { }
            "${helper.name}: ${result.finalText}"
        } finally {
            withContext(NonCancellable) { recordUsage(setup, projectId, "team") }
        }
    }

    private fun teamTools(projectId: Long, approve: Approver): List<AgentTool> = listOf(
        tool(
            "ask_agent",
            "Hand a task to one of the user's other agents (e.g. a researcher, writer or reviewer) and get its result back.",
            schema("agent" to "Agent name", "task" to "What it should do, with all the context it needs", required = listOf("agent", "task")),
        ) { args -> runHelper(projectId, args.arg("agent"), args.arg("task"), approve) },
        tool(
            "ask_agents",
            "Run several agents at the same time on different tasks and collect all their results.",
            schema("tasks" to "One per line as: agent name | task", required = listOf("tasks")),
        ) { args ->
            val jobs = args.arg("tasks").lines().mapNotNull { line ->
                val parts = line.split('|', limit = 2)
                if (parts.size == 2 && parts[1].isNotBlank()) parts[0].trim() to parts[1].trim() else null
            }.take(5)
            if (jobs.isEmpty()) return@tool "Give tasks as lines of: agent name | task"
            kotlinx.coroutines.coroutineScope {
                jobs.map { (agent, task) -> async { runHelper(projectId, agent, task, approve) } }.map { it.await() }
            }.joinToString("\n\n---\n\n")
        },
    )

    /** Whether chat in this project would run on Gemini Nano (set, the agent's model, or offline). */
    suspend fun chatIsOnDevice(projectId: Long): Boolean {
        val profile = app.db.projects().get(projectId)?.agentId?.let { app.db.agents().get(it) }
        return resolveModel(Job.CHAT, profile).provider.style == ApiStyle.ON_DEVICE
    }

    /** Keep the recent conversation, always starting at a user message so tool pairs stay intact. */
    private fun trimHistory(history: List<ChatMsg>, max: Int = 60): List<ChatMsg> {
        var trimmed = history.takeLast(max)
        while (trimmed.isNotEmpty() && trimmed.first().role != Role.USER) trimmed = trimmed.drop(1)
        return trimmed
    }

    /** Loads images for the latest few messages with attachments; older ones are mentioned by path only. */
    private suspend fun withImages(projectId: Long, history: List<ChatMsg>): List<ChatMsg> = withContext(Dispatchers.IO) {
        val recent = history.withIndex().filter { it.value.attachments.isNotEmpty() }.takeLast(2).map { it.index }.toSet()
        history.mapIndexed { i, m ->
            if (m.attachments.isEmpty()) {
                m
            } else {
                val note = "\n[Attached: ${m.attachments.joinToString()}]"
                if (i !in recent) {
                    m.copy(text = m.text + note)
                } else {
                    val images = m.attachments.flatMap { path ->
                        runCatching { Media.forModel(app.files.resolve(projectId, path)) }.getOrElse { emptyList() }
                    }
                    m.copy(text = m.text + note, images = images)
                }
            }
        }
    }

    suspend fun chat(projectId: Long, userText: String, attachments: List<String> = emptyList(), approve: Approver = { false }) {
        val project = app.db.projects().get(projectId) ?: throw IllegalStateException("Project not found")
        app.db.messages().insert(ChatMsg(Role.USER, userText, attachments = attachments).toEntity(projectId))
        val hasImages = attachments.any { Regex("\\.(jpe?g|png|webp|heic|gif|mp4|mov|3gp|webm)$", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        val setup = agentFor(Job.CHAT, projectId, approve, hint = userText, hasImages = hasImages)
        val history = withImages(projectId, trimHistory(app.db.messages().list(projectId).map { it.toChatMsg() }))
        var lastMessageId: Long? = null
        try {
            setup.agent.run(systemPrompt(project, setup), history) { message ->
                lastMessageId = app.db.messages().insert(message.toEntity(projectId))
            }
        } finally {
            withContext(NonCancellable) { recordUsage(setup, projectId, "chat", lastMessageId) }
        }
    }

    suspend fun runSchedule(schedule: Schedule): RunLog {
        val started = System.currentTimeMillis()
        var modelLabel = ""
        val log = try {
            val project = app.db.projects().get(schedule.projectId)
                ?: throw IllegalStateException("The project for this task no longer exists")
            // Nobody is there to approve, so "Ask first" tools are declined automatically.
            val setup = agentFor(Job.SCHEDULED, project.id, approve = { false })
            modelLabel = "${setup.jobModel.provider.label} · ${setup.jobModel.model}"
            val result = try { setup.agent.run(
                systemPrompt(
                    project,
                    setup,
                    "This is an unattended scheduled run of the task \"${schedule.name}\". Nobody is watching, so do not " +
                        "ask questions: make sensible assumptions and finish the job. End with a short result " +
                        "(2–4 sentences) suitable for a phone notification.",
                ),
                listOf(ChatMsg(Role.USER, schedule.prompt)),
            ) { } } finally { withContext(NonCancellable) { recordUsage(setup, project.id, "scheduled") } }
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

/** Uses Gemma 4, but if the phone hasn't the memory for it, asks a cloud model instead and says so. */
class LowMemoryFallback(
    private val gemma: LlmProvider,
    private val cloud: LlmProvider,
    private val cloudModel: String,
    private val cloudLabel: String,
) : LlmProvider {
    override suspend fun complete(request: LlmRequest): com.asd.coworker.ai.LlmResponse =
        try {
            gemma.complete(request)
        } catch (e: com.asd.coworker.ai.GemmaLowMemoryException) {
            com.asd.coworker.ai.GemmaEngine.noteFallback(cloudLabel)
            val r = cloud.complete(request.copy(model = cloudModel))
            if (r.toolCalls.isEmpty() && r.text.isNotBlank()) r.copy(text = r.text + "\n\n_(The phone was low on memory for Gemma 4, so $cloudLabel answered.)_") else r
        }

    override suspend fun listModels(): List<String> = gemma.listModels()
}
