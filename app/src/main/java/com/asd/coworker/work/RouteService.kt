package com.asd.coworker.work

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.asd.coworker.MainActivity
import com.asd.coworker.R
import com.asd.coworker.app
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class RoutePoint(val lat: Double, val lng: Double, val ele: Double?, val time: Long, val accuracy: Float)

data class RouteState(
    val recording: Boolean = false,
    val projectId: Long = 0,
    val name: String = "",
    val startedAt: Long = 0,
    val points: List<RoutePoint> = emptyList(),
    val distanceM: Double = 0.0,
    /** Project-relative path of the last route saved. */
    val lastSaved: String? = null,
    val lastSummary: String? = null,
)

/**
 * Records a walk (or run or ride) as a GPS track while the screen is off, then saves it in the
 * project as a GPX route that maps apps (Google My Maps, OS Maps, Komoot, Strava, Garmin) can import.
 */
class RouteService : Service() {
    private var callback: LocationCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopTracking(); return START_NOT_STICKY }
            else -> startTracking(intent)
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startTracking(intent: Intent?) {
        val projectId = intent?.getLongExtra(EXTRA_PROJECT, 0) ?: 0
        val name = intent?.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Walk" }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("route", "Route recording", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification("Recording \"$name\"", "Waiting for GPS…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        _state.value = RouteState(recording = true, projectId = projectId, name = name, startedAt = System.currentTimeMillis(),
            lastSaved = _state.value.lastSaved, lastSummary = _state.value.lastSummary)

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 4_000)
            .setMinUpdateDistanceMeters(3f)
            .build()
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.forEach { add(it) }
            }
        }
        callback = cb
        LocationServices.getFusedLocationProviderClient(this).requestLocationUpdates(request, cb, Looper.getMainLooper())
    }

    private fun add(loc: Location) {
        if (loc.accuracy > 35f) return // ignore poor fixes so the track doesn't zig-zag
        val s = _state.value
        if (!s.recording) return
        val point = RoutePoint(loc.latitude, loc.longitude, if (loc.hasAltitude()) loc.altitude else null, loc.time, loc.accuracy)
        val last = s.points.lastOrNull()
        val step = last?.let { distance(it, point) } ?: 0.0
        if (last != null && step < 2.0) return
        _state.value = s.copy(points = s.points + point, distanceM = s.distanceM + step)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification("Recording \"${s.name}\"", summary(_state.value)))
    }

    private fun stopTracking() {
        callback?.let { LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(it) }
        callback = null
        val s = _state.value
        if (s.recording) {
            val saved = runCatching { save(this, s) }.getOrNull()
            _state.value = s.copy(recording = false, lastSaved = saved, lastSummary = summary(s))
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        callback?.let { LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(it) }
        super.onDestroy()
    }

    private fun notification(title: String, text: String) = NotificationCompat.Builder(this, "route")
        .setSmallIcon(R.drawable.ic_stat_agent)
        .setContentTitle(title)
        .setContentText(text)
        .setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Stop and save", PendingIntent.getService(this, 1,
            Intent(this, RouteService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        const val ACTION_STOP = "stop"
        const val EXTRA_PROJECT = "project"
        const val EXTRA_NAME = "name"
        private const val NOTIFICATION_ID = 4711

        private val _state = MutableStateFlow(RouteState())
        val state: StateFlow<RouteState> = _state.asStateFlow()

        fun start(context: Context, projectId: Long, name: String) {
            context.startForegroundService(
                Intent(context, RouteService::class.java).putExtra(EXTRA_PROJECT, projectId).putExtra(EXTRA_NAME, name)
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RouteService::class.java).setAction(ACTION_STOP))
        }

        fun distance(a: RoutePoint, b: RoutePoint): Double {
            val out = FloatArray(1)
            Location.distanceBetween(a.lat, a.lng, b.lat, b.lng, out)
            return out[0].toDouble()
        }

        fun summary(s: RouteState): String {
            val mins = ((s.points.lastOrNull()?.time ?: System.currentTimeMillis()) - s.startedAt).coerceAtLeast(0) / 60_000
            val km = s.distanceM / 1000
            val pace = if (km > 0.05) " · %.1f min/km".format(Locale.UK, mins / km) else ""
            return "%.2f km · %d min · %d points%s".format(Locale.UK, km, mins, s.points.size, pace)
        }

        /** Saves the track as GPX in the project's routes/ folder and returns the relative path. */
        fun save(context: Context, s: RouteState): String? {
            if (s.points.size < 2) return null
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm"))
            val safe = s.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-').ifBlank { "route" }
            val path = "routes/$stamp-$safe.gpx"
            fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val gpx = buildString {
                appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
                appendLine("""<gpx version="1.1" creator="A.S.D Coworker" xmlns="http://www.topografix.com/GPX/1/1">""")
                appendLine("  <metadata><name>${esc(s.name)}</name><time>${Instant.ofEpochMilli(s.startedAt)}</time></metadata>")
                appendLine("  <trk><name>${esc(s.name)}</name><trkseg>")
                s.points.forEach { p ->
                    append("    <trkpt lat=\"%.6f\" lon=\"%.6f\">".format(Locale.US, p.lat, p.lng))
                    p.ele?.let { append("<ele>%.1f</ele>".format(Locale.US, it)) }
                    appendLine("<time>${Instant.ofEpochMilli(p.time)}</time></trkpt>")
                }
                appendLine("  </trkseg></trk>")
                appendLine("</gpx>")
            }
            context.app.files.write(s.projectId, path, gpx)
            return path
        }
    }
}
