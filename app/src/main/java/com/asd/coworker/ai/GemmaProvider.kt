package com.asd.coworker.ai

import android.app.ActivityManager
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

    /** Use the lighter E2B for work done while the app isn't on screen (scheduled tasks, workflows, meetings). */
    fun lightInBackground(context: Context) = prefs(context).getBoolean("light_bg", true)
    fun setLightInBackground(context: Context, on: Boolean) = prefs(context).edit().putBoolean("light_bg", on).apply()

    /** If there isn't enough free memory for Gemma 4, use the job's cloud model instead of failing. */
    fun cloudWhenLowMemory(context: Context) = prefs(context).getBoolean("cloud_low_mem", true)
    fun setCloudWhenLowMemory(context: Context, on: Boolean) = prefs(context).edit().putBoolean("cloud_low_mem", on).apply()

    const val LIGHT_ID = "gemma-4-e2b"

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

/** Thrown when the phone hasn't enough free memory to load Gemma 4. */
class GemmaLowMemoryException(message: String) : IOException(message)

/** The phone's memory right now, in bytes. */
data class PhoneMemory(val available: Long, val total: Long, val threshold: Long, val low: Boolean) {
    companion object {
        fun read(context: Context): PhoneMemory {
            val info = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
            return PhoneMemory(info.availMem, info.totalMem, info.threshold, info.lowMemory)
        }
    }
}

/**
 * Keeps one Gemma engine loaded and frees it as soon as it's not needed, because a loaded model is the biggest
 * thing in the app's memory (several GB). Android closes even a foreground service that holds that much.
 * - The context window (whose cache grows with it) is sized to the phone's RAM: 16K only on 16 GB phones.
 * - The photo (vision) encoder is only loaded when a request has a photo.
 * - Freed after a few idle minutes while the app is open, 30 seconds when it isn't, and at once when Android asks for memory.
 */
object GemmaEngine {
    lateinit var appContext: Context
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var loadedPath: String? = null
    private var loadedVision = false
    private var backendName = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleJob: Job? = null

    /** Context window of the loaded engine, in tokens. */
    @Volatile var maxTokens = 0
        private set

    /** When and to which model the last low-memory fallback went, for Settings. */
    @Volatile var lastFallback: String? = null
        private set

