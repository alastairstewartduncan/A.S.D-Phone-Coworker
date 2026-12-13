package com.asd.coworker.agent

import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.ChatMsg
import com.asd.coworker.ai.NanoProvider
import com.asd.coworker.ai.LlmRequest
import com.asd.coworker.ai.Role
import com.asd.coworker.ai.toEntity
import com.asd.coworker.data.TaskItem
import com.asd.coworker.data.decodeIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What to make from a meeting, each an instruction for the agent. */
val meetingOutputs = listOf(
    "Minutes" to "write clear meeting minutes: purpose, attendees if known, discussion by topic, decisions",
    "Tasks" to "create a project task with add_task for every action (owner and due date when stated, source = the meeting name)",
    "Contradictions" to "compare what was said with the project's history (context.md, earlier meeting notes, open tasks, past chats via search_project) and list any contradictions, changed decisions or conflicting dates under a ⚠️ heading",
    "Agenda review" to "review the meeting against its agenda: items covered, missed or overrun, and what to carry to next time",
    "Follow-up email" to "draft a concise follow-up email summarising outcomes and actions (don't send it)",
    "Fit/gap (BC)" to "produce a Business Central fit/gap table: functional area, requirement, as-is, to-be, fit or gap, proposed solution, effort (S/M/L)",
    "BC discovery pack" to "run the Business Central discovery pipeline: (1) write fitgap/<meeting>.md using the BC fit/gap analysis method (FG-numbered table, Fit/Config/Gap–Extension/Gap–ISV/Process change, effort in days, open questions); (2) create or update ditl/ditl.md as a Day in the Life scoping document for the areas discussed, bumping its version; (3) add_task for every gap needing design or an estimate and every open question; then summarise what changed",
)

private suspend fun skillsSummary(app: CoworkerApp, projectId: Long): String {
    val project = app.db.projects().get(projectId) ?: return ""
    val agent = project.agentId?.let { app.db.agents().get(it) }
    val ids = (decodeIds(project.skillIds) + decodeIds(agent?.skillIds)).distinct()
    if (ids.isEmpty()) return ""
    return app.db.skills().byIds(ids).joinToString("\n") { "- ${it.name}: ${it.description}" }
}

/** Live meeting assistant: checks progress against the agenda and suggests what to ask next. */
object MeetingAdvisor {
    suspend fun advise(
        app: CoworkerApp,
        projectId: Long,
        agenda: String,
        transcript: String,
        elapsedMin: Long,
        plannedMin: Int?,
    ): String {
        val onDevice = app.runner.chatIsOnDevice(projectId)
        val project = app.db.projects().get(projectId)
        val context = projectContext(app, projectId, if (onDevice) 1_200 else 6_000)
        val skills = skillsSummary(app, projectId)
        val system = buildString {
            appendLine("You are a live meeting assistant whispering advice to the user during a meeting.")
            appendLine("Be brief (under 150 words), practical and specific to what has just been said.")
            appendLine("Reply in Markdown with exactly these headings, skipping any that have nothing useful:")
            appendLine("### On track? (one line: yes / drifting / off track, and why)")
            appendLine("### Agenda (✅ covered, ▶️ now, ⏳ still to cover)")
            appendLine("### Ask next (up to 3 sharp questions)")
            appendLine("### ⚠️ Watch out (contradictions with project history, risks, decisions that need confirming)")
            project?.let { appendLine("\nProject: ${it.name}. ${it.instructions.take(600)}") }
            if (context.isNotBlank()) appendLine("\n$context")
            if (skills.isNotBlank()) appendLine("\nRelevant expertise (use it for questions):\n$skills")
        }
        val tail = transcript.takeLast(if (onDevice) 3_500 else 24_000)
        val user = buildString {
            appendLine("Agenda:\n${agenda.ifBlank { "(no agenda given: infer the topics)" }}")
            appendLine("\nTime: $elapsedMin min elapsed" + (plannedMin?.let { " of $it planned" } ?: ""))
            appendLine("\nTranscript so far (most recent at the end):\n$tail")
        }
        return app.runner.complete(system, user, source = "meeting", projectId = projectId, maxTokens = 600).trim()
    }

