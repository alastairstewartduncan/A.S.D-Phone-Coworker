package com.asd.coworker.ai

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.util.Base64
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** A Gemma 4 model file that can run on the phone with LiteRT-LM. */
data class GemmaModel(val id: String, val name: String, val file: String, val size: String, val repo: String, val note: String) {
    val url get() = "https://huggingface.co/litert-community/$repo/resolve/main/$file"
}

/** Downloads, imports and keeps track of Gemma 4 model files (Apache 2.0, from Google's LiteRT community on Hugging Face). */
object GemmaModels {
    val all = listOf(
        GemmaModel("gemma-4-e2b", "Gemma 4 E2B", "gemma-4-E2B-it.litertlm", "2.6 GB", "gemma-4-E2B-it-litert-lm",
            "Faster and lighter on battery: everyday chat, phone actions, summaries"),
        GemmaModel("gemma-4-e4b", "Gemma 4 E4B", "gemma-4-E4B-it.litertlm", "3.7 GB", "gemma-4-E4B-it-litert-lm",
            "Better answers and reasoning; a little slower"),
    )

    fun dir(context: Context) = File(context.getExternalFilesDir(null), "models").apply { mkdirs() }
    private fun prefs(context: Context) = context.getSharedPreferences("gemma", Context.MODE_PRIVATE)
    fun byId(id: String) = all.firstOrNull { it.id.equals(id, true) } ?: all.first()

    /** The model file if it has finished downloading. */
    fun file(context: Context, id: String): File? {
        val m = byId(id)
        if (activeDownloads(context).containsKey(m.id)) return null
        return File(dir(context), m.file).takeIf { it.exists() && it.length() > 100_000_000 }
    }

    fun downloaded(context: Context) = all.filter { file(context, it.id) != null }

    /** The best downloaded model (E4B if present, otherwise E2B), or null. */
    fun preferred(context: Context): GemmaModel? =
        prefs(context).getString("preferred", null)?.let { id -> downloaded(context).firstOrNull { it.id == id } }
            ?: downloaded(context).lastOrNull()

    fun setPreferred(context: Context, id: String) = prefs(context).edit().putString("preferred", id).apply()

    fun download(context: Context, model: GemmaModel, mobileData: Boolean) {
        val target = File(dir(context), model.file)
        if (target.exists()) target.delete()
        val id = context.getSystemService(DownloadManager::class.java).enqueue(
            DownloadManager.Request(Uri.parse(model.url))
                .setTitle("${model.name} for A.S.D Coworker")
                .setDescription(model.size)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationUri(Uri.fromFile(target))
                .setAllowedOverMetered(mobileData)
                .setAllowedOverRoaming(false)
        )
        prefs(context).edit().putLong("dl_${model.id}", id).apply()
    }

    /** model id → progress 0..1 for downloads still running. Failed downloads are cleaned up. */
    fun activeDownloads(context: Context): Map<String, Float> {
        val dm = context.getSystemService(DownloadManager::class.java)
        val out = mutableMapOf<String, Float>()
        all.forEach { m ->
            val id = prefs(context).getLong("dl_${m.id}", -1L).takeIf { it >= 0 } ?: return@forEach
            dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (!c.moveToFirst()) { prefs(context).edit().remove("dl_${m.id}").apply(); return@use }
                when (c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                    DownloadManager.STATUS_SUCCESSFUL -> prefs(context).edit().remove("dl_${m.id}").apply()
                    DownloadManager.STATUS_FAILED -> { prefs(context).edit().remove("dl_${m.id}").apply(); File(dir(context), m.file).delete() }
                    else -> {
                        val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        out[m.id] = if (total > 0) done.toFloat() / total else 0f
                    }
                }
            }
        }
        return out
    }

    fun cancel(context: Context, model: GemmaModel) {
        prefs(context).getLong("dl_${model.id}", -1L).takeIf { it >= 0 }?.let { context.getSystemService(DownloadManager::class.java).remove(it) }
        prefs(context).edit().remove("dl_${model.id}").apply()
        File(dir(context), model.file).delete()
    }

    fun delete(context: Context, model: GemmaModel) {
        GemmaEngine.release()
        File(dir(context), model.file).delete()
    }

    /** Copies a .litertlm file the user picked (e.g. from Downloads) into the app. */
    suspend fun import(context: Context, uri: Uri, model: GemmaModel) = withContext(Dispatchers.IO) {
        val target = File(dir(context), model.file)
        context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it, 1 shl 20) } }
    }
}

