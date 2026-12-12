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
        "Search this project's whole history by meaning: files (notes, transcripts, minutes), past chat messages and tasks. " +
            "Returns the most relevant passages.",
        schema("query" to "What you're looking for, in plain words", required = listOf("query")),
    ) { args -> ProjectSearch.search(app, projectId, args.arg("query")) },
)

/** Export Markdown files as PDF/Word and share files with other apps. */
fun documentTools(app: CoworkerApp, projectId: Long): List<AgentTool> = brandTools(app, projectId) + listOf(
    tool(
        "export_document",
        "Convert a Markdown file in the project (notes, minutes, reports, fit/gap tables, DITL) into a PDF, Word document or web page, styled with the project's brand pack.",
        schema(
            "path" to "Markdown file to convert, e.g. meetings/x/notes.md",
            "format" to "pdf, docx or html",
            "title" to "Optional document title",
            required = listOf("path", "format"),
        ),
    ) { args ->
        val path = args.arg("path")
        val md = app.files.read(projectId, path, 500_000)
        val base = path.substringAfterLast('/').substringBeforeLast('.')
        val title = args.optArg("title") ?: base.replace('_', ' ').replace('-', ' ')
        val brand = com.asd.coworker.data.BrandStore.forProject(app, projectId)
        val logo = com.asd.coworker.data.BrandStore.logoFile(app, brand)
        val out = when (args.arg("format").lowercase()) {
            "docx", "word" -> "exports/$base.docx".also { app.files.writeBytes(projectId, it, com.asd.coworker.data.Exporter.toDocx(md, title, brand, logo)) }
            "html", "web" -> "exports/$base.html".also { app.files.write(projectId, it, com.asd.coworker.data.Exporter.toHtml(md, title, brand, logo)) }
            else -> "exports/$base.pdf".also { com.asd.coworker.data.Exporter.toPdf(md, title, app.files.resolve(projectId, it), brand, logo) }
        }
        "Created $out${brand?.let { " in the ${it.name} brand" } ?: ""}. Use share_file to send it."
    },
    tool(
        "share_file",
        "Open the share sheet for a project file so the user can send it (email, WhatsApp, Teams, Drive…).",
        schema("path" to "Project file path", required = listOf("path")),
    ) { args ->
        val file = app.files.resolve(projectId, args.arg("path"))
        require(file.isFile) { "No such file" }
        com.asd.coworker.data.Exporter.share(app, file)
        "Share sheet opened for ${file.name}."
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


/** Ranked search over a project's passages: BM25 on the phone, re-ranked by meaning with embeddings when an OpenAI key is set. */
object ProjectSearch {
    private data class Doc(val source: String, val text: String)

    private fun stem(w: String): String = when {
        w.length > 5 && w.endsWith("ing") -> w.dropLast(3)
        w.length > 4 && w.endsWith("ed") -> w.dropLast(2)
        w.length > 4 && w.endsWith("es") -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") -> w.dropLast(1)
        else -> w
    }

    private val stop = setOf("the", "and", "for", "with", "that", "this", "what", "about", "from", "have", "was", "were", "are", "did", "does", "you", "our", "they")

    private fun terms(text: String) = Regex("[a-z0-9]+").findAll(text.lowercase()).map { it.value }.filter { it.length > 2 && it !in stop }.map(::stem).toList()

    private suspend fun docs(app: CoworkerApp, projectId: Long): List<Doc> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Doc>()
        for (path in app.files.list(projectId)) {
            if (Media.isImage(path) || Media.isVideo(path) || Media.isPdf(path) || path.endsWith(".m4a") || path.endsWith(".docx")) continue
            val file = app.files.resolve(projectId, path)
            if (file.length() > 3_000_000) continue
            val text = runCatching { file.readText() }.getOrNull() ?: continue
            text.split(Regex("\\n\\s*\\n")).flatMap { it.chunked(700) }.filter { it.isNotBlank() }
                .forEach { out += Doc(path, it.trim()) }
        }
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.UK)
        app.db.messages().list(projectId).filter { (it.role == "USER" || it.role == "ASSISTANT") && it.text.isNotBlank() }
            .forEach { m -> out += Doc("chat ${fmt.format(Date(m.createdAt))} (${m.role.lowercase()})", m.text.take(1_200)) }
        app.db.tasks().forProject(projectId).forEach { out += Doc("task", formatTask(it) + " " + it.details) }
        out
    }

    suspend fun search(app: CoworkerApp, projectId: Long, query: String): String {
        val all = docs(app, projectId)
        if (all.isEmpty()) return "This project has nothing to search yet."
        val q = terms(query).ifEmpty { listOf(query.lowercase()) }
        // BM25
        val tokenized = all.map { terms(it.text) }
        val avg = tokenized.map { it.size }.average().coerceAtLeast(1.0)
        val df = q.associateWith { t -> tokenized.count { t in it } }
        val n = all.size
        val scored = all.indices.map { i ->
            val toks = tokenized[i]
            val score = q.sumOf { t ->
                val tf = toks.count { it == t }.toDouble()
                if (tf == 0.0) 0.0 else {
                    val idf = kotlin.math.ln(1 + (n - df.getValue(t) + 0.5) / (df.getValue(t) + 0.5))
                    idf * (tf * 2.2) / (tf + 1.2 * (0.25 + 0.75 * toks.size / avg))
                }
            }
            i to score
        }.sortedByDescending { it.second }
        var top = scored.take(40).filter { it.second > 0 }.map { it.first }
        // Re-rank by meaning when embeddings are available (also finds passages with different wording).
        val reranked = runCatching { embedRerank(app, query, all, (top + scored.drop(40).take(40).map { it.first }).distinct()) }.getOrNull()
        if (reranked != null) top = reranked
        if (top.isEmpty()) return "Nothing found for \"$query\"."
        return top.take(8).joinToString("\n\n") { i -> "[${all[i].source}] ${all[i].text.take(500)}" }
    }

    private suspend fun embedRerank(app: CoworkerApp, query: String, all: List<Doc>, candidates: List<Int>): List<Int>? {
        val openai = app.settings.provider(com.asd.coworker.settings.ProviderKind.OPENAI)
        if (openai.apiKey.isBlank() || candidates.isEmpty()) return null
        val inputs = listOf(query) + candidates.map { all[it].text.take(1_000) }
        val body = kotlinx.serialization.json.buildJsonObject {
            put("model", kotlinx.serialization.json.JsonPrimitive("text-embedding-3-small"))
            put("input", kotlinx.serialization.json.JsonArray(inputs.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }
        val res = com.asd.coworker.ai.Http.postJson("${openai.baseUrl}/embeddings", mapOf("Authorization" to "Bearer ${openai.apiKey}"), body)
        val vectors = (res["data"] as kotlinx.serialization.json.JsonArray).map { el ->
            ((el as kotlinx.serialization.json.JsonObject)["embedding"] as kotlinx.serialization.json.JsonArray)
                .map { (it as kotlinx.serialization.json.JsonPrimitive).content.toDouble() }
        }
        val qv = vectors.first()
        fun cos(a: List<Double>, b: List<Double>): Double {
            var d = 0.0; var na = 0.0; var nb = 0.0
            for (k in a.indices) { d += a[k] * b[k]; na += a[k] * a[k]; nb += b[k] * b[k] }
            return d / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb) + 1e-9)
        }
        return candidates.mapIndexed { j, idx -> idx to cos(qv, vectors[j + 1]) }.sortedByDescending { it.second }.map { it.first }
    }
}


