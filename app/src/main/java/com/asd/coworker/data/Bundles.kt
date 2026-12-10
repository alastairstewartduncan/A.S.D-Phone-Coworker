package com.asd.coworker.data

import android.net.Uri
import com.asd.coworker.CoworkerApp
import com.asd.coworker.agent.decodeSteps
import com.asd.coworker.templates.AgentSpec
import com.asd.coworker.templates.SkillSpec
import com.asd.coworker.templates.Template
import com.asd.coworker.templates.TemplateStore
import com.asd.coworker.templates.WorkflowSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class TaskSpec(val title: String, val details: String, val owner: String, val due: String, val status: String, val source: String)

/** Everything needed to recreate a project on another phone. */
@Serializable
data class ProjectBundle(
    val format: Int = 1,
    val name: String,
    val instructions: String,
    val kind: String,
    val agent: AgentSpec? = null,
    val skills: List<SkillSpec> = emptyList(),
    val workflows: List<WorkflowSpec> = emptyList(),
    val tasks: List<TaskSpec> = emptyList(),
)

/** Share a project (with its agent, skills, workflows, tasks and files) or a template as a single file. */
object Bundles {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    suspend fun exportProject(app: CoworkerApp, projectId: Long, includeFiles: Boolean = true): File = withContext(Dispatchers.IO) {
        val p = app.db.projects().get(projectId) ?: error("Project not found")
        val agent = p.agentId?.let { app.db.agents().get(it) }
        val skillIds = (decodeIds(p.skillIds) + decodeIds(agent?.skillIds)).distinct()
        val bundle = ProjectBundle(
            name = p.name, instructions = p.instructions, kind = p.kind,
            agent = agent?.let { AgentSpec(it.name, it.description, it.instructions, decodeMap(it.toolAccess)) },
            skills = if (skillIds.isEmpty()) emptyList() else app.db.skills().byIds(skillIds).map { SkillSpec(it.name, it.description, it.content) },
            workflows = app.db.workflows().all().filter { it.projectId == projectId }.map { WorkflowSpec(it.name, decodeSteps(it.stepsJson), it.onWidget) },
            tasks = app.db.tasks().forProject(projectId).map { TaskSpec(it.title, it.details, it.owner, it.due, it.status, it.source) },
        )
        val safe = p.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-').ifBlank { "project" }
        val out = File(app.cacheDir, "share/$safe.asdproject").apply { parentFile?.mkdirs() }
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("project.json")); zip.write(json.encodeToString(ProjectBundle.serializer(), bundle).toByteArray()); zip.closeEntry()
            if (includeFiles) {
                val root = app.files.root(projectId)
                root.walkTopDown().filter { it.isFile && !it.relativeTo(root).path.startsWith(".history") }.forEach { f ->
                    zip.putNextEntry(ZipEntry("files/" + f.relativeTo(root).path))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        out
    }

    suspend fun exportTemplate(app: CoworkerApp, template: Template): File = withContext(Dispatchers.IO) {
        val out = File(app.cacheDir, "share/${template.title.replace(Regex("[^A-Za-z0-9]"), "-")}.asdtemplate.json").apply { parentFile?.mkdirs() }
        out.writeText(json.encodeToString(Template.serializer(), template))
        out
    }

    /** Imports a .asdproject (new project) or .asdtemplate.json (added to My templates). Returns a description. */
    suspend fun import(app: CoworkerApp, uri: Uri): Pair<String, Long?> = withContext(Dispatchers.IO) {
        val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't read the file")
        if (bytes.size > 1 && bytes[0] == '{'.code.toByte()) {
            val t = json.decodeFromString(Template.serializer(), bytes.toString(Charsets.UTF_8))
            val mine = t.copy(id = "custom_${System.currentTimeMillis()}", custom = true, category = "My templates")
            TemplateStore.addCustom(app, mine)
            return@withContext "Added template \"${t.title}\" to your templates" to null
        }
        var bundle: ProjectBundle? = null
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (!e.isDirectory) {
                    val data = zip.readBytes()
                    when {
                        e.name == "project.json" -> bundle = json.decodeFromString(ProjectBundle.serializer(), data.toString(Charsets.UTF_8))
                        e.name.startsWith("files/") && !e.name.contains("..") -> files[e.name.removePrefix("files/")] = data
                    }
                }
                e = zip.nextEntry
            }
        }
        val b = bundle ?: error("That isn't an A.S.D Coworker project file")
        val template = Template(
            id = "import", title = b.name, emoji = "📦", description = "", category = "Imported",
            agent = b.agent, skills = b.skills, workflows = b.workflows, projectInstructions = b.instructions,
        )
        val id = TemplateStore.install(app, template, asChat = b.kind == Project.KIND_CHAT)
        b.tasks.forEach { t ->
            app.db.tasks().insert(TaskItem(projectId = id, title = t.title, details = t.details, owner = t.owner, due = t.due, status = t.status, source = t.source))
        }
        files.forEach { (path, data) -> runCatching { app.files.writeBytes(id, path, data) } }
        "Imported \"${b.name}\" with ${b.tasks.size} tasks and ${files.size} files" to id
    }
}
