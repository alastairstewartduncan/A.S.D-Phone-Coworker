package com.asd.coworker.agent

import android.content.Intent
import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.ChatMsg
import com.asd.coworker.ai.Role
import com.asd.coworker.ai.ToolSpec
import com.asd.coworker.data.RunLog
import com.asd.coworker.data.Workflow
import com.asd.coworker.settings.Job
import com.asd.coworker.ui.RunWorkflowActivity
import com.asd.coworker.widget.WorkflowWidget
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

@Serializable
data class WorkflowStep(
    val type: String = TYPE_AI,
    /** AI steps: the instruction. */
    val prompt: String = "",
    /** Action steps: the tool to call and its arguments. */
    val tool: String = "",
    val args: Map<String, String> = emptyMap(),
    val continueOnError: Boolean = false,
) {
    companion object {
        const val TYPE_AI = "ai"
        const val TYPE_ACTION = "action"
    }
}

private val stepsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
private val stepsSerializer = ListSerializer(WorkflowStep.serializer())

fun decodeSteps(json: String): List<WorkflowStep> =
    runCatching { stepsJson.decodeFromString(stepsSerializer, json) }.getOrElse { emptyList() }

fun encodeSteps(steps: List<WorkflowStep>): String = stepsJson.encodeToString(stepsSerializer, steps)

fun stepTitle(step: WorkflowStep): String = when (step.type) {
    WorkflowStep.TYPE_ACTION -> {
        val detail = step.args.values.firstOrNull { it.isNotBlank() }?.let { " · ${it.take(30)}" }.orEmpty()
        step.tool.replace('_', ' ').replaceFirstChar { it.uppercase() } + detail
    }
    else -> "AI: " + step.prompt.lineSequence().firstOrNull().orEmpty().take(50)
}

/** Every tool a workflow action step can use (phone tools need the app on screen, which the run screen gives). */
fun workflowActionSpecs(app: CoworkerApp): List<ToolSpec> =
    (defaultTools(app, 0) + phoneTools(app, 0)).map { it.spec }

enum class StepStatus { PENDING, RUNNING, DONE, FAILED, SKIPPED }

data class StepState(val index: Int, val title: String, val status: StepStatus, val output: String = "")

/** Placeholders usable in prompts and action arguments. */
private fun fill(text: String, previous: String): String = text
    .replace("{{previous}}", previous)
    .replace("{{date}}", LocalDate.now().toString())
    .replace("{{time}}", LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
    .replace("{{day}}", LocalDate.now().dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() })

/** Runs a workflow's steps in order, passing each result to the next. Run it from a screen so phone actions work. */
class WorkflowRunner(private val app: CoworkerApp) {

    suspend fun run(workflow: Workflow, approve: Approver, input: String = "", onUpdate: (List<StepState>) -> Unit): Boolean {
        val steps = decodeSteps(workflow.stepsJson)
        val states = steps.mapIndexed { i, s -> StepState(i, stepTitle(s), StepStatus.PENDING) }.toMutableList()
        fun emit() = onUpdate(states.toList())
        emit()

        val started = System.currentTimeMillis()
        val project = app.db.projects().get(workflow.projectId)
        val tools = defaultTools(app, workflow.projectId) + phoneTools(app, workflow.projectId)
        // A trigger can pass text in (e.g. the notification that fired it) as the first {{previous}}.
        var previous = input
        var stopped = false
        var toolCalls = 0
        var tokensIn = 0
        var tokensOut = 0
        val report = StringBuilder("# ${workflow.name}\n\n")

        for ((i, step) in steps.withIndex()) {
            if (stopped) {
                states[i] = states[i].copy(status = StepStatus.SKIPPED)
                continue
            }
            states[i] = states[i].copy(status = StepStatus.RUNNING)
            emit()
            val output = try {
                if (step.type == WorkflowStep.TYPE_ACTION) {
                    val tool = tools.firstOrNull { it.spec.name == step.tool }
                        ?: throw IllegalArgumentException("Unknown action: ${step.tool}")
                    toolCalls++
                    val args = JsonObject(
                        step.args.filterValues { it.isNotBlank() }.mapValues { JsonPrimitive(fill(it.value, previous)) }
                    )
                    tool.run(args)
                } else {
                    project ?: throw IllegalStateException("The workflow's project no longer exists")
                    val setup = app.runner.agentFor(Job.CHAT, workflow.projectId, approve)
                    val filled = fill(step.prompt, previous)
                    val prompt = if (previous.isNotBlank() && !step.prompt.contains("{{previous}}")) {
                        "$filled\n\nResult of the previous step:\n$previous"
                    } else filled
                    val result = setup.agent.run(
                        app.runner.systemPrompt(
                            project,
                            setup,
                            "You are running step ${i + 1} of ${steps.size} of the workflow \"${workflow.name}\". " +
                                "Do this step only, don't ask questions, and end with a short result.",
                        ),
                        listOf(ChatMsg(Role.USER, prompt)),
                    ) { }
                    app.runner.recordUsage(setup, workflow.projectId, "workflow")
                    toolCalls += result.toolCalls
                    tokensIn += result.tokensIn
                    tokensOut += result.tokensOut
                    result.finalText
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: e.toString()
                states[i] = states[i].copy(status = StepStatus.FAILED, output = message)
                emit()
                report.append("## ${i + 1}. ${states[i].title}\n\n**Failed:** $message\n\n")
                if (!step.continueOnError) stopped = true
                continue
            }
            previous = output
            states[i] = states[i].copy(status = StepStatus.DONE, output = output)
            emit()
            report.append("## ${i + 1}. ${states[i].title}\n\n$output\n\n")
        }

        val ok = states.none { it.status == StepStatus.FAILED }
        if (project != null) {
            val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.UK).format(Date(started))
            val safe = workflow.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-').ifBlank { "workflow" }
            runCatching { app.files.write(project.id, "runs/workflow_${safe}_$stamp.md", report.toString()) }
        }
        app.db.runs().insert(
            RunLog(
                scheduleId = null, projectId = workflow.projectId, startedAt = started,
                finishedAt = System.currentTimeMillis(), ok = ok,
                output = previous.ifBlank { states.lastOrNull { it.output.isNotBlank() }?.output ?: "(no output)" },
                model = "Workflow: ${workflow.name}", toolCalls = toolCalls, tokensIn = tokensIn, tokensOut = tokensOut,
                workflowId = workflow.id,
            )
        )
        return ok
    }
}

