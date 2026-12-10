package com.asd.coworker

import android.app.Application
import android.content.Context
import com.asd.coworker.agent.AgentRunner
import com.asd.coworker.data.AppDatabase
import com.asd.coworker.data.ProjectFiles
import com.asd.coworker.settings.SettingsRepository
import com.asd.coworker.widget.WorkflowWidget
import com.asd.coworker.work.Notifications
import com.asd.coworker.work.ScheduleManager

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

    override fun onCreate() {
        super.onCreate()
        db = AppDatabase.build(this)
        settings = SettingsRepository(this)
        files = ProjectFiles(this)
        runner = AgentRunner(this)
        Notifications.createChannels(this)
    }

    /** Removes a project with its chat, files and scheduled tasks. */
    suspend fun deleteProject(projectId: Long) {
        db.schedules().listForProject(projectId).forEach { ScheduleManager.cancel(this, it.id) }
        db.schedules().deleteForProject(projectId)
        db.workflows().deleteForProject(projectId)
        WorkflowWidget.refresh(this)
        db.messages().clear(projectId)
        db.usage().clearProject(projectId)
        db.projects().delete(projectId)
        files.deleteProject(projectId)
    }
}

val Context.app: CoworkerApp get() = applicationContext as CoworkerApp
