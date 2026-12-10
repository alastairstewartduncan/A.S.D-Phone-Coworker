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
