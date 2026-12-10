package com.asd.coworker.agent

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.Http
import com.asd.coworker.ai.ImageData
import com.asd.coworker.ai.ToolSpec
import com.asd.coworker.data.AgentProfile
import com.asd.coworker.data.Media
import com.asd.coworker.data.Skill
import com.asd.coworker.data.decodeIds
import com.asd.coworker.data.encodeIds
import com.asd.coworker.data.encodeMap
import com.asd.coworker.settings.ToolAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Lets the agent pull in a skill's full instructions only when it needs them. */
fun skillTools(skills: List<Skill>): List<AgentTool> = if (skills.isEmpty()) emptyList() else listOf(
    tool(
        "use_skill",
        "Load the full instructions of one of your skills. Do this before a task the skill covers.",
        schema("name" to "Skill name", required = listOf("name")),
    ) { args ->
        val name = args.arg("name")
        val skill = skills.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: skills.firstOrNull { it.name.contains(name, ignoreCase = true) }
        skill?.let { "# ${it.name}\n\n${it.content}" }
            ?: "No skill called \"$name\". Available: ${skills.joinToString { it.name }}"
    },
)

private fun csv(value: String?): List<String> =
    value?.split(',', '\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

/** Chat tools for building agents and skills and attaching them to the current project. */
fun builderTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "create_skill",
        "Save a reusable skill: instructions for a kind of task, loaded when relevant.",
        schema(
            "name" to "Short skill name",
            "description" to "One sentence: when to use this skill",
            "content" to "Full step-by-step instructions in Markdown",
            required = listOf("name", "description", "content"),
        ),
    ) { args ->
        val id = app.db.skills().insert(Skill(name = args.arg("name").trim(), description = args.arg("description").trim(), content = args.arg("content")))
        "Saved skill \"${args.arg("name")}\" (id $id). It's under Agents & skills; attach it to a project or agent to use it."
    },
    tool(
        "create_agent",
        "Save a reusable agent profile with its own instructions, skills and tool permissions.",
        schema(
            "name" to "Agent name",
            "description" to "One line: what this agent is for",
            "instructions" to "System instructions: role, tone, how to work",
            "skills" to "Optional comma-separated names of existing skills to give it",
            "ask_tools" to "Optional comma-separated tool names that need the user's approval",
            "off_tools" to "Optional comma-separated tool names it must not use",
            required = listOf("name", "instructions"),
        ),
    ) { args ->
        val allSkills = app.db.skills().all()
        val skillIds = csv(args.optArg("skills")).mapNotNull { n -> allSkills.firstOrNull { it.name.equals(n, true) }?.id }
        val access = csv(args.optArg("ask_tools")).associateWith { ToolAccess.ASK.name } +
            csv(args.optArg("off_tools")).associateWith { ToolAccess.OFF.name }
        val id = app.db.agents().insert(
            AgentProfile(
                name = args.arg("name").trim(),
                description = args.optArg("description").orEmpty(),
                instructions = args.arg("instructions"),
                skillIds = encodeIds(skillIds),
                toolAccess = encodeMap(access),
            )
        )
        "Saved agent \"${args.arg("name")}\" (id $id) with ${skillIds.size} skills. Use attach_to_project or the project menu to use it."
    },
    tool(
        "attach_to_project",
        "Use an agent and/or add skills in the current project's chat.",
        schema(
            "agent" to "Optional agent name to use for this project (or 'none' for the default assistant)",
            "skills" to "Optional comma-separated skill names to add to this project",
        ),
    ) { args ->
        val project = app.db.projects().get(projectId) ?: error("Project not found")
        var updated = project
        val notes = mutableListOf<String>()
        args.optArg("agent")?.let { name ->
            if (name.equals("none", true)) {
                updated = updated.copy(agentId = null); notes += "Using the default assistant"
            } else {
                val agent = app.db.agents().all().firstOrNull { it.name.equals(name, true) } ?: error("No agent called \"$name\"")
                updated = updated.copy(agentId = agent.id); notes += "Agent set to ${agent.name}"
            }
        }
        val names = csv(args.optArg("skills"))
        if (names.isNotEmpty()) {
            val all = app.db.skills().all()
            val found = names.mapNotNull { n -> all.firstOrNull { it.name.equals(n, true) } }
            updated = updated.copy(skillIds = encodeIds(decodeIds(updated.skillIds) + found.map { it.id }))
            notes += "Added skills: ${found.joinToString { it.name }.ifEmpty { "none found" }}"
        }
        app.db.projects().update(updated)
        notes.joinToString(". ").ifEmpty { "Nothing changed." } + ". Takes effect from the next message."
    },
)

/**
 * Tools for images: look at a saved photo/video and copy recent gallery photos into the project.
 * [vision] asks the current model about some images.
 */