/** Chat tools so the agent can build, list and start workflows. */
fun workflowTools(app: CoworkerApp, projectId: Long): List<AgentTool> {
    val actionNames = workflowActionSpecs(app).map { it.name }
    val createSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("name") { put("type", "string"); put("description", "Short workflow name, shown on the widget button") }
            putJsonObject("steps") {
                put("type", "array")
                put(
                    "description",
                    "Ordered steps. AI step: {\"type\":\"ai\",\"prompt\":\"...\"}. Action step: {\"type\":\"action\",\"tool\":\"<name>\",\"args\":{...}} " +
                        "with tool one of: ${actionNames.joinToString(", ")}. Use {{previous}} for the previous step's result, {{date}}, {{time}}, {{day}}.",
                )
                putJsonObject("items") { put("type", "object") }
            }
            putJsonObject("on_widget") { put("type", "string"); put("description", "true to show it on the home-screen widget (default true)") }
        }
        putJsonArray("required") { add("name"); add("steps") }
    }
    return listOf(
        AgentTool(
            ToolSpec(
                "create_workflow",
                "Save a reusable workflow (a sequence of AI and phone-action steps) the user can run from the app or a home-screen widget button.",
                createSchema,
            )
        ) { args ->
            val name = args.arg("name").trim()
            val stepsElement = args["steps"]
            val array = when (stepsElement) {
                is JsonArray -> stepsElement
                is JsonPrimitive -> Json.parseToJsonElement(stepsElement.content) as? JsonArray
                else -> null
            } ?: throw IllegalArgumentException("steps must be a JSON array")
            val steps = array.map { element ->
                val o = element.jsonObject
                val type = (o["type"] as? JsonPrimitive)?.contentOrNull?.lowercase() ?: WorkflowStep.TYPE_AI
                if (type == WorkflowStep.TYPE_ACTION) {
                    val tool = (o["tool"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    require(tool in actionNames) { "Unknown action '$tool'. Use one of: ${actionNames.joinToString()}" }
                    val stepArgs = (o["args"] as? JsonObject)?.mapValues { (_, v) ->
                        (v as? JsonPrimitive)?.content ?: v.toString()
                    }.orEmpty()
                    WorkflowStep(WorkflowStep.TYPE_ACTION, tool = tool, args = stepArgs)
                } else {
                    WorkflowStep(WorkflowStep.TYPE_AI, prompt = (o["prompt"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                }
            }
            require(steps.isNotEmpty()) { "A workflow needs at least one step" }
            val onWidget = args.optArg("on_widget")?.equals("false", ignoreCase = true) != true
            app.db.workflows().insert(Workflow(projectId = projectId, name = name, stepsJson = encodeSteps(steps), onWidget = onWidget))
            WorkflowWidget.refresh(app)
            "Saved workflow \"$name\" with ${steps.size} steps${if (onWidget) ", on the home-screen widget" else ""}. " +
                "It's under Workflows, where the user can edit or run it."
        },
        tool("list_workflows", "List the user's saved workflows.", schema()) {
            app.db.workflows().all().joinToString("\n") { "${it.name} (${decodeSteps(it.stepsJson).size} steps)" }
                .ifEmpty { "No workflows yet." }
        },
        tool(
            "run_workflow",
            "Start one of the user's saved workflows by name. It runs on its own screen.",
            schema("name" to "Workflow name", required = listOf("name")),
        ) { args ->
            val name = args.arg("name")
            val all = app.db.workflows().all()
            val wf = all.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: all.firstOrNull { it.name.contains(name, ignoreCase = true) }
                ?: return@tool "No workflow called \"$name\". Saved: ${all.joinToString { it.name }.ifEmpty { "none" }}"
            app.startActivity(RunWorkflowActivity.intent(app, wf.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Started workflow \"${wf.name}\"."
        },
    )
}
