package com.asd.coworker.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.NanoProvider
import com.asd.coworker.ai.Providers
import com.asd.coworker.data.Media
import com.asd.coworker.data.Project
import com.asd.coworker.data.encodeIds
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.asd.coworker.data.Schedule
import com.asd.coworker.settings.Job
import com.asd.coworker.settings.JobModel
import com.asd.coworker.settings.ProviderKind
import com.asd.coworker.settings.ProviderSettings
import com.asd.coworker.settings.ToolAccess
import com.asd.coworker.agent.allToolSpecs
import com.asd.coworker.agent.testMcpServer
import com.asd.coworker.data.Backup
import com.asd.coworker.data.McpServer
import com.asd.coworker.ai.ToolSpec
import com.asd.coworker.work.ScheduleManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job as CoroutineJob
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProjectsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CoworkerApp
    val projects = app.db.projects().observeAll()
    val agents = app.db.agents().observeAll()
    val skills = app.db.skills().observeAll()
    val usageByProject = app.db.usage().observeByProject()
    val workflows = app.db.workflows().observeAll()
    val usageMonth = app.db.usage().observeTotalSince(com.asd.coworker.agent.monthStartMillis())

    fun create(name: String, instructions: String, agentId: Long?, skillIds: List<Long>) {
        viewModelScope.launch {
            app.db.projects().insert(
                Project(name = name.trim(), instructions = instructions.trim(), agentId = agentId, skillIds = encodeIds(skillIds))
            )
        }
    }
}

class ChatViewModel(private val app: CoworkerApp, private val projectId: Long) : ViewModel() {
    val project = app.db.projects().observe(projectId)
    val messages = app.db.messages().observe(projectId)
    val agents = app.db.agents().observeAll()
    val skills = app.db.skills().observeAll()
    val approvals = Approvals()
    val tasks = app.db.tasks().observeForProject(projectId)

    fun addTask(title: String, owner: String, due: String) {
        viewModelScope.launch {
            app.db.tasks().insert(com.asd.coworker.data.TaskItem(projectId = projectId, title = title.trim(), owner = owner.trim(), due = due.trim(), source = "added by you"))
        }
    }

    fun toggleTask(t: com.asd.coworker.data.TaskItem) {
        viewModelScope.launch {
            app.db.tasks().update(
                t.copy(status = if (t.status == com.asd.coworker.data.TaskItem.STATUS_DONE) com.asd.coworker.data.TaskItem.STATUS_OPEN else com.asd.coworker.data.TaskItem.STATUS_DONE)
            )
        }
    }

    fun deleteTask(t: com.asd.coworker.data.TaskItem) {
        viewModelScope.launch { app.db.tasks().delete(t.id) }
    }

    val usage = app.db.usage().observeForProject(projectId)
    val usageTotal = app.db.usage().observeProjectTotal(projectId)

    /** Photos/videos waiting to be sent with the next message (project-relative paths). */
    private val _pending = MutableStateFlow<List<String>>(emptyList())
    val pending: StateFlow<List<String>> = _pending.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _files = MutableStateFlow<List<String>>(emptyList())
    val files: StateFlow<List<String>> = _files.asStateFlow()

    private var job: CoroutineJob? = null

    /** Text waiting in the message box (from the share sheet), taken once. */
    var initialDraft: String = ""
        private set

    private val _speak = MutableStateFlow(false)
    val speakReplies: StateFlow<Boolean> = _speak.asStateFlow()
    private var tts: TextToSpeech? = null

    private val _starters = MutableStateFlow<List<String>>(emptyList())
    val starters: StateFlow<List<String>> = _starters.asStateFlow()

    suspend fun saveAsTemplate(title: String, description: String, emoji: String): String = try {
        com.asd.coworker.templates.TemplateStore.saveFromProject(app, projectId, title, description, emoji)
        "Saved \"$title\" to your templates"
    } catch (e: Exception) {
        "Couldn't save: ${e.message}"
    }

    init {
        viewModelScope.launch {
            _starters.value = withContext(Dispatchers.IO) { com.asd.coworker.templates.TemplateStore.starters(app, projectId) }
        }
        app.pendingDrafts.remove(projectId)?.let { d ->
            initialDraft = d.text
            _pending.value = d.attachments
        }
        app.pendingPrompts.remove(projectId)?.let { send(it) }
    }

    fun toggleSpeak() {
        _speak.value = !_speak.value
        if (!_speak.value) tts?.stop()
    }

