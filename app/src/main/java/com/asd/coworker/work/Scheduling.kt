package com.asd.coworker.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.asd.coworker.MainActivity
import com.asd.coworker.R
import com.asd.coworker.app
import com.asd.coworker.data.RunLog
import com.asd.coworker.data.Schedule
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Turns Schedule rows into WorkManager jobs. Work survives reboots and app restarts. */
object ScheduleManager {
    private fun periodicName(id: Long) = "schedule_${id}_periodic"
    private fun dailyName(id: Long) = "schedule_${id}_daily"
    private fun nowName(id: Long) = "schedule_${id}_now"

    private val networkConstraint = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /**
     * Enqueue (or cancel) the work for a schedule. [fromWorker] is true when a daily run re-arms itself:
     * the next run is appended after the current one instead of replacing (and cancelling) it.
     */
    fun apply(context: Context, schedule: Schedule, fromWorker: Boolean = false) {
        val wm = WorkManager.getInstance(context)
        if (!schedule.enabled) {
            cancel(context, schedule.id)
            return
        }
        val data = workDataOf(ScheduledAgentWorker.KEY_ID to schedule.id)
        if (schedule.mode == Schedule.MODE_INTERVAL) {
            wm.cancelUniqueWork(dailyName(schedule.id))
            val request = PeriodicWorkRequestBuilder<ScheduledAgentWorker>(
                schedule.intervalMinutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES,
            ).setInputData(data).setConstraints(networkConstraint).build()
            wm.enqueueUniquePeriodicWork(periodicName(schedule.id), ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            wm.cancelUniqueWork(periodicName(schedule.id))
            val request = OneTimeWorkRequestBuilder<ScheduledAgentWorker>()
                .setInitialDelay(millisUntil(schedule.hour, schedule.minute), TimeUnit.MILLISECONDS)
                .setInputData(data)
                .setConstraints(networkConstraint)
                .build()
            val policy = if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
            wm.enqueueUniqueWork(dailyName(schedule.id), policy, request)
        }
    }

    fun runNow(context: Context, schedule: Schedule) {
        val request = OneTimeWorkRequestBuilder<ScheduledAgentWorker>()
            .setInputData(workDataOf(ScheduledAgentWorker.KEY_ID to schedule.id, ScheduledAgentWorker.KEY_MANUAL to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(nowName(schedule.id), ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(context: Context, scheduleId: Long) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(periodicName(scheduleId))
        wm.cancelUniqueWork(dailyName(scheduleId))
    }

    fun millisUntil(hour: Int, minute: Int): Long {
        val now = ZonedDateTime.now()
        var next = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next).toMillis()
    }
}

class ScheduledAgentWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val id = inputData.getLong(KEY_ID, -1)
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val schedule = app.db.schedules().get(id) ?: return Result.success()
        if (!schedule.enabled && !manual) return Result.success()

        val log = app.runner.runSchedule(schedule)
        if (schedule.notify || manual) Notifications.runFinished(applicationContext, schedule, log)

        if (!manual && schedule.mode == Schedule.MODE_DAILY) {
            app.db.schedules().get(id)?.let { ScheduleManager.apply(applicationContext, it, fromWorker = true) }
        }
        return Result.success()
    }

    companion object {
        const val KEY_ID = "scheduleId"
        const val KEY_MANUAL = "manual"
    }
}

object Notifications {
    private const val CHANNEL_RUNS = "runs"

    fun createChannels(context: Context) {
        val channel = NotificationChannel(CHANNEL_RUNS, "Scheduled task results", NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = "Results from scheduled agent runs"
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun runFinished(context: Context, schedule: Schedule, log: RunLog) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (log.ok) schedule.name else "${schedule.name} failed"
        val notification = NotificationCompat.Builder(context, CHANNEL_RUNS)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle(title)
            .setContentText(log.output.take(200))
            .setStyle(NotificationCompat.BigTextStyle().bigText(log.output.take(1500)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(schedule.id.toInt(), notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call; nothing to do.
        }
    }
}
