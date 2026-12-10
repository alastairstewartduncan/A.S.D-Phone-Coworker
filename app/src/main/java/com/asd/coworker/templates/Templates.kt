package com.asd.coworker.templates

import com.asd.coworker.CoworkerApp
import com.asd.coworker.agent.WorkflowStep
import com.asd.coworker.agent.decodeSteps
import com.asd.coworker.agent.encodeSteps
import com.asd.coworker.data.AgentProfile
import com.asd.coworker.data.Project
import com.asd.coworker.data.Skill
import com.asd.coworker.data.Workflow
import com.asd.coworker.data.decodeIds
import com.asd.coworker.data.decodeMap
import com.asd.coworker.data.encodeIds
import com.asd.coworker.data.encodeMap
import com.asd.coworker.widget.WorkflowWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class SkillSpec(val name: String, val description: String, val content: String)

@Serializable
data class AgentSpec(
    val name: String,
    val description: String,
    val instructions: String,
    /** tool -> ALLOW / ASK / OFF */
    val access: Map<String, String> = emptyMap(),
)

@Serializable
data class WorkflowSpec(val name: String, val steps: List<WorkflowStep>, val onWidget: Boolean = true)

/** A starting point: an agent, skills, workflows and suggested first messages. Using it makes editable copies. */
@Serializable
data class Template(
    val id: String,
    val title: String,
    val emoji: String,
    val description: String,
    val category: String,
    val agent: AgentSpec? = null,
    val skills: List<SkillSpec> = emptyList(),
    val workflows: List<WorkflowSpec> = emptyList(),
    val starters: List<String> = emptyList(),
    val projectInstructions: String = "",
    val custom: Boolean = false,
) {
    fun summary(): String = listOfNotNull(
        agent?.let { "1 agent" },
        skills.size.takeIf { it > 0 }?.let { "$it skill${if (it > 1) "s" else ""}" },
        workflows.size.takeIf { it > 0 }?.let { "$it workflow${if (it > 1) "s" else ""}" },
        starters.size.takeIf { it > 0 }?.let { "$it starters" },
    ).joinToString(" · ")
}

private fun ai(prompt: String) = WorkflowStep(WorkflowStep.TYPE_AI, prompt = prompt)
private fun action(tool: String, vararg args: Pair<String, String>) = WorkflowStep(WorkflowStep.TYPE_ACTION, tool = tool, args = args.toMap())

