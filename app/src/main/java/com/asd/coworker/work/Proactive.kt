package com.asd.coworker.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.asd.coworker.CoworkerApp
import com.asd.coworker.MainActivity
import com.asd.coworker.R
import com.asd.coworker.agent.formatTask
import com.asd.coworker.agent.projectContext
import com.asd.coworker.app
import com.asd.coworker.data.Project
import com.asd.coworker.data.TaskItem
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Settings for the proactive assistant (kept with the other app settings). */
object ProactiveSettings {
    const val PREP = "prep_enabled"
    const val PREP_MINUTES = "prep_minutes"
    const val WATCH = "watch_enabled"
    const val WATCH_WORDS = "watch_words"

    suspend fun prepOn(app: CoworkerApp) = app.settings.secret(PREP) == "1"
    suspend fun prepMinutes(app: CoworkerApp) = app.settings.secret(PREP_MINUTES).toIntOrNull() ?: 30
    suspend fun watchOn(app: CoworkerApp) = app.settings.secret(WATCH) == "1"
    suspend fun watchWords(app: CoworkerApp) = app.settings.secret(WATCH_WORDS).split(',', '\n').map { it.trim() }.filter { it.length >= 2 }
}

private fun notifyProactive(context: Context, id: Int, title: String, text: String, projectId: Long?) {
    val nm = context.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("proactive", "Prep packs and alerts", NotificationManager.IMPORTANCE_DEFAULT))
    val intent = Intent(context, MainActivity::class.java).apply { projectId?.let { putExtra(MainActivity.EXTRA_OPEN_PROJECT, it) } }
    val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val n = NotificationCompat.Builder(context, "proactive").setSmallIcon(R.drawable.ic_stat_agent)
        .setContentTitle(title).setContentText(text.lineSequence().firstOrNull().orEmpty())
        .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1_500))).setContentIntent(open).setAutoCancel(true).build()
    runCatching { NotificationManagerCompat.from(context).notify(id, n) }
}

/** Which project something is about: the project whose name (or a distinctive word of it) appears in the text. */
suspend fun matchProject(app: CoworkerApp, text: String): Project? {
    val t = text.lowercase()
    val projects = app.db.projects().all().filter { it.kind == Project.KIND_PROJECT }
    projects.firstOrNull { it.name.length >= 3 && t.contains(it.name.lowercase()) }?.let { return it }
    val common = setOf("project", "meeting", "review", "the", "and", "with", "team", "weekly", "plan", "workshop", "call", "app")
    return projects.firstOrNull { p ->
        p.name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 4 && it !in common }.any { w -> Regex("\\b$w\\b").containsMatchIn(t) }
    }
}

/**
 * Every 15 minutes: for calendar events starting soon, build a prep pack from the matching project
 * (history, open tasks, last meeting, risks) with suggested questions, save it and notify.
 */
class PrepWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        if (!ProactiveSettings.prepOn(app)) return Result.success()
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return Result.success()
        val lead = ProactiveSettings.prepMinutes(app)
        val now = System.currentTimeMillis()
        val prefs = app.getSharedPreferences("prep_done", Context.MODE_PRIVATE)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now + 5 * 60_000L)
            ContentUris.appendId(it, now + (lead + 15) * 60_000L)
        }.build()
        val cols = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.DESCRIPTION, CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.ALL_DAY)
        data class Ev(val id: Long, val title: String, val begin: Long, val end: Long, val desc: String, val loc: String)
        val events = mutableListOf<Ev>()
        app.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(6) == 1) continue
                events += Ev(c.getLong(0), c.getString(1).orEmpty(), c.getLong(2), c.getLong(3), c.getString(4).orEmpty(), c.getString(5).orEmpty())
            }
        }
        val fmt = SimpleDateFormat("HH:mm", Locale.UK)
        for (e in events) {
            val key = "${e.id}_${e.begin}"
            if (prefs.getBoolean(key, false) || e.title.isBlank()) continue
            prefs.edit().putBoolean(key, true).apply()
            val attendees = runCatching {
                app.contentResolver.query(CalendarContract.Attendees.CONTENT_URI,
                    arrayOf(CalendarContract.Attendees.ATTENDEE_NAME, CalendarContract.Attendees.ATTENDEE_EMAIL),
                    "${CalendarContract.Attendees.EVENT_ID}=?", arrayOf(e.id.toString()), null)?.use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(0).orEmpty().ifBlank { c.getString(1).orEmpty() }) }
                }.orEmpty().filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
            val project = matchProject(app, "${e.title} ${e.desc} ${e.loc}")
            try {
                val pid = project?.id ?: 0L
                val context = if (project != null) projectContext(app, pid, 6_000) else ""
                val tasks = if (project != null) app.db.tasks().forProject(pid).filter { it.status == TaskItem.STATUS_OPEN }.take(25)
                    .joinToString("\n") { formatTask(it) } else ""
                val pack = app.runner.complete(
                    system = """
                        You prepare a busy consultant for a meeting starting soon. British English, scannable, under 300 words.
                        Sections: ## Why this meeting (1–2 lines) · ## Where things stand (from the project) · ## Open items to raise
                        (with owners) · ## Watch out (risks, changed decisions, contradictions) · ## Questions to ask (3–5, sharp)
                        · ## Suggested agenda (with minutes). If there's no project background, prepare from the invite alone and say so.
                    """.trimIndent(),
                    user = buildString {
                        append("Meeting: ${e.title}\nTime: ${fmt.format(Date(e.begin))}–${fmt.format(Date(e.end))}\n")
                        if (e.loc.isNotBlank()) append("Location: ${e.loc}\n")
                        if (attendees.isNotEmpty()) append("Attendees: ${attendees.joinToString(", ")}\n")
                        if (e.desc.isNotBlank()) append("Invite: ${e.desc.take(2_000)}\n")
                        if (project != null) append("\nProject \"${project.name}\" background:\n$context\n\nOpen tasks:\n$tasks\n")
                    },
                    source = "prep", projectId = pid, maxTokens = 900,
                ).trim()
                val safe = e.title.replace(Regex("[^A-Za-z0-9 -]"), "").trim().replace(' ', '-').take(40)
                val path = "prep/${LocalDate.now()}-$safe.md"
                val target = project?.id ?: prepChat(app)
                app.files.write(target, path, "# Prep: ${e.title}\n\n$pack\n")
                notifyProactive(applicationContext, (e.id % 100_000).toInt() + 20_000,
                    "Prep: ${e.title} at ${fmt.format(Date(e.begin))}", pack.replace(Regex("[#*]"), "").trim(), target)
            } catch (_: Exception) {
                prefs.edit().remove(key).apply() // try again next time
            }
        }
        return Result.success()
    }

    private suspend fun prepChat(app: CoworkerApp): Long =
        app.db.projects().all().firstOrNull { it.name == "Meeting prep" }?.id
            ?: app.db.projects().insert(Project(name = "Meeting prep", kind = Project.KIND_CHAT))

    companion object {
        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) { wm.cancelUniqueWork("prep"); return }
            wm.enqueueUniquePeriodicWork("prep", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PrepWorker>(15, TimeUnit.MINUTES).build())
        }
    }
}

/**
 * Email watch: when a mail notification mentions a watched sender/word or one of your projects, the AI summarises it,
 * files it in that project's inbox note and alerts you with a suggested next step. Only sees what the notification shows.
 */
object EmailWatch {
    private val mailApps = listOf("com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email", "mail", "email")
    private val recent = LinkedHashMap<String, Long>()

    suspend fun onNotification(context: Context, pkg: String, appLabel: String, title: String, text: String) {
        val app = context.app
        if (!ProactiveSettings.watchOn(app)) return
        if (mailApps.none { pkg.contains(it, true) || appLabel.contains(it, true) }) return
        if (title.isBlank() && text.isBlank()) return
        val key = (title + text).hashCode().toString()
        synchronized(recent) {
            if (recent.containsKey(key)) return
            recent[key] = System.currentTimeMillis()
            while (recent.size > 200) recent.remove(recent.keys.first())
        }
        val all = "$title $text"
        val words = ProactiveSettings.watchWords(app)
        val hit = words.firstOrNull { all.contains(it, true) }
        val project = matchProject(app, all)
        if (hit == null && project == null) return
        val pid = project?.id ?: 0L
        val summary = runCatching {
            app.runner.complete(
                system = "Summarise this email notification in one line, then 'Next:' with one suggested action. British English, under 40 words.",
                user = "From/subject: $title\nPreview: ${text.take(1_500)}" + (project?.let { "\nProject: ${it.name}" } ?: ""),
                source = "email-watch", projectId = pid, maxTokens = 120,
            ).trim()
        }.getOrDefault(text.take(200))
        project?.let { p ->
            val path = "inbox/${LocalDate.now()}.md"
            val old = runCatching { app.files.read(p.id, path, 200_000) }.getOrDefault("# Inbox ${LocalDate.now()}\n")
            app.files.write(p.id, path, "$old\n- **$title**: $summary\n")
        }
        notifyProactive(context, (key.hashCode() and 0xFFFF) + 30_000,
            "📧 ${project?.name ?: hit}: $title", summary, project?.id)
    }
}