    /** Drafts an agenda from a topic and the project's history. */
    suspend fun suggestAgenda(app: CoworkerApp, projectId: Long, topic: String, minutes: Int?): String {
        val context = projectContext(app, projectId, 6_000)
        return app.runner.complete(
            system = "You draft tight meeting agendas. Use the project's open tasks and history. Reply with a numbered agenda " +
                "only: each item with a time box in minutes and the outcome needed.\n\n$context",
            user = "Meeting topic: ${topic.ifBlank { "project catch-up" }}" + (minutes?.let { "\nLength: $it minutes" } ?: ""),
            source = "meeting",
            projectId = projectId,
            maxTokens = 800,
        ).trim()
    }
}

/** After the meeting: hands the transcript to the project's agent, or summarises in chunks when the chat runs on Gemini Nano. */
object MeetingProcessor {
    /** Returns a chat message to send (cloud agent path), or null if notes were written directly (on-device path). */
    suspend fun prepare(
        app: CoworkerApp,
        projectId: Long,
        folder: String,
        meetingName: String,
        agenda: String,
        outputs: List<String>,
    ): String? {
        val wanted = meetingOutputs.filter { it.first in outputs }
        if (wanted.isEmpty()) return null
        if (!app.runner.chatIsOnDevice(projectId)) {
            return buildString {
                append("I've just had the meeting \"$meetingName\". The transcript is at $folder/transcript.md")
                if (agenda.isNotBlank()) append(" and the agenda at $folder/agenda.md")
                append(". Read them, then:\n")
                wanted.forEach { (label, how) -> append("- $label: $how\n") }
                append("Save the notes to $folder/notes.md, add any new decisions or facts to context.md, ")
                append("and give me a short summary here with the number of tasks created and any ⚠️ contradictions.")
            }
        }
        onDevice(app, projectId, folder, meetingName, agenda, wanted)
        return null
    }

    /** Map-reduce with Nano: summarise chunks, then combine; actions become tasks directly. */
    private suspend fun onDevice(
        app: CoworkerApp,
        projectId: Long,
        folder: String,
        meetingName: String,
        agenda: String,
        wanted: List<Pair<String, String>>,
    ) {
        val nano = NanoProvider()
        suspend fun ask(system: String, user: String) =
            nano.complete(LlmRequest(NanoProvider.MODEL_ID, system, listOf(ChatMsg(Role.USER, user)), emptyList())).text.trim()

        val transcript = withContext(Dispatchers.IO) { app.files.read(projectId, "$folder/transcript.md", 400_000) }
        val chunks = transcript.chunked(5_000)
        val partials = chunks.mapIndexed { i, chunk ->
            ask(
                "Summarise this part of a meeting transcript as short bullets under: Points, Decisions, Actions. " +
                    "Write each action as 'ACTION: task | owner | yyyy-MM-dd' (owner/date blank if unknown).",
                "Part ${i + 1} of ${chunks.size}:\n$chunk",
            )
        }
        val combined = partials.joinToString("\n\n").take(6_000)
        val history = projectContext(app, projectId, 1_500)
        val notes = StringBuilder("# $meetingName\n\n")
        for ((label, how) in wanted) {
            if (label == "Tasks") continue
            val extra = when (label) {
                "Contradictions" -> "\n\nProject history:\n$history"
                "Agenda review" -> "\n\nAgenda:\n$agenda"
                else -> ""
            }
            notes.append("## $label\n\n").append(ask("You write meeting notes. Task: $how.", "Meeting summary:\n$combined$extra")).append("\n\n")
        }
        var created = 0
        if (wanted.any { it.first == "Tasks" }) {
            val existing = app.db.tasks().forProject(projectId).map { it.title.lowercase() }.toMutableSet()
            Regex("ACTION:\\s*([^|\\n]+)\\|?\\s*([^|\\n]*)\\|?\\s*([0-9-]*)").findAll(combined).forEach { m ->
                val title = m.groupValues[1].trim()
                if (title.length > 3 && existing.add(title.lowercase())) {
                    app.db.tasks().insert(
                        TaskItem(
                            projectId = projectId, title = title, owner = m.groupValues[2].trim(),
                            due = m.groupValues[3].trim(), source = meetingName,
                        )
                    )
                    created++
                }
            }
            notes.append("## Tasks\n\n$created task(s) added to the project.\n")
        }
        withContext(Dispatchers.IO) { app.files.write(projectId, "$folder/notes.md", notes.toString()) }
        app.db.messages().insert(ChatMsg(Role.USER, "Process the meeting \"$meetingName\"").toEntity(projectId))
        app.db.messages().insert(ChatMsg(Role.ASSISTANT, notes.toString() + "\n_Saved to $folder/notes.md (on-device)._").toEntity(projectId))
    }
}