/** Keeps one Gemma engine loaded (GPU, falling back to CPU) and frees it after a few idle minutes. */
object GemmaEngine {
    lateinit var appContext: Context
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var loadedPath: String? = null
    private var backendName = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleJob: Job? = null

    val status: String get() = if (engine != null) "Loaded (${backendName})" else "Not loaded"

    private fun load(path: String): Engine {
        engine?.let { if (loadedPath == path) return it }
        runCatching { engine?.close() }
        engine = null
        val cache = appContext.cacheDir.path
        val attempts = listOf<Pair<String, () -> EngineConfig>>(
            "GPU" to { EngineConfig(modelPath = path, backend = Backend.GPU(), visionBackend = Backend.GPU(), maxNumTokens = 16_384, cacheDir = cache) },
            "CPU" to { EngineConfig(modelPath = path, backend = Backend.CPU(), visionBackend = Backend.CPU(), maxNumTokens = 8_192, cacheDir = cache) },
        )
        var last: Throwable? = null
        for ((name, config) in attempts) {
            try {
                val e = Engine(config())
                e.initialize()
                engine = e; loadedPath = path; backendName = name
                return e
            } catch (t: Throwable) {
                last = t
            }
        }
        throw IOException("Gemma 4 couldn't start on this phone: ${last?.message}")
    }

    suspend fun <T> use(modelId: String, block: (Engine) -> T): T = mutex.withLock {
        val file = GemmaModels.file(appContext, modelId) ?: GemmaModels.preferred(appContext)?.let { GemmaModels.file(appContext, it.id) }
            ?: throw IOException("Gemma 4 isn't downloaded yet. Open Settings → On-device (Gemma 4) to download it.")
        idleJob?.cancel()
        try {
            withContext(Dispatchers.Default) { block(load(file.path)) }
        } finally {
            idleJob = scope.launch { delay(5 * 60_000L); release() }
        }
    }

    fun release() {
        scope.launch {
            mutex.withLock {
                runCatching { engine?.close() }
                engine = null; loadedPath = null
            }
        }
    }
}

/**
 * Gemma 4 on the phone through LiteRT-LM: offline, private, about a 16K-token window, sees photos.
 * Tools use the same text protocol as Gemini Nano, with far more room for tools and history.
 */