/** Brand packs: see, design and apply brands. */
fun brandTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "brand_info",
        "Show the brand pack used for this project's outputs and list all saved brands.",
        schema(),
    ) {
        val all = com.asd.coworker.data.BrandStore.load(app)
        val active = com.asd.coworker.data.BrandStore.forProject(app, projectId)
        buildString {
            append(active?.let { "Active brand: ${it.name} (primary ${it.primary}, secondary ${it.secondary}, accent ${it.accent}, fonts ${it.headingFont}/${it.bodyFont}). Voice: ${it.voice}" }
                ?: "No brand applies to this project.")
            append("\nSaved brands: ${all.joinToString { it.name }.ifBlank { "none" }}")
        }
    },
    tool(
        "design_brand",
        "Create or refine a brand pack with AI from a description and optionally a website; saves it and can make it this project's brand.",
        schema(
            "name" to "Brand name",
            "description" to "What the brand is and how it should feel",
            "website" to "Optional website to take colours and fonts from",
            "apply" to "yes to use it for this project",
            required = listOf("name", "description"),
        ),
    ) { args ->
        val store = com.asd.coworker.data.BrandStore
        val existing = store.load(app).firstOrNull { it.name.equals(args.arg("name"), true) }
        val hints = args.optArg("website")?.let { runCatching { store.websiteHints(it) }.getOrDefault("") }.orEmpty()
        val brand = store.buildWithAi(app, existing ?: com.asd.coworker.data.BrandPack(name = args.arg("name")), args.arg("description"), hints)
        store.save(app, brand)
        if (args.optArg("apply")?.lowercase()?.startsWith("y") == true) store.setProjectChoice(app, projectId, brand.id)
        "Saved brand ${brand.name}: primary ${brand.primary}, secondary ${brand.secondary}, accent ${brand.accent}, fonts ${brand.headingFont}/${brand.bodyFont}. " +
            "Voice: ${brand.voice}. Add a logo in Settings → Brand packs."
    },
    tool(
        "set_project_brand",
        "Choose which saved brand pack this project's documents use (or 'none').",
        schema("brand" to "Brand name, or none", required = listOf("brand")),
    ) { args ->
        val name = args.arg("brand")
        if (name.equals("none", true)) { com.asd.coworker.data.BrandStore.setProjectChoice(app, projectId, "none"); return@tool "This project now uses no brand." }
        val b = com.asd.coworker.data.BrandStore.load(app).firstOrNull { it.name.equals(name, true) } ?: return@tool "No brand called $name."
        com.asd.coworker.data.BrandStore.setProjectChoice(app, projectId, b.id)
        "This project now uses the ${b.name} brand."
    },
)