    fun noteFallback(to: String) {
        lastFallback = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.UK).format(java.util.Date()) + " → " + to
    }

    /** File name of the loaded model, or null. */
    val loadedModel: String? get() = loadedPath?.let { File(it).name }

    val status: String get() = if (engine != null) "Loaded (${backendName}, ${maxTokens / 1024}K${if (loadedVision) ", photos" else ""})" else "Not loaded"

    /** Bigger context windows only where there's RAM to spare (a Pixel 9 has 12 GB and gets 8K on the GPU). */
    private fun tokensFor(gpu: Boolean): Int {
        val info = ActivityManager.MemoryInfo()
        appContext.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        val big = info.totalMem >= 15L * 1024 * 1024 * 1024
        return when {
            gpu && big -> 16_384
            gpu || big -> 8_192
            else -> 4_096
        }
    }

    /**
     * Free memory to insist on before loading. The weights are mapped from the file and Android can close other
     * apps to make room, so this is the headroom that must be free, not the model's whole size.
     */
    fun needed(file: File, vision: Boolean) = file.length() / 2 + if (vision) 500_000_000L else 0L

    private fun load(path: String, vision: Boolean): Engine {
        engine?.let { if (loadedPath == path && (loadedVision || !vision)) return it }
        closeEngine()
        val mem = PhoneMemory.read(appContext)
        val need = needed(File(path), vision)
        if (mem.low || mem.available < need) {
            throw GemmaLowMemoryException("Not enough free memory for Gemma 4 right now (%.1f GB free, needs at least %.1f GB). Close some apps or use a cloud model."
                .format(mem.available / 1e9, need / 1e9))
        }
        val cache = appContext.cacheDir.path
        fun config(gpu: Boolean, tokens: Int): EngineConfig {
            fun backend(): Backend = if (gpu) Backend.GPU() else Backend.CPU()
            return if (vision) EngineConfig(modelPath = path, backend = backend(), visionBackend = backend(), maxNumTokens = tokens, cacheDir = cache)
            else EngineConfig(modelPath = path, backend = backend(), maxNumTokens = tokens, cacheDir = cache)
        }
        val attempts = listOf(Triple("GPU", true, tokensFor(true)), Triple("CPU", false, tokensFor(false)))
        var last: Throwable? = null
        for ((name, gpu, tokens) in attempts) {
            var e: Engine? = null
            try {
                e = Engine(config(gpu, tokens))
                e.initialize()
                engine = e; loadedPath = path; loadedVision = vision; backendName = name; maxTokens = tokens
                breadcrumb("${File(path).name} · $name · ${tokens / 1024}K tokens${if (vision) " · photos" else ""}")
                return e
            } catch (t: Throwable) {
                // A half-started GPU engine can still hold GPU memory: close it before trying the CPU.
                runCatching { e?.close() }
                last = t
            }
        }
        throw IOException("Gemma 4 couldn't start on this phone: ${last?.message}")
    }

    /** Runs [block] with a loaded engine and its context window in tokens. */
    suspend fun <T> use(modelId: String, vision: Boolean = false, block: (Engine, Int) -> T): T = mutex.withLock {
        val chosen = GemmaModels.file(appContext, modelId) ?: GemmaModels.preferred(appContext)?.let { GemmaModels.file(appContext, it.id) }
            ?: throw IOException("Gemma 4 isn't downloaded yet. Open Settings → On-device (Gemma 4) to download it.")
        val light = GemmaModels.file(appContext, GemmaModels.LIGHT_ID)
        val onScreen = (appContext as? com.asd.coworker.CoworkerApp)?.inForeground == true
        // Off screen, use the lighter model: that's when Android is quickest to close the app for memory.
        val file = if (!onScreen && light != null && GemmaModels.lightInBackground(appContext)) light else chosen
        idleJob?.cancel()
        try {
            withContext(Dispatchers.Default) {
                val e = try {
                    load(file.path, vision)
                } catch (low: GemmaLowMemoryException) {
                    // The bigger model doesn't fit: try the lighter one before giving up.
                    if (light == null || file.path == light.path) throw low
                    load(light.path, vision)
                }
                block(e, maxTokens)
            }
        } finally {
            val open = (appContext as? com.asd.coworker.CoworkerApp)?.inForeground == true
            idleJob = scope.launch { delay(if (open) 3 * 60_000L else 30_000L); release() }
        }
    }

    /** Frees the model once any request in progress has finished. Safe to call at any time. */
    fun release() {
        idleJob?.cancel()
        scope.launch { mutex.withLock { closeEngine() } }
    }

    private fun closeEngine() {
        runCatching { engine?.close() }
        engine = null; loadedPath = null; loadedVision = false; maxTokens = 0
        breadcrumb(null)
    }

    /** Remembers what's loaded so a report of the app being closed for memory can say so (read on the next launch). */
    private fun breadcrumb(text: String?) {
        runCatching {
            appContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit().apply {
                if (text == null) remove("loaded") else putString("loaded", text)
            }.apply()
        }
    }

    const val STATE_PREFS = "gemma_state"
}

/**
 * Gemma 4 on the phone through LiteRT-LM: offline, private, about a 16K-token window, sees photos.
 * Tools use the same text protocol as Gemini Nano, with far more room for tools and history.
 */
class GemmaProvider(private val strict: Boolean = false) : LlmProvider {

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val tools = pickTools(request)
        val imageFiles = request.messages.lastOrNull { it.images.isNotEmpty() }?.images.orEmpty().take(1).mapNotNull { img ->
            runCatching {
                File(GemmaEngine.appContext.cacheDir, "gemma-img-${UUID.randomUUID()}.jpg").apply {
                    writeBytes(Base64.decode(img.base64, Base64.NO_WRAP))
                }
            }.getOrNull()
        }
        var estIn = 0
        val text = try {
            GemmaEngine.use(request.model, vision = imageFiles.isNotEmpty()) { engine, maxTokens ->
                // Fit the prompt to the engine's window (about 3 characters a token), leaving room for the reply.
                val system = buildString {
                    append(request.system.take(maxTokens))
                    appendLine()
                    appendLine("You are running on the phone itself (Gemma 4, offline and private).")
                    if (tools.isNotEmpty()) append(toolGuide(tools))
                }
                val budget = ((maxTokens - REPLY_TOKENS - imageFiles.size * 260) * 3 - system.length).coerceAtLeast(3_000)
                val transcript = transcript(request, imagesSent = true, budget = budget)
                estIn = (system.length + transcript.length) / 4 + imageFiles.size * 260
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
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            throw IOException("Gemma 4 error: ${t.message}")
        } finally {
            imageFiles.forEach { it.delete() }
        }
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

    private fun transcript(request: LlmRequest, imagesSent: Boolean, budget: Int): String {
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
        private const val REPLY_TOKENS = 1_200
        private val ESSENTIAL = setOf("read_file", "write_file", "list_files", "add_task", "get_datetime", "search_project", "set_alarm", "create_event")
        private val STOP = setOf("the", "and", "can", "you", "tell", "please", "for", "with", "this", "that", "what", "how", "from", "into",
            "want", "need", "help", "make", "use", "get", "about", "my", "are", "will", "would")
    }
}