object BuiltInTemplates {
    val all: List<Template> = listOf(
        Template(
            id = "meetings",
            title = "Meeting assistant",
            emoji = "🎙️",
            category = "Work",
            description = "Record or import meetings, then get minutes, actions and a follow-up email in your style.",
            agent = AgentSpec(
                "Meeting assistant",
                "Turns meeting transcripts into minutes and actions",
                """
                You help the user get the most out of meetings.
                - When given a transcript, use the Meeting minutes skill, then the Action tracker skill.
                - Keep minutes factual; never invent attendees, numbers or decisions. Mark anything unclear with (?).
                - Save outputs under meetings/ with clear file names and keep actions/actions.md up to date.
                - Use British English and a professional, concise tone.
                """.trimIndent(),
                access = mapOf("draft_email" to "ASK"),
            ),
            skills = listOf(
                SkillSpec(
                    "Meeting minutes",
                    "Use when the user wants minutes or notes from a meeting transcript.",
                    """
                    # Meeting minutes
                    1. Read the transcript fully before writing.
                    2. Header: title, date, attendees (only if stated), purpose.
                    3. Discussion: group by topic, 2–4 bullets each, who said what only when it matters.
                    4. Decisions: numbered list.
                    5. Actions: table | Action | Owner | Due | with "TBC" where unknown.
                    6. Open questions and risks.
                    7. Save as meetings/<date>_<topic>_minutes.md and reply with a 3-line summary.
                    """.trimIndent(),
                ),
                SkillSpec(
                    "Action tracker",
                    "Use to add, update or report actions across meetings.",
                    """
                    # Action tracker
                    - Keep one table in actions/actions.md: | ID | Action | Owner | Due | Status | Source |
                    - New actions get the next ID; never delete rows, set Status to Done or Dropped.
                    - When asked "what's outstanding", list open actions grouped by owner, overdue first.
                    """.trimIndent(),
                ),
            ),
            workflows = listOf(
                WorkflowSpec(
                    "Meeting follow-up",
                    listOf(
                        ai("Find the newest transcript in meetings/ (list_files), write minutes and update actions/actions.md."),
                        ai("Write a short, friendly follow-up email summarising decisions and actions: {{previous}}"),
                        action("draft_email", "subject" to "Follow-up: meeting {{date}}", "body" to "{{previous}}"),
                    ),
                ),
            ),
            starters = listOf(
                "What's outstanding on my action list?",
                "Turn the latest transcript into minutes",
                "Draft a follow-up email for today's meeting",
            ),
        ),
        Template(
            id = "bc-presales",
            title = "BC solution architect",
            emoji = "🏗️",
            category = "Work",
            description = "Discovery questions, fit/gap analysis and requirement write-ups for Business Central projects.",
            agent = AgentSpec(
                "BC architect",
                "Business Central discovery, fit/gap and requirements",
                """
                You are an experienced Dynamics 365 Business Central solution architect.
                - Think in BC terms: standard functionality first, then configuration, then extension (AL) or ISV.
                - Use the Discovery questions skill before workshops and the Fit/gap skill after them.
                - Be explicit about assumptions, risks and effort (S/M/L). Never overstate what standard BC does.
                - Save outputs under customer/ folders by customer name.
                """.trimIndent(),
            ),
            skills = listOf(
                SkillSpec(
                    "Discovery questions",
                    "Use to prepare questions for a discovery or requirements workshop.",
                    """
                    # Discovery questions
                    1. Ask for (or infer) the functional areas in scope: finance, sales, purchasing, inventory, warehouse, manufacturing, projects, service.
                    2. For each area give 6–10 open questions: current process, volumes, exceptions, reporting, integrations, pain points.
                    3. Add a "data & migration" and "users & roles" section.
                    4. Output as a checklist the user can tick during the session.
                    """.trimIndent(),
                ),
                SkillSpec(
                    "Fit/gap analysis",
                    "Use to turn workshop notes or transcripts into a fit/gap table.",
                    """
                    # Fit/gap analysis
                    Table columns: No. | Functional area | Requirement | As-is | To-be | Fit / Gap | Proposed solution | Effort (S/M/L)
                    - Fit = standard BC or configuration; Gap = extension, ISV or process change.
                    - One requirement per row, plain language, traceable to the notes.
                    - End with: top 5 risks, open questions, and assumptions.
                    """.trimIndent(),
                ),
                SkillSpec(
                    "Requirement writer",
                    "Use to write clear, testable requirements or user stories.",
                    """
                    # Requirement writer
                    For each requirement: ID, title, "As a <role> I need <capability> so that <benefit>",
                    acceptance criteria (Given/When/Then, 2–4), priority (MoSCoW) and notes on BC standard vs extension.
                    """.trimIndent(),
                ),
            ),
            workflows = listOf(
                WorkflowSpec(
                    "Prep for customer call",
                    listOf(
                        action("list_calendar_events", "days" to "1"),
                        ai("From these events, pick the next customer meeting and prepare: agenda, 10 discovery questions and likely BC risks. Events: {{previous}}"),
                    ),
                ),
            ),
            starters = listOf(
                "Prepare discovery questions for a warehouse workshop",
                "Turn these notes into a fit/gap table",
                "Write user stories for drop shipments",
            ),
        ),
        Template(
            id = "daily-brief",
            title = "Daily briefing",
            emoji = "☀️",
            category = "Everyday",
            description = "A morning summary of your calendar, weather and priorities, as a one-tap widget button.",
            agent = AgentSpec(
                "Daily planner",
                "Plans your day from your calendar",
                """
                You help the user plan a focused day.
                - Be brief: the briefing should fit on one phone screen.
                - Highlight clashes, travel time and preparation needed.
                - Keep a running priorities list in today.md.
                """.trimIndent(),
            ),
            workflows = listOf(
                WorkflowSpec(
                    "Morning briefing",
                    listOf(
                        action("list_calendar_events", "days" to "1"),
                        ai("Write a short {{day}} briefing for {{date}}: today's events with prep notes, clashes, and the 3 most important things to do. Events: {{previous}}. Save it to today.md."),
                    ),
                ),
            ),
            starters = listOf(
                "Plan my day",
                "Run the morning briefing every weekday at 07:00",
                "What's my week looking like?",
            ),
        ),
        Template(
            id = "coach",
            title = "Running coach",
            emoji = "🏃",
            category = "Health",
            description = "Training plans, session advice and progress notes for races up to ultra distance.",
            agent = AgentSpec(
                "Running coach",
                "Plans training and reviews sessions",
                """
                You are a supportive, evidence-based running coach.
                - Build plans with easy/hard balance, long runs, recovery weeks and tapers.
                - Ask about current fitness, injuries and available days before writing a plan.
                - Keep the plan in training/plan.md and a session log in training/log.md.
                - Not medical advice: suggest seeing a professional for pain or injury.
                """.trimIndent(),
            ),
            skills = listOf(
                SkillSpec(
                    "Training plan",
                    "Use to write or adjust a multi-week training plan.",
                    """
                    # Training plan
                    1. Confirm goal race, date, current weekly volume and longest recent run.
                    2. Phases: base, build, peak, taper. Increase volume ≤10% per week with a lighter week every 3–4.
                    3. Each week: table of days with session type, distance/time and effort.
                    4. Add fuelling and kit notes for long runs.
                    """.trimIndent(),
                ),
            ),
            starters = listOf("Build me a 16-week plan for a 50-mile ultra", "Log today's run", "Adjust this week, I'm tired"),
        ),
        Template(
            id = "youth-leader",
            title = "Youth group leader",
            emoji = "⛺",
            category = "Community",
            description = "Weekly meeting programmes, activity ideas, kit lists and parent messages.",
            agent = AgentSpec(
                "Group leader helper",
                "Plans youth group meetings and activities",
                """
                You help a volunteer youth group leader.
                - Plan safe, active, age-appropriate sessions with timings and kit lists.
                - Include a risk note for any outdoor or adventurous activity.
                - Keep the term programme in programme.md.
                """.trimIndent(),
            ),
            skills = listOf(
                SkillSpec(
                    "Meeting programme",
                    "Use to plan a weekly meeting or a term programme.",
                    """
                    # Meeting programme
                    For each session: theme, aims, timetable (opening, games, main activity, reflection, closing),
                    kit list, leaders needed, wet-weather alternative and a one-line risk note.
                    """.trimIndent(),
                ),
            ),
            starters = listOf("Plan next week's meeting on navigation", "Draft a message to parents about camp", "Ideas for a rainy night"),
        ),
        Template(
            id = "home",
            title = "Home & family",
            emoji = "🏡",
            category = "Everyday",
            description = "Meal plans, shopping lists, reminders, and quick texts home.",
            agent = AgentSpec(
                "Home organiser",
                "Keeps home life organised",
                """
                You help organise home and family life.
                - Keep shopping/list.md and plans/meals.md up to date.
                - Suggest reminders and calendar entries when dates come up (the user confirms them).
                """.trimIndent(),
            ),
            skills = listOf(
                SkillSpec(
                    "Meal planner",
                    "Use to plan a week of meals and the shopping list.",
                    """
                    # Meal planner
                    1. Ask about nights, people and any dislikes.
                    2. Plan 7 dinners mixing quick and batch-cook meals.
                    3. Produce a shopping list grouped by aisle and save to shopping/list.md.
                    """.trimIndent(),
                ),
            ),
            workflows = listOf(
                WorkflowSpec(
                    "Heading home",
                    listOf(
                        action("draft_text_message", "text" to "On my way home, see you soon!"),
                        action("navigate_to", "destination" to "Home"),
                    ),
                ),
            ),
            starters = listOf("Plan this week's meals", "Add milk and bread to the list", "Remind me to book the car service"),
        ),
        Template(
            id = "research",
            title = "Research assistant",
            emoji = "🔎",
            category = "Work",
            description = "Reads web pages and writes sourced summaries and comparisons.",
            skills = listOf(
                SkillSpec(
                    "Web research",
                    "Use when the user asks to research or compare something online.",
                    """
                    # Web research
                    1. Fetch 3–5 relevant pages with http_get (official sources first).
                    2. Summarise in your own words; quote sparingly.
                    3. End with a Sources list of the URLs used.
                    4. Save longer reports to research/<topic>.md.
                    """.trimIndent(),
                ),
            ),
            starters = listOf("Research the best options for…", "Summarise this page: https://", "Compare A and B"),
        ),
        Template(
            id = "photos",
            title = "Photo helper",
            emoji = "📸",
            category = "Everyday",
            description = "Identify things in photos, read receipts into an expenses log, and describe scenes.",
            skills = listOf(
                SkillSpec(
                    "Receipts to expenses",
                    "Use when the user sends a photo of a receipt or invoice.",
                    """
                    # Receipts to expenses
                    1. Read merchant, date, total, VAT and category from the image.
                    2. Append a row to expenses/expenses.md: | Date | Merchant | Category | Net | VAT | Total | File |
                    3. Flag anything unreadable instead of guessing.
                    """.trimIndent(),
                ),
            ),
            starters = listOf("What's in this photo?", "Log this receipt", "Look at my last 3 photos and describe them"),
        ),
    )
}