class GemmaProvider(private val strict: Boolean = false) : LlmProvider {

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val tools = pickTools(request)
        val system = buildString {
            append(request.system.take(8_000))
            appendLine()
            appendLine("You are running on the phone itself (Gemma 4, offline and private).")
            if (tools.isNotEmpty()) append(toolGuide(tools))
        }
        val transcript = transcript(request, imagesSent = true)
        val imageFiles = request.messages.lastOrNull { it.images.isNotEmpty() }?.images.orEmpty().take(1).mapNotNull { img ->
            runCatching {
                File(GemmaEngine.appContext.cacheDir, "gemma-img-${UUID.randomUUID()}.jpg").apply {
                    writeBytes(Base64.decode(img.base64, Base64.NO_WRAP))
                }
            }.getOrNull()
        }
        val text = try {
            GemmaEngine.use(request.model) { engine ->
                engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(system),
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.6),
                    )
                ).use { conversation ->
                    val parts = imageFiles.map { Content.ImageFile(it.absolutePath) } + Content.Text(transcript)
                    val reply = conversation.sendMessage(Contents.of(parts))
                    reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }.trim()
                }
            }
        } catch (e: IOException) {
            throw e
        } catch (t: Throwable) {
            throw IOException("Gemma 4 error: ${t.message}")
        } finally {
            imageFiles.forEach { it.delete() }
        }
        val estIn = (system.length + transcript.length) / 4 + imageFiles.size * 260
        return parseToolCall(text).copy(inputTokens = estIn, outputTokens = text.length / 4)
    }

    private fun parseToolCall(text: String): LlmResponse {
        val marker = Regex("TOOL\\s*:?\\s*\\{").find(text) ?: return LlmResponse(text, emptyList(), 0, 0)
        val jsonStart = marker.range.last
        val jsonEnd = text.lastIndexOf('}')
        val obj = if (jsonEnd > jsonStart) runCatching { Http.json.parseToJsonElement(text.substring(jsonStart, jsonEnd + 1)).jsonObject }.getOrNull() else null
        val name = (obj?.get("name") as? JsonPrimitive)?.contentOrNull
        val before = text.substring(0, marker.range.first).trim()
        if (obj == null || name.isNullOrBlank()) {
            if (strict) throw IOException("Gemma 4's tool call was cut off")
            return LlmResponse(before.ifBlank { "I tried to use a tool but the reply was garbled. Please try again." }, emptyList(), 0, 0)
        }
        val args = obj["args"] as? JsonObject ?: obj["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        return LlmResponse(before, listOf(ToolCall("gemma_${UUID.randomUUID().toString().take(8)}", name, args.toString())), 0, 0)
    }

    private fun toolGuide(tools: List<ToolSpec>): String = buildString {
        appendLine("You can act on the phone with tools. To use one, reply with ONLY this line and nothing else:")
        appendLine("TOOL {\"name\": \"tool_name\", \"args\": {\"param\": \"value\"}}")
        appendLine("You'll then get the result and can continue (use more tools or answer). Only use a tool when it's needed.")
        appendLine("Tools:")
        tools.forEach { t ->
            val props = (t.schema["properties"] as? JsonObject)?.keys.orEmpty()
            appendLine("- ${t.name}(${props.joinToString(", ")}): ${t.description.take(140)}")
        }
    }

    /** Up to 18 tools: the ones matching the request and any already used, then common essentials. */
    private fun pickTools(request: LlmRequest): List<ToolSpec> {
        if (request.tools.size <= MAX_TOOLS) return request.tools
        fun words(t: String) = t.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 && it !in STOP }.map { it.take(5) }.toSet()
        val recent = request.messages.filter { it.role == Role.USER }.takeLast(2).joinToString(" ") { it.text }
        val asked = words(recent)
        val used = request.messages.flatMap { m -> m.toolCalls.map { it.name } + listOfNotNull(m.toolName) }.toSet()
        val scored = request.tools.map { t ->
            val w = words(t.name.replace('_', ' ') + " " + t.description)
            t to (asked.count { it in w } + (if (t.name in used) 5 else 0) + (if (t.name in ESSENTIAL) 1 else 0))
        }
        return scored.filter { it.second > 0 }.sortedByDescending { it.second }.take(MAX_TOOLS).map { it.first }
    }

    private fun transcript(request: LlmRequest, imagesSent: Boolean): String {
        val turns = request.messages.mapNotNull { m ->
            when (m.role) {
                Role.USER -> {
                    val note = when {
                        m.attachments.isEmpty() -> ""
                        imagesSent && m.images.isNotEmpty() -> " [photo attached: ${m.attachments.joinToString()}]"
                        else -> " [attached ${m.attachments.joinToString()}]"
                    }
                    (m.text.trim() + note).takeIf { it.isNotBlank() }?.let { "User: $it" }
                }
                Role.ASSISTANT -> {
                    val calls = m.toolCalls.joinToString("\n") { "TOOL {\"name\": \"${it.name}\", \"args\": ${it.argumentsJson}}" }
                    listOf(m.text.trim(), calls).filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() }?.let { "Assistant: $it" }
                }
                Role.TOOL -> "Tool result (${m.toolName}): ${m.text.take(4_000)}"
            }
        }
        val budget = 30_000
        val kept = ArrayDeque<String>()
        var used = 0
        for (turn in turns.asReversed()) {
            if (used + turn.length > budget && kept.isNotEmpty()) break
            kept.addFirst(turn.takeLast(budget))
            used += turn.length
        }
        return kept.joinToString("\n") + "\nAssistant:"
    }

    override suspend fun listModels(): List<String> = GemmaModels.downloaded(GemmaEngine.appContext).map { it.id }

    companion object {
        private const val MAX_TOOLS = 18
        private val ESSENTIAL = setOf("read_file", "write_file", "list_files", "add_task", "get_datetime", "search_project", "set_alarm", "create_event")
        private val STOP = setOf("the", "and", "can", "you", "tell", "please", "for", "with", "this", "that", "what", "how", "from", "into",
            "want", "need", "help", "make", "use", "get", "about", "my", "are", "will", "would")
    }
}
