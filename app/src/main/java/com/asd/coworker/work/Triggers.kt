package com.asd.coworker.work

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.asd.coworker.R
import com.asd.coworker.agent.WorkflowRunner
import com.asd.coworker.app
import com.asd.coworker.data.Trigger
import com.asd.coworker.data.decodeMap
import com.asd.coworker.ui.RunWorkflowActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

object TriggerTypes {
    const val ARRIVE = "ARRIVE"
    const val LEAVE = "LEAVE"
    const val CHARGING = "CHARGING"
    const val WIFI = "WIFI"
    const val NOTIFICATION = "NOTIFICATION"
    const val LINK = "LINK"

    val all = listOf(ARRIVE, LEAVE, CHARGING, WIFI, NOTIFICATION, LINK)

    fun label(type: String) = when (type) {
        ARRIVE -> "Arrive at a place"
        LEAVE -> "Leave a place"
        CHARGING -> "Phone starts charging"
        WIFI -> "Connected to Wi-Fi"
        NOTIFICATION -> "A notification arrives"
        LINK -> "NFC tag or link"
        else -> type
    }

    fun linkFor(workflowId: Long) = "asdcoworker://run/$workflowId"
}

/** Arms and fires workflow triggers. */
object TriggerManager {
    private const val CHANNEL = "triggers"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun describe(t: Trigger): String {
        val c = decodeMap(t.config)
        val detail = when (t.type) {
            TriggerTypes.ARRIVE, TriggerTypes.LEAVE -> "${c["label"] ?: "place"} (${c["radius"] ?: "150"} m)"
            TriggerTypes.CHARGING, TriggerTypes.WIFI -> "at most every ${c["cooldown"] ?: "60"} min"
            TriggerTypes.NOTIFICATION -> listOfNotNull(c["app"]?.let { "from $it" }, c["contains"]?.let { "containing \"$it\"" })
                .joinToString(" ").ifEmpty { "any notification" }
            TriggerTypes.LINK -> TriggerTypes.linkFor(t.workflowId)
            else -> ""
        }
        return "${TriggerTypes.label(t.type)}: $detail · ${if (t.autoRun) "runs automatically" else "asks with a notification"}"
    }

    private fun cooldownMinutes(t: Trigger): Long {
        val set = decodeMap(t.config)["cooldown"]?.toLongOrNull()
        return set ?: when (t.type) {
            TriggerTypes.CHARGING, TriggerTypes.WIFI -> 60
            TriggerTypes.NOTIFICATION -> 5
            else -> 1
        }
    }

    /** Re-arms everything: geofences and condition-based work. Call after changes and on boot. */
    fun sync(context: Context) {
        scope.launch {
            val app = context.app
            val triggers = app.db.triggers().enabled()
            val wm = WorkManager.getInstance(context)
            // Condition triggers (charging, Wi-Fi) use WorkManager constraints.
            app.db.triggers().forAllIds().forEach { id ->
                if (triggers.none { it.id == id && (it.type == TriggerTypes.CHARGING || it.type == TriggerTypes.WIFI) }) {
                    wm.cancelUniqueWork("trigger_$id")
                }
            }
            triggers.filter { it.type == TriggerTypes.CHARGING || it.type == TriggerTypes.WIFI }.forEach { arm(context, it, ExistingWorkPolicy.KEEP) }
            syncGeofences(context, triggers.filter { it.type == TriggerTypes.ARRIVE || it.type == TriggerTypes.LEAVE })
        }
    }

    /** Waits for the trigger's condition; after firing, the next wait starts after the cooldown. */
    fun arm(context: Context, t: Trigger, policy: ExistingWorkPolicy, delayMinutes: Long = 0) {
        val constraints = Constraints.Builder().apply {
            if (t.type == TriggerTypes.CHARGING) setRequiresCharging(true)
            if (t.type == TriggerTypes.WIFI) setRequiredNetworkType(NetworkType.UNMETERED)
        }.build()
        val request = OneTimeWorkRequestBuilder<TriggerWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setInputData(workDataOf("triggerId" to t.id))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("trigger_${t.id}", policy, request)
    }