fun mediaTools(
    app: CoworkerApp,
    projectId: Long,
    vision: suspend (List<ImageData>, String) -> String,
): List<AgentTool> = listOf(
    tool(
        "look_at_image",
        "Look at a photo or video saved in the project and answer a question about it.",
        schema(
            "path" to "Project path, e.g. media/photo_123.jpg",
            "question" to "What to look for (default: describe it)",
            required = listOf("path"),
        ),
    ) { args ->
        val file = app.files.resolve(projectId, args.arg("path"))
        require(file.isFile) { "No such file: ${args.arg("path")}" }
        val images = withContext(Dispatchers.IO) { Media.forModel(file) }
        require(images.isNotEmpty()) { "That file isn't a photo or video I can read" }
        vision(images, args.optArg("question") ?: "Describe this in detail.")
    },
    tool(
        "recent_photos",
        "Copy the most recent photos from the phone's gallery into the project so you can look at them.",
        schema("count" to "How many (1-10, default 3)"),
    ) { args ->
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(app, permission) != PackageManager.PERMISSION_GRANTED) {
            return@tool "Photo access isn't allowed yet. Ask the user to open Settings → Phone access → Allow photos."
        }
        val count = args.optArg("count")?.toIntOrNull()?.coerceIn(1, 10) ?: 3
        withContext(Dispatchers.IO) {
            val saved = mutableListOf<String>()
            app.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN),
                null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                while (c.moveToNext() && saved.size < count) {
                    val id = c.getLong(0)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                    val path = "media/gallery_$id.jpg"
                    app.files.writeBytes(projectId, path, bytes)
                    saved += path
                }
            }
            if (saved.isEmpty()) "No photos found." else "Copied into the project:\n" + saved.joinToString("\n") +
                "\nUse look_at_image on any of them."
        }
    },
)

/** Every tool name the user can set access for. */
fun allToolSpecs(app: CoworkerApp): List<ToolSpec> =
    (defaultTools(app, 0) + phoneTools(app, 0) + workflowTools(app, 0) + builderTools(app, 0) + mediaTools(app, 0) { _, _ -> "" } + memoryTools(app) + projectTools(app, 0) + deviceTools(app, 0) + travelTools(app, 0) + documentTools(app, 0) +
        com.asd.coworker.work.screenTools(app) + teamToolSpecs())
        .map { it.spec }

data class AgentDraft(
    val name: String,
    val description: String,
    val instructions: String,
    val access: Map<String, ToolAccess>,
)

data class SkillDraft(val name: String, val description: String, val content: String)

/** Uses the chat model to write agents and skills from a one-line idea. */
object Drafting {
    private fun extractJson(text: String): JsonObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { Http.json.parseToJsonElement(text.substring(start, end + 1)).jsonObject }.getOrNull()
    }

    private fun JsonObject.s(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.list(key: String) =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    suspend fun agent(app: CoworkerApp, idea: String): AgentDraft {
        val tools = allToolSpecs(app).joinToString("\n") { "- ${it.name}: ${it.description}" }
        val reply = app.runner.complete(
            system = "You design AI agent profiles for a phone assistant app. Reply with ONLY a JSON object: " +
                "{\"name\": short name, \"description\": one line, \"instructions\": detailed system instructions " +
                "(role, goals, tone, step-by-step way of working, what to save to files), " +
                "\"ask_tools\": [tool names that should need approval], \"off_tools\": [tool names it should never use]}.\n" +
                "Available tools:\n$tools",
            user = "Create an agent for: $idea",
        )
        val json = extractJson(reply)
            ?: return AgentDraft("", "", reply.trim(), emptyMap())
        val access = json.list("ask_tools").associateWith { ToolAccess.ASK } + json.list("off_tools").associateWith { ToolAccess.OFF }
        return AgentDraft(json.s("name"), json.s("description"), json.s("instructions"), access)
    }

    suspend fun skill(app: CoworkerApp, idea: String): SkillDraft {
        val reply = app.runner.complete(
            system = "You write skills for an AI agent: reusable instructions for one kind of task. Reply with ONLY a JSON " +
                "object: {\"name\": short name, \"description\": one sentence saying when to use it, \"content\": the full " +
                "skill in Markdown with clear numbered steps, inputs needed, output format and an example}.",
            user = "Write a skill for: $idea",
        )
        val json = extractJson(reply) ?: return SkillDraft("", "", reply.trim())
        return SkillDraft(json.s("name"), json.s("description"), json.s("content"))
    }

    /** Parses a SKILL.md (YAML front matter with name/description, then the body). */
    fun parseSkillMd(text: String, fallbackName: String): SkillDraft {
        val match = Regex("^---\\s*\\n(.*?)\\n---\\s*\\n?(.*)$", RegexOption.DOT_MATCHES_ALL).find(text.trimStart())
            ?: return SkillDraft(fallbackName, "", text)
        val front = match.groupValues[1]
        fun field(key: String) = Regex("^$key:\\s*(.*)$", RegexOption.MULTILINE).find(front)?.groupValues?.get(1)?.trim()?.trim('"', '\'').orEmpty()
        return SkillDraft(field("name").ifBlank { fallbackName }, field("description"), match.groupValues[2].trim())
    }
}

/** Specs for the team tools (for the tool access list). */
fun teamToolSpecs(): List<AgentTool> = listOf(
    tool("ask_agent", "Hand a task to another of your agents and get its result.", schema("agent" to "Agent", "task" to "Task")) { "" },
    tool("ask_agents", "Run several agents at once on different tasks.", schema("tasks" to "agent | task per line")) { "" },
)
