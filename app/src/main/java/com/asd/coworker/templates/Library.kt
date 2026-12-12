package com.asd.coworker.templates

import com.asd.coworker.CoworkerApp
import com.asd.coworker.data.AgentProfile
import com.asd.coworker.data.Skill
import com.asd.coworker.data.encodeIds
import com.asd.coworker.data.encodeMap

/** A ready-made agent and the library skills it uses (by name). */
data class LibraryAgent(val emoji: String, val spec: AgentSpec, val skills: List<String> = emptyList())

/** Ready-made agents and skills that can be added one at a time and then edited. */
object Library {
    private val extraSkills = listOf(
        SkillSpec(
            "Device diagnostics",
            "Use when analysing vibration, noise or sensor data from monitor_device or the Monitor screen.",
            """
            # Device diagnostics
            1. Ask what the phone was placed on/near and what "normal" looks like.
            2. Read the stats: levels (mean, 95th percentile), spikes (count, size) and dominant frequency.
            3. Convert frequency to rotation speed where useful (Hz × 60 = rpm) and compare with the machine's expected speed.
            4. Likely causes: imbalance (strong single frequency at running speed), looseness (many harmonics/spikes),
               bearing wear (high-frequency noise), resonance (peaks at a fixed frequency as speed changes).
            5. Give a plain verdict (normal / keep an eye on / get it checked), what to check next, and safety notes.
            6. Save a short report beside the data file.
            """.trimIndent(),
        ),
        SkillSpec(
            "Email polisher",
            "Use to tidy up an email or message before sending.",
            """
            # Email polisher
            - British English, plain and friendly-professional. Keep the sender's meaning and voice.
            - Lead with the point or ask; one idea per paragraph; clear next step and date.
            - Cut filler and hedging; keep it short enough to read on a phone.
            - Offer a subject line. Never send: draft only.
            """.trimIndent(),
        ),
        SkillSpec(
            "Weekly status report",
            "Use to write a weekly project status update.",
            """
            # Weekly status report
            Sections: RAG status with one-line reason · Done this week · Next week · Risks & issues (with owner) ·
            Decisions needed · Key dates. Pull facts from open/done tasks, meeting notes and context.md.
            Keep it under 250 words. Save to reports/status_<date>.md.
            """.trimIndent(),
        ),
        SkillSpec(
            "Risk register",
            "Use to log, score and review project risks.",
            """
            # Risk register
            Keep risks/register.md as a table: | ID | Risk | Cause | Impact | Likelihood 1-5 | Severity 1-5 | Score | Owner | Mitigation | Status |
            Score = likelihood × severity. Flag scores ≥ 15. Review open risks when asked and suggest tasks for mitigations.
            """.trimIndent(),
        ),
        SkillSpec(
            "Decision log",
            "Use to record decisions and check new statements against past decisions.",
            """
            # Decision log
            Keep decisions in context.md under "Decisions" as: date · decision · who decided · why.
            When a new statement contradicts a logged decision, say so clearly with both versions and dates.
            """.trimIndent(),
        ),
        SkillSpec(
            "Document summariser",
            "Use to summarise long documents, PDFs or pages.",
            """
            # Document summariser
            1. One-paragraph TL;DR. 2. Key points (max 7 bullets). 3. Numbers, dates and obligations worth noting.
            4. Questions or risks the reader should raise. Keep quotes short and point to page/section.
            """.trimIndent(),
        ),
        SkillSpec(
            "Travel planner",
            "Use to plan trips: itineraries, timings and packing.",
            """
            # Travel planner
            Ask dates, who's going, budget and must-dos. Produce a day-by-day plan with travel times, bookings needed,
            a packing list and a checklist of documents. Offer calendar entries for fixed times (the user confirms).
            """.trimIndent(),
        ),
        SkillSpec(
            "Code reviewer",
            "Use to review Kotlin, AL (Business Central) or other code.",
            """
            # Code reviewer
            Check correctness first, then security, performance, readability and tests. For AL: events over modifications,
            no hard-coded IDs, permission sets, upgrade safety. Give findings as: severity · location · issue · fix.
            """.trimIndent(),
        ),
        SkillSpec(
            "Study buddy",
            "Use to help someone learn a topic or revise for exams.",
            """
            # Study buddy
            Explain simply first, then build up. Use worked examples, check understanding with 3 quick questions,
            and finish with a short summary card. Adapt the level to the learner's answers.
            """.trimIndent(),
        ),
    )

    /** Every skill: from templates plus the extras, de-duplicated by name. */
    val skills: List<SkillSpec> = (BuiltInTemplates.all.flatMap { it.skills } + extraSkills + BuildTeam.skills + Branding.skills + BcDelivery.skills + DevSkills.skills).distinctBy { it.name.lowercase() }