/** One action from a meeting's notes. */
data class MeetingAction(val task: String, val owner: String, val due: String)

/** Reads the "## Action items" section of enhanced notes ("- [ ] task — owner — due date"). */
object MeetingActions {
    fun parse(notes: String): List<MeetingAction> =
        notes.substringAfter("## Action items", "").lineSequence()
            .map { it.trim() }.filter { it.startsWith("- [ ]") || it.startsWith("- ") }
            .mapNotNull { line ->
                val parts = line.removePrefix("- [ ]").removePrefix("- ").split("—", " - ").map { it.trim() }
                val task = parts.getOrNull(0).orEmpty()
                if (task.length > 3) MeetingAction(task, parts.getOrNull(1).orEmpty(), parts.getOrNull(2).orEmpty()) else null
            }
            .distinctBy { it.task.lowercase() }
            .toList()

    /** The due date as a day, if it's written as a date (2026-12-20, 20/12/2026, 20 Dec, 20 December 2026). Otherwise null. */
    fun dueDate(due: String): java.time.LocalDate? {
        val text = due.trim().removePrefix("by ").removePrefix("By ").trim()
        if (text.isBlank()) return null
        val today = java.time.LocalDate.now()
        val full = listOf("yyyy-MM-dd", "d/M/yyyy", "d/M/yy", "d MMM yyyy", "d MMMM yyyy", "EEE d MMM yyyy", "EEEE d MMMM yyyy")
        for (p in full) runCatching {
            return java.time.LocalDate.parse(text, java.time.format.DateTimeFormatter.ofPattern(p, java.util.Locale.UK))
        }
        for (p in listOf("d MMM", "d MMMM", "d/M")) runCatching {
            val md = java.time.MonthDay.parse(text, java.time.format.DateTimeFormatter.ofPattern(p, java.util.Locale.UK))
            val d = md.atYear(today.year)
            return if (d.isBefore(today)) d.plusYears(1) else d
        }
        // A weekday name means the next one.
        java.time.DayOfWeek.values().firstOrNull { text.equals(it.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK), true) }?.let { dow ->
            return today.with(java.time.temporal.TemporalAdjusters.next(dow))
        }
        if (text.equals("tomorrow", true)) return today.plusDays(1)
        return null
    }
}

/** Note templates, like Granola's: the sections the enhanced notes are organised into. */
val noteTemplates = linkedMapOf(
    "General" to "Summary (3–5 bullets); Discussion by topic; Decisions; Open questions",
    "1:1" to "How they're doing; Progress and wins; Blockers; Feedback both ways; Agreed next steps",
    "Customer / discovery" to "Customer and attendees; Current process (as-is); Pain points; Requirements (to-be); Budget, timeline and decision makers; Risks; Next steps",
    "BC workshop" to "Functional area; As-is process; To-be process; Requirements with fit/gap; Data and integrations; Decisions; Open questions",
    "Stand-up" to "Yesterday; Today; Blockers",
    "Sales call" to "Who they are; Needs and pains; Objections; Competitors mentioned; Buying process; Next steps",
    "Interview" to "Candidate; Experience highlights; Strengths; Concerns; Answers to key questions; Recommendation",
)

/** Granola-style notes: your rough notes are the backbone, the transcript fills in the detail. */
object MeetingNotes {
    private fun transcriptFor(app: CoworkerApp, projectId: Long, folder: String) =
        runCatching { app.files.read(projectId, "$folder/transcript.md", 400_000) }.getOrDefault("")

