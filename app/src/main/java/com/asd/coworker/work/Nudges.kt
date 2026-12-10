package com.asd.coworker.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.asd.coworker.MainActivity
import com.asd.coworker.R
import com.asd.coworker.agent.formatTask
import com.asd.coworker.app
import com.asd.coworker.data.Project
import com.asd.coworker.data.TaskItem
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Each morning: look across projects and the calendar, and send a short "focus on this" notification. */
class NudgeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val (enabled, time) = app.settings.nudges()
        if (!enabled) return Result.success()
        try {
            val today = LocalDate.now().toString()
            val soon = LocalDate.now().plusDays(2).toString()
            val sb = StringBuilder()
            app.db.projects().all().filter { it.kind == Project.KIND_PROJECT }.forEach { p ->
                val open = app.db.tasks().forProject(p.id).filter { it.status == TaskItem.STATUS_OPEN }
                val urgent = open.filter { it.due.isNotBlank() && it.due <= soon }
                if (open.isNotEmpty()) {
                    sb.appendLine("Project ${p.name}: ${open.size} open tasks")
                    urgent.forEach { sb.appendLine("  ${if (it.due < today) "OVERDUE" else "due soon"} ${formatTask(it)}") }
                }
            }
            if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
                val begin = System.currentTimeMillis()
                val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                    android.content.ContentUris.appendId(it, begin)
                    android.content.ContentUris.appendId(it, begin + 86_400_000L)
                }.build()
                val fmt = SimpleDateFormat("HH:mm", Locale.UK)
                app.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN), null, null, "${CalendarContract.Instances.BEGIN} ASC")
                    ?.use { c -> if (c.count > 0) sb.appendLine("Today's calendar:"); while (c.moveToNext()) sb.appendLine("  ${fmt.format(Date(c.getLong(1)))} ${c.getString(0)}") }
            }
            if (sb.isNotBlank()) {
                val text = app.runner.complete(
                    system = "You write a friendly morning nudge for a busy person: max 3 short bullet points of what to focus on " +
                        "today (overdue first, then meeting prep), then one encouraging line. British English, no preamble.",
                    user = sb.toString(),
                    source = "nudge",
                    maxTokens = 300,
                ).trim()
                app.settings.setLastNudge(text)
                notify(applicationContext, text)
            }
        } catch (_: Exception) {
            // Try again tomorrow.
        }
        schedule(applicationContext, time, fromWorker = true)
        return Result.success()
    }

    private fun notify(context: Context, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("nudges", "Daily nudges", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 11, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, "nudges").setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle("Today's focus").setContentText(text.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(context).notify(8801, n) }
    }

    companion object {
        /** Schedules the next nudge at [time] (HH:MM), or cancels when null. */
        fun schedule(context: Context, time: String?, fromWorker: Boolean = false) {
            val wm = WorkManager.getInstance(context)
            if (time == null) { wm.cancelUniqueWork("nudge"); return }
            val parts = time.split(':')
            val delay = ScheduleManager.millisUntil(parts[0].toIntOrNull() ?: 8, parts.getOrNull(1)?.toIntOrNull() ?: 15)
            wm.enqueueUniqueWork(
                "nudge", if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<NudgeWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).build(),
            )
        }
    }
}
