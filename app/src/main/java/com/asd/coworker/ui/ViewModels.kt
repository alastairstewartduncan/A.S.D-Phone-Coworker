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
import com.asd.coworker.data.Project
import com.asd.coworker.data.Schedule
import com.asd.coworker.settings.Job
import com.asd.coworker.settings.JobModel
import com.asd.coworker.settings.ProviderKind
import com.asd.coworker.settings.ProviderSettings
import com.asd.coworker.work.ScheduleManager
import kotlinx.coroutines.CancellationException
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

    fun create(name: String, instructions: String) {
        viewModelScope.launch { app.db.projects().insert(Project(name = name.trim(), instructions = instructions.trim())) }
    }
}

class ChatViewModel(private val app: CoworkerApp, private val projectId: Long) : ViewModel() {
    val project = app.db.projects().observe(projectId)
    val messages = app.db.messages().observe(projectId)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _files = MutableStateFlow<List<String>>(emptyList())
    val files: StateFlow<List<String>> = _files.asStateFlow()

    fun send(text: String) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                app.runner.chat(projectId, text)
            } catch (e: CancellationException) {
                throw e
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

    fun updateProject(name: String, instructions: String) {
        viewModelScope.launch {
            app.db.projects().get(projectId)?.let {
                app.db.projects().update(it.copy(name = name.trim(), instructions = instructions.trim()))
            }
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
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CoworkerApp
    private val _state = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.update { it.copy(providers = app.settings.allProviders(), jobs = app.settings.allJobs()) }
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