    /** Nano's window is small: boil a long transcript down first. */
    private suspend fun fitTranscript(app: CoworkerApp, projectId: Long, transcript: String): String {
        if (!app.runner.chatIsOnDevice(projectId) || transcript.length <= 7_000) return transcript.takeLast(150_000)
        val nano = NanoProvider()
        return transcript.chunked(5_000).mapIndexed { i, chunk ->
            nano.complete(
                LlmRequest(NanoProvider.MODEL_ID, "Summarise this part of a meeting transcript as short factual bullets. Keep names, numbers, dates, decisions and actions.",
                    listOf(ChatMsg(Role.USER, "Part ${i + 1}:\n$chunk")), emptyList())
            ).text.trim()
        }.joinToString("\n").take(6_000)
    }

    suspend fun enhance(
        app: CoworkerApp, projectId: Long, folder: String, title: String, template: String,
        myNotes: String, agenda: String, transcriptOverride: String? = null,
    ): Pair<String, Int> {
        val transcript = fitTranscript(app, projectId, transcriptOverride ?: transcriptFor(app, projectId, folder))
        if (transcript.isBlank() && myNotes.isBlank()) throw IllegalStateException("Nothing was heard or noted in this meeting.")
        val sections = noteTemplates[template] ?: noteTemplates.getValue("General")
        val context = projectContext(app, projectId, if (app.runner.chatIsOnDevice(projectId)) 800 else 4_000)
        val system = """
            You turn a meeting into excellent notes, like Granola. British English, concise, no waffle, never invent facts.
            1. Start with "# $title" and one line: date and who seemed to be there (if known).
            2. If the user wrote their own notes, they are the backbone: keep every one of their points, in their order and words,
               as headings or bullets, and add the supporting detail from the transcript as indented sub-bullets beneath each.
            3. Then cover these sections (skip any with nothing to say): $sections.
            4. Add "## ⚠️ Watch out" for anything that contradicts the project background or earlier decisions (skip if none).
            5. End with "## Action items" as lines like "- [ ] task — owner — due date" (owner/date only if said).
        """.trimIndent()
        val user = buildString {
            if (context.isNotBlank()) append("Project background:\n$context\n\n")
            if (agenda.isNotBlank()) append("Agenda:\n$agenda\n\n")
            append("My notes:\n${myNotes.ifBlank { "(none: write the notes from the transcript)" }}\n\n")
            append("Transcript:\n${transcript.ifBlank { "(no transcript)" }}")
        }
        val notes = app.runner.complete(system, user, "meeting", projectId, maxTokens = 4_000).trim()
        withContext(Dispatchers.IO) { app.files.write(projectId, "$folder/notes.md", notes + "\n") }
        // Action items become project tasks.
        val existing = app.db.tasks().forProject(projectId).map { it.title.lowercase() }.toMutableSet()
        var created = 0
        MeetingActions.parse(notes).forEach { a ->
            if (existing.add(a.task.lowercase())) {
                app.db.tasks().insert(TaskItem(projectId = projectId, title = a.task, owner = a.owner, due = a.due, source = title))
                created++
            }
        }
        return notes to created
    }

    /** Ask anything about a meeting (during it or after), answered from the notes and transcript. */
    suspend fun ask(app: CoworkerApp, projectId: Long, folder: String?, question: String, liveTranscript: String? = null, notes: String = ""): String {
        val onDevice = app.runner.chatIsOnDevice(projectId)
        val transcript = if (liveTranscript != null) {
            // During the meeting: answer fast from the recent conversation (one AI call, never a pass over everything).
            liveTranscript.takeLast(if (onDevice) 6_000 else 60_000)
        } else fitTranscript(app, projectId, folder?.let { transcriptFor(app, projectId, it) }.orEmpty())
        val saved = notes.ifBlank { folder?.let { runCatching { app.files.read(projectId, "$it/notes.md", 20_000) }.getOrDefault("") }.orEmpty() }
        return app.runner.complete(
            "Answer questions about a meeting using its notes and transcript, plus the project background. Be brief and specific; say if it wasn't discussed.",
            "Project background:\n${projectContext(app, projectId, 1_500)}\n\nNotes:\n$saved\n\nTranscript:\n$transcript\n\nQuestion: $question",
            "meeting", projectId, maxTokens = 1_200,
        ).trim()
    }
}