    private fun geofenceIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, GeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    fun hasBackgroundLocation(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun syncGeofences(context: Context, triggers: List<Trigger>) {
        val client = LocationServices.getGeofencingClient(context)
        client.removeGeofences(geofenceIntent(context))
        if (triggers.isEmpty() || !hasBackgroundLocation(context)) return
        val fences = triggers.mapNotNull { t ->
            val c = decodeMap(t.config)
            val lat = c["lat"]?.toDoubleOrNull() ?: return@mapNotNull null
            val lng = c["lng"]?.toDoubleOrNull() ?: return@mapNotNull null
            val radius = (c["radius"]?.toFloatOrNull() ?: 150f).coerceAtLeast(100f)
            Geofence.Builder()
                .setRequestId("trigger_${t.id}")
                .setCircularRegion(lat, lng, radius)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(if (t.type == TriggerTypes.ARRIVE) Geofence.GEOFENCE_TRANSITION_ENTER else Geofence.GEOFENCE_TRANSITION_EXIT)
                .build()
        }
        if (fences.isEmpty()) return
        val request = GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(fences).build()
        client.addGeofences(request, geofenceIntent(context))
            .addOnFailureListener { Log.w("Triggers", "Geofence registration failed: ${it.message}") }
    }

    /** Fires a trigger: runs its workflow in the background, or posts a notification to tap. */
    suspend fun fire(context: Context, triggerId: Long, input: String = "") {
        val app = context.app
        val t = app.db.triggers().get(triggerId) ?: return
        if (!t.enabled) return
        val now = System.currentTimeMillis()
        if (t.lastFired != null && now - t.lastFired < cooldownMinutes(t) * 60_000) return
        app.db.triggers().update(t.copy(lastFired = now))
        val wf = app.db.workflows().get(t.workflowId) ?: return
        if (t.autoRun) {
            WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<WorkflowWorker>()
                    .setInputData(workDataOf("workflowId" to wf.id, "input" to input.take(4000)))
                    .build()
            )
        } else {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Workflow triggers", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(
                context, t.id.toInt(),
                RunWorkflowActivity.intent(context, wf.id).putExtra(RunWorkflowActivity.EXTRA_INPUT, input.take(4000))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_agent)
                .setContentTitle("Run ${wf.name}?")
                .setContentText(TriggerTypes.label(t.type) + if (input.isNotBlank()) ": ${input.take(80)}" else "")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .addAction(R.drawable.ic_stat_agent, "Run", open)
                .setAutoCancel(true)
                .build()
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ||
                android.os.Build.VERSION.SDK_INT < 33
            ) {
                runCatching { NotificationManagerCompat.from(context).notify(20_000 + t.id.toInt(), n) }
            }
        }
    }
}

/** Fires charging / Wi-Fi triggers when WorkManager sees the condition, then re-arms after the cooldown. */
class TriggerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong("triggerId", -1)
        val t = applicationContext.app.db.triggers().get(id) ?: return Result.success()
        if (!t.enabled) return Result.success()
        TriggerManager.fire(applicationContext, id)
        val cooldown = decodeMap(t.config)["cooldown"]?.toLongOrNull() ?: 60
        TriggerManager.arm(applicationContext, t, ExistingWorkPolicy.APPEND_OR_REPLACE, cooldown)
        return Result.success()
    }
}

/** Runs a workflow with nobody watching (auto-run triggers). "Ask first" tools are declined. */
class WorkflowWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val wf = app.db.workflows().get(inputData.getLong("workflowId", -1)) ?: return Result.success()
        val ok = WorkflowRunner(app).run(wf, approve = { false }, input = inputData.getString("input").orEmpty()) { }
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("runs", "Scheduled task results", NotificationManager.IMPORTANCE_DEFAULT))
        val n = NotificationCompat.Builder(applicationContext, "runs")
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle(if (ok) "${wf.name} finished" else "${wf.name} had problems")
            .setContentText("Open the app to see the results in the project's runs folder.")
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(30_000 + wf.id.toInt(), n) }
        return Result.success()
    }
}

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val ids = event.triggeringGeofences.orEmpty().mapNotNull { it.requestId.removePrefix("trigger_").toLongOrNull() }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ids.forEach { TriggerManager.fire(context, it) }
            } finally {
                pending.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            TriggerManager.sync(context)
        }
    }
}

/** Watches notifications for NOTIFICATION triggers. The user enables it in Android's notification access settings. */
class NotificationTriggerService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val extras: Bundle = sbn.notification.extras
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = (extras.getCharSequence("android.bigText") ?: extras.getCharSequence("android.text"))?.toString().orEmpty()
        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)
        scope.launch {
            runCatching { EmailWatch.onNotification(applicationContext, sbn.packageName, appLabel, title, text) }
            applicationContext.app.db.triggers().enabled().filter { it.type == TriggerTypes.NOTIFICATION }.forEach { t ->
                val c = decodeMap(t.config)
                val appOk = c["app"].isNullOrBlank() ||
                    appLabel.contains(c["app"]!!, true) || sbn.packageName.contains(c["app"]!!, true)
                val words = c["contains"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val textOk = words.isEmpty() || words.any { "$title $text".contains(it, true) }
                if (appOk && textOk) TriggerManager.fire(applicationContext, t.id, "$appLabel — $title: $text")
            }
        }
    }
}

/** Entry point for asdcoworker://run/<id> links and NFC tags. Only workflows with an enabled link trigger run. */
class LinkRunActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.data?.lastPathSegment?.toLongOrNull()
        CoroutineScope(Dispatchers.Main).launch {
            val allowed = id != null && kotlinx.coroutines.withContext(Dispatchers.IO) {
                app.db.triggers().forWorkflow(id).any { it.enabled && it.type == TriggerTypes.LINK }
            }
            if (allowed && id != null) {
                startActivity(RunWorkflowActivity.intent(this@LinkRunActivity, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                android.widget.Toast.makeText(this@LinkRunActivity, "That workflow doesn't have a link trigger switched on.", android.widget.Toast.LENGTH_LONG).show()
            }
            finish()
        }
    }
}