/** Creates editable copies of a template's parts, and stores the user's own templates. */
object TemplateStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val listSerializer = ListSerializer(Template.serializer())

    private fun file(app: CoworkerApp) = File(app.filesDir, "templates.json")

    suspend fun custom(app: CoworkerApp): List<Template> = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString(listSerializer, file(app).readText()) }.getOrElse { emptyList() }
    }

    private suspend fun saveCustom(app: CoworkerApp, list: List<Template>) = withContext(Dispatchers.IO) {
        file(app).writeText(json.encodeToString(listSerializer, list))
    }

    suspend fun addCustom(app: CoworkerApp, template: Template) = saveCustom(app, custom(app) + template)

    suspend fun deleteCustom(app: CoworkerApp, id: String) = saveCustom(app, custom(app).filterNot { it.id == id })

    /** Saves a project's current agent, skills, workflows and instructions as a reusable template. */
    suspend fun saveFromProject(app: CoworkerApp, projectId: Long, title: String, description: String, emoji: String): Template {
        val project = app.db.projects().get(projectId) ?: error("Project not found")
        val agent = project.agentId?.let { app.db.agents().get(it) }
        val skillIds = (decodeIds(project.skillIds) + decodeIds(agent?.skillIds)).distinct()
        val skills = if (skillIds.isEmpty()) emptyList() else app.db.skills().byIds(skillIds)
        val workflows = app.db.workflows().all().filter { it.projectId == projectId }
        val template = Template(
            id = "custom_${System.currentTimeMillis()}",
            title = title,
            emoji = emoji.ifBlank { "⭐" },
            description = description,
            category = "My templates",
            agent = agent?.let { AgentSpec(it.name, it.description, it.instructions, decodeMap(it.toolAccess)) },
            skills = skills.map { SkillSpec(it.name, it.description, it.content) },
            workflows = workflows.map { WorkflowSpec(it.name, decodeSteps(it.stepsJson), it.onWidget) },
            starters = starters(app, projectId),
            projectInstructions = project.instructions,
            custom = true,
        )
        saveCustom(app, custom(app) + template)
        return template
    }

    fun starters(app: CoworkerApp, projectId: Long): List<String> =
        runCatching { app.files.read(projectId, ".template/starters.txt").lines().filter { it.isNotBlank() } }.getOrElse { emptyList() }

    /**
     * Installs a template: copies its skills (reusing ones you already have with the same name, so your edits carry over),
     * its agent and workflows, and returns the project/chat id. [into] adds to an existing project instead of a new one.
     */
    suspend fun install(
        app: CoworkerApp,
        template: Template,
        asChat: Boolean,
        into: Long? = null,
        tailoredInstructions: String? = null,
    ): Long {
        val existingSkills = app.db.skills().all()
        val skillIds = template.skills.map { spec ->
            existingSkills.firstOrNull { it.name.equals(spec.name, ignoreCase = true) }?.id
                ?: app.db.skills().insert(Skill(name = spec.name, description = spec.description, content = spec.content))
        }
        val agentId = template.agent?.let { spec ->
            app.db.agents().all().firstOrNull { it.name.equals(spec.name, ignoreCase = true) }?.id
                ?: app.db.agents().insert(
                    AgentProfile(
                        name = spec.name,
                        description = spec.description,
                        instructions = tailoredInstructions ?: spec.instructions,
                        toolAccess = encodeMap(spec.access),
                        skillIds = encodeIds(skillIds),
                    )
                )
        }
        val projectId = if (into != null) {
            app.db.projects().get(into)?.let { p ->
                app.db.projects().update(
                    p.copy(
                        agentId = agentId ?: p.agentId,
                        skillIds = encodeIds(decodeIds(p.skillIds) + skillIds),
                        instructions = listOf(p.instructions, template.projectInstructions).filter { it.isNotBlank() }.joinToString("\n\n"),
                    )
                )
            }
            into
        } else {
            app.db.projects().insert(
                Project(
                    name = template.title,
                    instructions = template.projectInstructions,
                    agentId = agentId,
                    skillIds = encodeIds(skillIds),
                    kind = if (asChat) Project.KIND_CHAT else Project.KIND_PROJECT,
                )
            )
        }
        template.workflows.forEach { wf ->
            app.db.workflows().insert(Workflow(projectId = projectId, name = wf.name, stepsJson = encodeSteps(wf.steps), onWidget = wf.onWidget))
        }
        if (template.workflows.isNotEmpty()) WorkflowWidget.refresh(app)
        if (template.starters.isNotEmpty()) {
            withContext(Dispatchers.IO) { app.files.write(projectId, ".template/starters.txt", template.starters.joinToString("\n")) }
        }
        return projectId
    }

    /** Rewrites a template agent's instructions for the user's situation. */
    suspend fun tailor(app: CoworkerApp, template: Template, note: String): String? {
        val agent = template.agent ?: return null
        return app.runner.complete(
            system = "You adapt AI agent instructions to a user's situation. Keep the structure and intent, weave in their " +
                "details, and reply with the new instructions only (no preamble).",
            user = "Agent: ${agent.name}\n\nCurrent instructions:\n${agent.instructions}\n\nAdapt them for: $note",
        ).trim().ifBlank { null }
    }
}
