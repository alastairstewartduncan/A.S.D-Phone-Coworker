package com.asd.coworker.agent

import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.Http
import com.asd.coworker.ai.ToolSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** A tool the agent can call. Phase 2 adds MCP servers and skills alongside these. */
class AgentTool(
    val spec: ToolSpec,
    private val block: suspend (JsonObject) -> String,
) {
    suspend fun run(args: JsonObject): String = block(args)
}

internal fun schema(vararg props: Pair<String, String>, required: List<String> = emptyList()): JsonObject =
    buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            props.forEach { (name, description) ->
                putJsonObject(name) {
                    put("type", "string")
                    put("description", description)
                }
            }
        }
        putJsonArray("required") { required.forEach { add(it) } }
    }

internal fun JsonObject.arg(name: String): String =
    (this[name] as? JsonPrimitive)?.contentOrNull ?: throw IllegalArgumentException("Missing argument: $name")

internal fun JsonObject.optArg(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun tool(name: String, description: String, schema: JsonObject, block: suspend (JsonObject) -> String) =
    AgentTool(ToolSpec(name, description, schema), block)

/** Built-in phone tools, scoped to one project's folder. Nothing here deletes or sends anything. */
fun defaultTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "get_datetime",
        "Get the current local date, time and time zone on the phone.",
        schema(),
    ) {
        ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm:ss VV"))
    },
    tool(
        "list_files",
        "List every file saved in the current project, as relative paths.",
        schema(),
    ) {
        app.files.list(projectId).joinToString("\n").ifEmpty { "(no files yet)" }
    },
    tool(
        "read_file",
        "Read a text file from the current project.",
        schema("path" to "Relative path, e.g. notes/meeting.md", required = listOf("path")),
    ) { args ->
        app.files.read(projectId, args.arg("path"))
    },
    tool(
        "write_file",
        "Create or overwrite a text file in the current project. Use Markdown (.md) for notes and reports.",
        schema(
            "path" to "Relative path, e.g. reports/summary.md",
            "content" to "Full file content",
            required = listOf("path", "content"),
        ),
    ) { args ->
        val path = args.arg("path")
        val content = args.arg("content")
        app.files.write(projectId, path, content)
        "Saved ${content.length} characters to $path"
    },
    tool(
        "append_file",
        "Append text to the end of a file in the current project (creates it if missing). Good for logs and running notes.",
        schema(
            "path" to "Relative path",
            "content" to "Text to append",
            required = listOf("path", "content"),
        ),
    ) { args ->
        val path = args.arg("path")
        val content = args.arg("content")
        app.files.append(projectId, path, content)
        "Appended ${content.length} characters to $path"
    },
    tool(
        "http_get",
        "Fetch a web page or API URL over HTTPS and return its text (HTML is stripped, long pages are truncated).",
        schema(
            "url" to "Full http(s) URL",
            "max_chars" to "Optional maximum characters to return (default 20000)",
            required = listOf("url"),
        ),
    ) { args ->
        val url = args.arg("url")
        require(url.startsWith("https://") || url.startsWith("http://")) { "Only http(s) URLs are allowed" }
        val max = args.optArg("max_chars")?.toIntOrNull()?.coerceIn(1000, 100_000) ?: 20_000
        Http.getText(url, max)
    },
)