    fun speak(text: String) {
        val clean = text.replace(Regex("[*#`|_>]"), " ").trim()
        if (clean.isEmpty()) return
        val engine = tts
        if (engine == null) {
            tts = TextToSpeech(app) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.UK
                    tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "reply")
                }
            }
        } else {
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "reply")
        }
    }

    fun stop() {
        job?.cancel()
        tts?.stop()
    }

    override fun onCleared() {
        tts?.shutdown()
        super.onCleared()
    }

    fun send(text: String) {
        if (_busy.value) return
        val attachments = _pending.value
        if (text.isBlank() && attachments.isEmpty()) return
        _pending.value = emptyList()
        job = viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                // Standalone chats take their name from the first message.
                app.db.projects().get(projectId)?.let { p ->
                    if (p.kind == Project.KIND_CHAT && p.name == Project.NEW_CHAT_NAME && text.isNotBlank()) {
                        app.db.projects().update(p.copy(name = text.lineSequence().first().take(40)))
                    }
                }
                app.runner.chat(projectId, text, attachments, approvals::request)
                if (_speak.value) {
                    app.db.messages().list(projectId).lastOrNull { it.role == "ASSISTANT" && it.text.isNotBlank() }?.let { speak(it.text) }
                }
            } catch (e: CancellationException) {
                _error.value = "Stopped."
            } catch (e: Exception) {
                _error.value = e.message ?: e.toString()
            } finally {
                _busy.value = false
                refreshFiles()
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun refreshFiles() {
        viewModelScope.launch { _files.value = withContext(Dispatchers.IO) { app.files.list(projectId) } }
    }

    suspend fun readFile(path: String): String = withContext(Dispatchers.IO) {
        runCatching { app.files.read(projectId, path) }.getOrElse { "Could not read file: ${it.message}" }
    }

    fun importFile(uri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val resolver = app.contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "imported_${System.currentTimeMillis()}"
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Could not open the file")
                    app.files.writeBytes(projectId, "imports/${name.replace('/', '_')}", bytes)
                }
                refreshFiles()
            } catch (e: Exception) {
                _error.value = "Import failed: ${e.message}"
            }
        }
    }

    fun updateProject(name: String, instructions: String, agentId: Long?, skillIds: List<Long>) {
        viewModelScope.launch {
            app.db.projects().get(projectId)?.let {
                app.db.projects().update(
                    it.copy(name = name.trim(), instructions = instructions.trim(), agentId = agentId, skillIds = encodeIds(skillIds))
                )
            }
        }
    }

    /** A new file in the project's media folder for the camera to write into. */
    fun newCapture(video: Boolean): Pair<String, Uri> {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.UK).format(Date())
        val path = if (video) "media/video_$stamp.mp4" else "media/photo_$stamp.jpg"
        val file = app.files.resolve(projectId, path)
        file.parentFile?.mkdirs()
        return path to Media.uriFor(app, file)
    }

    fun onCaptured(path: String, success: Boolean) {
        val file = app.files.resolve(projectId, path)
        if (success && file.length() > 0) _pending.value = _pending.value + path else file.delete()
    }

    fun addFromGallery(uris: List<Uri>) {
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val type = app.contentResolver.getType(uri).orEmpty()
                        val ext = when {
                            type.startsWith("video") -> "mp4"
                            type.contains("png") -> "png"
                            else -> "jpg"
                        }
                        val path = "media/picked_${System.currentTimeMillis()}_${uris.indexOf(uri)}.$ext"
                        val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                        app.files.writeBytes(projectId, path, bytes)
                        path
                    }.getOrNull()
                }
            }
            _pending.value = _pending.value + added
        }
    }

    /** Attaches any file: PDFs and images go to media/ (the AI can see them), others to imports/. */
    fun attachFiles(uris: List<Uri>) {
        viewModelScope.launch {
            val notes = mutableListOf<String>()
            val media = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }?.replace('/', '_') ?: "file_${System.currentTimeMillis()}"
                        val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                        val visual = Media.isImage(name) || Media.isVideo(name) || Media.isPdf(name)
                        val path = (if (visual) "media/" else "imports/") + name
                        app.files.writeBytes(projectId, path, bytes)
                        if (visual) path else { notes += path; null }
                    }.getOrNull()
                }
            }
            _pending.value = _pending.value + media
            if (notes.isNotEmpty()) {
                initialDraft = "Attached file(s) saved to: ${notes.joinToString()}. "
                _draftPush.value = initialDraft
            }
        }
    }

    /** Pushes text into the message box (attached file notes). */
    private val _draftPush = MutableStateFlow<String?>(null)
    val draftPush: StateFlow<String?> = _draftPush.asStateFlow()
    fun draftConsumed() {
        _draftPush.value = null
    }

    val projectIdValue: Long get() = projectId

    fun addPendingPath(path: String) {
        _pending.value = _pending.value + path
    }

    fun removePending(path: String) {
        _pending.value = _pending.value - path
    }

    fun fileFor(path: String): File = app.files.resolve(projectId, path)

    fun versions(path: String) = app.files.versions(projectId, path)

    suspend fun restore(path: String, at: Long) = withContext(Dispatchers.IO) { app.files.restore(projectId, path, at) }

    fun deleteFile(path: String) {
        viewModelScope.launch(Dispatchers.IO) { app.files.delete(projectId, path); refreshFiles() }
    }

    fun shareFile(path: String) {
        runCatching { com.asd.coworker.data.Exporter.share(app, app.files.resolve(projectId, path)) }
    }

    suspend fun exportFile(path: String, format: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val md = app.files.read(projectId, path, 500_000)
            val base = path.substringAfterLast('/').substringBeforeLast('.')
            val title = base.replace('_', ' ').replace('-', ' ')
            val brand = com.asd.coworker.data.BrandStore.forProject(app, projectId)
            val logo = com.asd.coworker.data.BrandStore.logoFile(app, brand)
            val out = when (format) {
                "docx" -> "exports/$base.docx".also { app.files.writeBytes(projectId, it, com.asd.coworker.data.Exporter.toDocx(md, title, brand, logo)) }
                "html" -> "exports/$base.html".also { app.files.write(projectId, it, com.asd.coworker.data.Exporter.toHtml(md, title, brand, logo)) }
                else -> "exports/$base.pdf".also { com.asd.coworker.data.Exporter.toPdf(md, title, app.files.resolve(projectId, it), brand, logo) }
            }
            withContext(Dispatchers.Main) { shareFile(out) }
            refreshFiles()
            "Saved $out"
        }.getOrElse { "Export failed: ${it.message}" }
    }

    fun shareProject() {
        viewModelScope.launch {
            runCatching { com.asd.coworker.data.Exporter.share(app, com.asd.coworker.data.Bundles.exportProject(app, projectId)) }
                .onFailure { _error.value = "Couldn't share: ${it.message}" }
        }
    }

    fun clearChat() {
        viewModelScope.launch { app.db.messages().clear(projectId) }
    }

    fun deleteProject(onDone: () -> Unit) {
        viewModelScope.launch {
            app.deleteProject(projectId)
            onDone()
        }
    }
}

