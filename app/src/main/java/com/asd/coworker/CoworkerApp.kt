package com.asd.coworker

import kotlinx.coroutines.launch
import android.app.Application
import android.content.Context
import com.asd.coworker.agent.AgentRunner
import com.asd.coworker.data.AppDatabase
import com.asd.coworker.data.ProjectFiles
import com.asd.coworker.settings.SettingsRepository
import com.asd.coworker.widget.WorkflowWidget
import com.asd.coworker.work.Notifications
import com.asd.coworker.work.ScheduleManager
import com.asd.coworker.work.TriggerManager
import com.asd.coworker.data.Project
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow

/** Simple service locator: one instance of each long-lived dependency. */
class CoworkerApp : Application() {
    lateinit var db: AppDatabase
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var files: ProjectFiles
        private set
    lateinit var runner: AgentRunner
        private set

    /** Messages to send automatically when a project's chat opens (e.g. after a meeting is transcribed). */
    val pendingPrompts = ConcurrentHashMap<Long, String>()

    /** Text and attachments shared in from other apps, waiting in a chat's message box. */
    val pendingDrafts = ConcurrentHashMap<Long, Draft>()

    /** Audio files shared in, waiting on a project's meeting screen. */
    val pendingMeetingFiles = ConcurrentHashMap<Long, String>()

    /** Asks the open app to navigate somewhere (from the share sheet, the Quick Settings tile…). */
    val navRequests = MutableStateFlow<NavRequest?>(null)
    /** Ask the main screen to open a route (e.g. "brands", "voice"). */
    val openRoute = MutableStateFlow<String?>(null)

    /** True while any of the app's screens is visible. */
    @Volatile var inForeground: Boolean = false
        private set
    private var started = 0

    /** When the app lock was last passed. */
    @Volatile var lastUnlock: Long = 0

    val prefs: SharedPreferences by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    var lockEnabled: Boolean
        get() = prefs.getBoolean("lock", false)
        set(value) = prefs.edit().putBoolean("lock", value).apply()

    /** Creates a new standalone chat and returns its id. */
    suspend fun newChat(): Long = db.projects().insert(Project(name = Project.NEW_CHAT_NAME, kind = Project.KIND_CHAT))

    override fun onCreate() {
        super.onCreate()
        com.asd.coworker.work.CrashReporter.install(this)
        com.asd.coworker.ai.GemmaEngine.appContext = this
        db = AppDatabase.build(this)
        com.asd.coworker.ui.ApprovalBroker.app = this
        settings = SettingsRepository(this)
        files = ProjectFiles(this)
        runner = AgentRunner(this)
        Notifications.createChannels(this)
        TriggerManager.sync(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { com.asd.coworker.work.CrashReporter.checkExitReasons(this@CoworkerApp) }
            runCatching { com.asd.coworker.work.PrepWorker.schedule(this@CoworkerApp, com.asd.coworker.work.ProactiveSettings.prepOn(this@CoworkerApp)) }
        }
        if (prefs.getBoolean("bubble", false) && android.provider.Settings.canDrawOverlays(this)) {
            runCatching { com.asd.coworker.share.BubbleService.start(this) }
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) { started++; inForeground = started > 0 }
            override fun onActivityStopped(a: android.app.Activity) { started--; inForeground = started > 0 }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
    }

    /** Android is short of memory: free the on-device model (several GB) so the app isn't closed to reclaim it. */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level != android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) com.asd.coworker.ai.GemmaEngine.release()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        com.asd.coworker.ai.GemmaEngine.release()
    }

    /** Removes a project with its chat, files and scheduled tasks. */
    suspend fun deleteProject(projectId: Long) {
        db.schedules().listForProject(projectId).forEach { ScheduleManager.cancel(this, it.id) }
        db.schedules().deleteForProject(projectId)
        db.workflows().deleteForProject(projectId)
        WorkflowWidget.refresh(this)
        db.messages().clear(projectId)
        db.usage().clearProject(projectId)
        db.tasks().deleteForProject(projectId)
        db.projects().delete(projectId)
        files.deleteProject(projectId)
    }
}

val Context.app: CoworkerApp get() = applicationContext as CoworkerApp

data class Draft(val text: String, val attachments: List<String>)

/** projectId to open; [voice] starts voice input; [record] opens the meeting recorder. */
/** [start]: "photo" opens the camera, "type" opens the keyboard, when the chat opens (used by the home-screen widget). */
data class NavRequest(val projectId: Long, val voice: Boolean = false, val record: Boolean = false, val start: String = "", val at: Long = System.currentTimeMillis())
