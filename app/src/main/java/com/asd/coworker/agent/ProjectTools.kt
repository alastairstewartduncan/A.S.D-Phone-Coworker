package com.asd.coworker.agent

import com.asd.coworker.CoworkerApp
import com.asd.coworker.data.Media
import com.asd.coworker.data.TaskItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatTask(t: TaskItem): String = buildString {
    append("#${t.id} ")
    append(if (t.status == TaskItem.STATUS_DONE) "[done] " else "[open] ")
    append(t.title)
    val meta = listOfNotNull(t.owner.ifBlank { null }, t.due.ifBlank { null }?.let { "due $it" }, t.source.ifBlank { null })
    if (meta.isNotEmpty()) append(" (${meta.joinToString(", ")})")
}

/** Tasks for the current project, plus search across everything the project holds. */
fun projectTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "add_task",
        "Add a task to the current project's task list (e.g. an action from a meeting).",
        schema(
            "title" to "Short task description",
            "owner" to "Optional person responsible",
            "due" to "Optional due date yyyy-MM-dd",
            "details" to "Optional context",
            "source" to "Optional origin, e.g. 'meeting 2026-12-10'",
            required = listOf("title"),
        ),
    ) { args ->
        val existing = app.db.tasks().forProject(projectId)
        val title = args.arg("title").trim()
        existing.firstOrNull { it.status == TaskItem.STATUS_OPEN && it.title.equals(title, ignoreCase = true) }?.let {
            return@tool "Already on the list: ${formatTask(it)}"
        }
        val id = app.db.tasks().insert(
            TaskItem(
                projectId = projectId, title = title,
                owner = args.optArg("owner").orEmpty(), due = args.optArg("due").orEmpty(),
                details = args.optArg("details").orEmpty(), source = args.optArg("source") ?: "chat",
            )
        )
        "Added task #$id: $title"
    },
    tool(
        "list_tasks",
        "List the current project's tasks.",
        schema("status" to "open (default), done or all"),
    ) { args ->
        val which = args.optArg("status")?.lowercase() ?: "open"
        app.db.tasks().forProject(projectId)
            .filter { which == "all" || (which == "done") == (it.status == TaskItem.STATUS_DONE) }
            .joinToString("\n") { formatTask(it) }
            .ifEmpty { "No $which tasks." }
    },
    tool(
        "update_task",
        "Update a task by id: mark it done or reopen it, or change its title, owner or due date.",
        schema(
            "id" to "Task id number",
            "status" to "Optional: done or open",
            "title" to "Optional new title",
            "owner" to "Optional new owner",
            "due" to "Optional new due date yyyy-MM-dd",
            required = listOf("id"),
        ),
    ) { args ->
        val id = args.arg("id").trimStart('#').toLongOrNull() ?: error("id must be a number")
        val t = app.db.tasks().get(id)?.takeIf { it.projectId == projectId } ?: error("No task #$id in this project")
        val updated = t.copy(
            status = when (args.optArg("status")?.lowercase()) {
                "done" -> TaskItem.STATUS_DONE
                "open" -> TaskItem.STATUS_OPEN
                else -> t.status
            },
            title = args.optArg("title") ?: t.title,
            owner = args.optArg("owner") ?: t.owner,
            due = args.optArg("due") ?: t.due,
        )
        app.db.tasks().update(updated)
        "Updated: ${formatTask(updated)}"
    },
    tool(
        "search_project",
        "Search this project's whole history: files (notes, transcripts, minutes), past chat messages and tasks.",
        schema("query" to "Words to look for", required = listOf("query")),
    ) { args ->
        val q = args.arg("query").trim()
        val words = q.lowercase().split(Regex("\\s+")).filter { it.length > 2 }.ifEmpty { listOf(q.lowercase()) }
        fun hit(text: String) = words.all { text.lowercase().contains(it) } || text.contains(q, ignoreCase = true)
        withContext(Dispatchers.IO) {
            val out = StringBuilder()
            val fileHits = mutableListOf<String>()
            for (path in app.files.list(projectId)) {
                if (Media.isImage(path) || Media.isVideo(path) || Media.isPdf(path) || path.endsWith(".m4a")) continue
                val file = app.files.resolve(projectId, path)
                if (file.length() > 2_000_000) continue
                file.readLines().forEachIndexed { i, line ->
                    if (fileHits.size < 30 && hit(line)) fileHits += "$path:${i + 1}: ${line.trim().take(200)}"
                }
            }
            if (fileHits.isNotEmpty()) out.append("Files:\n").append(fileHits.joinToString("\n")).append("\n\n")
            val fmt = SimpleDateFormat("d MMM yyyy", Locale.UK)
            val msgs = app.db.messages().list(projectId)
                .filter { (it.role == "USER" || it.role == "ASSISTANT") && hit(it.text) }
                .takeLast(15)
            if (msgs.isNotEmpty()) {
                out.append("Chat history:\n")
                msgs.forEach { m -> out.append("${fmt.format(Date(m.createdAt))} ${m.role.lowercase()}: ${m.text.take(300).replace('\n', ' ')}\n") }
                out.append("\n")
            }
            val tasks = app.db.tasks().forProject(projectId).filter { hit(it.title + " " + it.details + " " + it.owner) }
            if (tasks.isNotEmpty()) out.append("Tasks:\n").append(tasks.joinToString("\n") { formatTask(it) })
            out.toString().ifBlank { "Nothing found for \"$q\"." }
        }
    },
)

/** A compact picture of the project for the agent: instructions, knowledge file, open tasks and recent meetings. */
suspend fun projectContext(app: CoworkerApp, projectId: Long, maxChars: Int): String = withContext(Dispatchers.IO) {
    val sb = StringBuilder()
    val knowledge = runCatching { app.files.read(projectId, "context.md", maxChars / 2) }.getOrNull()
    if (!knowledge.isNullOrBlank()) {
        sb.appendLine("Project knowledge (context.md: key facts, decisions, people):")
        sb.appendLine(knowledge.trim())
        sb.appendLine()
    }
    val open = app.db.tasks().forProject(projectId).filter { it.status == TaskItem.STATUS_OPEN }
    if (open.isNotEmpty()) {
        sb.appendLine("Open tasks (${open.size}):")
        open.take(25).forEach { sb.appendLine("- ${formatTask(it)}") }
        sb.appendLine()
    }
    val meetings = app.files.list(projectId).filter { it.startsWith("meetings/") && (it.endsWith("notes.md") || it.endsWith("transcript.md")) }
    if (meetings.isNotEmpty()) {
        sb.appendLine("Meeting records (read or search them for history): ${meetings.takeLast(10).joinToString()}")
    }
    sb.toString().take(maxChars)
}