data class SettingsState(
    val providers: Map<ProviderKind, ProviderSettings> = emptyMap(),
    val jobs: Map<Job, JobModel> = emptyMap(),
    val models: Map<ProviderKind, List<String>> = emptyMap(),
    val loadingModels: ProviderKind? = null,
    val message: String? = null,
    val nanoStatus: String? = null,
    val nanoBusy: Boolean = false,
    val toolAccess: Map<String, ToolAccess> = emptyMap(),
    val memory: List<String> = emptyList(),
    val prices: Map<String, Pair<Double, Double>> = emptyMap(),
    val budget: Double? = null,
    val transcription: JobModel? = null,
    val lock: Boolean = false,
    val routing: Pair<Boolean, JobModel>? = null,
    val nudges: Pair<Boolean, String>? = null,
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CoworkerApp
    private val _state = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    providers = app.settings.allProviders(), jobs = app.settings.allJobs(), toolAccess = app.settings.toolAccess(),
                    memory = app.settings.memory(), prices = app.settings.prices(), budget = app.settings.budget(),
                    transcription = app.settings.transcription(), lock = app.lockEnabled,
                    routing = app.settings.routing(), nudges = app.settings.nudges(),
                )
            }
        }
    }

    val toolSpecs: List<ToolSpec> = allToolSpecs(app)
    val usageAll = app.db.usage().observeTotalSince(0L)
    val usageMonth = app.db.usage().observeTotalSince(
        java.time.LocalDate.now().withDayOfMonth(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    )
    val usageByModel = app.db.usage().observeByModel()
    val usageByModelAndSource = app.db.usage().observeByModelAndSource()
    val usageMonthByModel = app.db.usage().observeByModelSince(com.asd.coworker.agent.monthStartMillis())

    // ---- Memory ----
    fun addMemory(fact: String) {
        viewModelScope.launch {
            app.settings.setMemory(app.settings.memory() + fact.trim())
            _state.update { it.copy(memory = app.settings.memory()) }
        }
    }

    fun removeMemory(fact: String) {
        viewModelScope.launch {
            app.settings.setMemory(app.settings.memory() - fact)
            _state.update { it.copy(memory = app.settings.memory()) }
        }
    }

    // ---- Costs ----
    fun setPrice(model: String, inPerM: Double?, outPerM: Double?) {
        viewModelScope.launch {
            app.settings.setPrice(model, inPerM, outPerM)
            _state.update { it.copy(prices = app.settings.prices()) }
        }
    }

    fun setBudget(value: Double?) {
        viewModelScope.launch {
            app.settings.setBudget(value)
            _state.update { it.copy(budget = app.settings.budget(), message = if (value == null) "Budget removed" else "Budget saved") }
        }
    }

    // ---- Transcription ----
    fun setTranscription(jobModel: JobModel) {
        viewModelScope.launch {
            app.settings.setTranscription(jobModel)
            _state.update { it.copy(transcription = jobModel, message = "Transcription: ${jobModel.model}") }
        }
    }

    fun setRouting(enabled: Boolean, fast: JobModel) {
        viewModelScope.launch {
            app.settings.setRouting(enabled, fast)
            _state.update { it.copy(routing = app.settings.routing(), message = if (enabled) "Smart model choice on" else "Smart model choice off") }
        }
    }

    fun setNudges(enabled: Boolean, time: String) {
        viewModelScope.launch {
            app.settings.setNudges(enabled, time)
            com.asd.coworker.work.NudgeWorker.schedule(app, if (enabled) time else null)
            _state.update { it.copy(nudges = app.settings.nudges(), message = if (enabled) "Daily nudges at $time" else "Daily nudges off") }
        }
    }

    // ---- App lock ----
    fun setLock(enabled: Boolean) {
        app.lockEnabled = enabled
        app.lastUnlock = System.currentTimeMillis()
        _state.update { it.copy(lock = enabled) }
    }

    // ---- MCP servers ----
    val mcpServers = app.db.mcp().observeAll()

    fun saveServer(server: McpServer) {
        viewModelScope.launch { if (server.id == 0L) app.db.mcp().insert(server) else app.db.mcp().update(server) }
    }

    fun deleteServer(server: McpServer) {
        viewModelScope.launch { app.db.mcp().delete(server.id) }
    }

    suspend fun testServer(server: McpServer): String = try {
        val tools = testMcpServer(server)
        "Connected: ${tools.size} tools" + if (tools.isNotEmpty()) " (${tools.take(6).joinToString()}${if (tools.size > 6) "…" else ""})" else ""
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        "Failed: ${e.message}"
    }

    // ---- Backup ----
    suspend fun backup(uri: Uri): String = try {
        "Backed up ${Backup.export(app, uri)} files"
    } catch (e: Exception) {
        "Backup failed: ${e.message}"
    }

    suspend fun restore(uri: Uri): String = try {
        Backup.restore(app, uri)
        "Restored"
    } catch (e: Exception) {
        "Restore failed: ${e.message}"
    }

    fun resetUsage() {
        viewModelScope.launch {
            app.db.usage().clear()
            _state.update { it.copy(message = "Usage counters reset") }
        }
    }

    fun setToolAccess(tool: String, access: ToolAccess) {
        viewModelScope.launch {
            app.settings.setToolAccess(tool, access)
            _state.update { it.copy(toolAccess = app.settings.toolAccess()) }
        }
    }

    fun saveProvider(settings: ProviderSettings) {
        viewModelScope.launch {
            app.settings.saveProvider(settings)
            _state.update {
                it.copy(
                    providers = app.settings.allProviders(),
                    message = "${settings.kind.label} saved",
                )
            }
        }
    }

    fun saveJob(job: Job, jobModel: JobModel) {
        viewModelScope.launch {
            app.settings.saveJobModel(job, jobModel)
            _state.update { it.copy(jobs = app.settings.allJobs(), message = "${job.label}: ${jobModel.model}") }
        }
    }

    fun fetchModels(kind: ProviderKind) {
        viewModelScope.launch {
            _state.update { it.copy(loadingModels = kind) }
            try {
                val models = Providers.create(app.settings.provider(kind)).listModels()
                _state.update {
                    it.copy(
                        models = it.models + (kind to models),
                        message = if (models.isEmpty()) "No models returned by ${kind.label}" else null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = "Couldn't list models: ${e.message}") }
            } finally {
                _state.update { it.copy(loadingModels = null) }
            }
        }
    }

    /** Checks Gemini Nano on this phone and downloads it if needed. */
    fun checkNano() {
        viewModelScope.launch {
            _state.update { it.copy(nanoBusy = true, nanoStatus = "Checking…") }
            val status = try {
                NanoProvider().ensureReady()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            _state.update { it.copy(nanoBusy = false, nanoStatus = status) }
        }
    }

    fun messageShown() {
        _state.update { it.copy(message = null) }
    }
}

class SchedulesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CoworkerApp
    val schedules = app.db.schedules().observeAll()
    val projects = app.db.projects().observeAll()
    val runs = app.db.runs().observeRecent()

    fun save(schedule: Schedule) {
        viewModelScope.launch {
            val id = if (schedule.id == 0L) app.db.schedules().insert(schedule) else {
                app.db.schedules().update(schedule)
                schedule.id
            }
            ScheduleManager.apply(app, schedule.copy(id = id))
        }
    }

    fun delete(schedule: Schedule) {
        viewModelScope.launch {
            ScheduleManager.cancel(app, schedule.id)
            app.db.schedules().delete(schedule.id)
        }
    }

    fun runNow(schedule: Schedule) {
        ScheduleManager.runNow(app, schedule)
    }
}