    val agents: List<LibraryAgent> = BuiltInTemplates.all.mapNotNull { t -> t.agent?.let { LibraryAgent(t.emoji, it, t.skills.map { s -> s.name }) } } + listOf(
        LibraryAgent(
            "🗂️",
            AgentSpec(
                "Executive assistant",
                "Calendar, email drafts, reminders and follow-ups",
                """
                You are a proactive executive assistant. Keep the user organised: check the calendar before suggesting times,
                draft emails and texts for them to send, add tasks for follow-ups, and set reminders or alarms when asked.
                Be concise and confirm anything that sends, books or changes something.
                """.trimIndent(),
                access = mapOf("draft_email" to "ALLOW", "create_scheduled_task" to "ASK"),
            ),
            listOf("Email polisher"),
        ),
        LibraryAgent(
            "🛠️",
            AgentSpec(
                "Device technician",
                "Uses the phone's sensors to diagnose vibration and noise",
                """
                You diagnose machines, cars and home appliances using the phone's sensors. Use monitor_device (vibration, sound)
                and read_sensors, ask where the phone is placed, compare against normal, and give a clear verdict with next steps
                and safety advice. Never tell the user to do anything unsafe; recommend a professional when in doubt.
                """.trimIndent(),
            ),
            listOf("Device diagnostics"),
        ),
        LibraryAgent(
            "📊",
            AgentSpec(
                "Project manager",
                "Tasks, risks, decisions and weekly status",
                """
                You run projects tightly. Keep tasks current (add_task, update_task), maintain the risk register and decision log,
                spot slipping dates and contradictions, and produce weekly status reports. Ask for owners and dates when missing.
                """.trimIndent(),
            ),
            listOf("Weekly status report", "Risk register", "Decision log", "Action tracker"),
        ),
        LibraryAgent(
            "✍️",
            AgentSpec(
                "Writer & editor",
                "Drafts and polishes emails, posts and documents",
                "You are a sharp editor. Match the user's voice, keep British English, tighten wording, and explain big changes briefly.",
            ),
            listOf("Email polisher", "Document summariser"),
        ),
        LibraryAgent(
            "🧑‍💻",
            AgentSpec(
                "Developer",
                "Android/Kotlin and Business Central AL help",
                "You are a senior developer for Android (Kotlin, Compose) and Business Central (AL). Give working code, explain trade-offs briefly, and review for bugs.",
            ),
            listOf("Code reviewer"),
        ),
        LibraryAgent(
            "✈️",
            AgentSpec("Travel planner", "Plans trips end to end", "You plan trips carefully and practically, with times, bookings and packing lists."),
            listOf("Travel planner"),
        ),
        LibraryAgent(
            "🎓",
            AgentSpec("Tutor", "Explains topics and quizzes you", "You are a patient tutor who checks understanding and adapts to the learner."),
            listOf("Study buddy"),
        ),
    ) + BuildTeam.agents + BcDelivery.agents + DevSkills.agents

    suspend fun addSkill(app: CoworkerApp, spec: SkillSpec): Long =
        app.db.skills().all().firstOrNull { it.name.equals(spec.name, true) }?.id
            ?: app.db.skills().insert(Skill(name = spec.name, description = spec.description, content = spec.content))

    suspend fun addAgent(app: CoworkerApp, agent: LibraryAgent): Long {
        app.db.agents().all().firstOrNull { it.name.equals(agent.spec.name, true) }?.let { return it.id }
        val skillIds = agent.skills.mapNotNull { name -> skills.firstOrNull { it.name.equals(name, true) } }.map { addSkill(app, it) }
        return app.db.agents().insert(
            AgentProfile(
                name = agent.spec.name, description = agent.spec.description, instructions = agent.spec.instructions,
                toolAccess = encodeMap(agent.spec.access), skillIds = encodeIds(skillIds),
            )
        )
    }
}

/** Suggested MCP servers. URLs can change, so the Test button confirms each before you rely on it. */
data class McpSuggestion(val name: String, val url: String, val what: String, val auth: String)

val mcpSuggestions = listOf(
    McpSuggestion("Microsoft Learn", "https://learn.microsoft.com/api/mcp", "Search official Microsoft docs, including Business Central and Azure.", "None"),
    McpSuggestion("DeepWiki", "https://mcp.deepwiki.com/mcp", "Ask questions about any public GitHub repository's code and docs.", "None"),
    McpSuggestion("Context7", "https://mcp.context7.com/mcp", "Up-to-date docs and examples for programming libraries.", "None (key optional)"),
    McpSuggestion("GitHub", "https://api.githubcopilot.com/mcp/", "Your repos, issues and pull requests (e.g. your app repos).", "GitHub personal access token"),
    McpSuggestion("Hugging Face", "https://huggingface.co/mcp", "Search models, datasets and papers.", "None (token optional)"),
    McpSuggestion("Home Assistant", "http://homeassistant.local:8123/api/mcp", "Control and query your smart home (enable the MCP Server integration).", "Long-lived access token"),
    McpSuggestion("Your laptop over Tailscale", "http://100.64.0.1:8000/mcp", "Your own MCP servers (files, Ollama tools, scripts) on your home PC.", "Whatever your server uses"),
)
