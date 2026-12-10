package com.asd.coworker.agent

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.asd.coworker.CoworkerApp
import com.asd.coworker.R
import com.asd.coworker.work.RouteService
import com.asd.coworker.ai.Transcriber
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

private fun has(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun needs(what: String) = "Permission for $what isn't granted yet. Ask the user to allow it in Settings → Phone access."

private fun launch(context: Context, intent: Intent) = context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/** Looks up contacts by name: list of (name, number). */
private fun findContacts(context: Context, name: String): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    context.contentResolver.query(
        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
        arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
        "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"), null,
    )?.use { c -> while (c.moveToNext() && out.size < 10) out += (c.getString(0) ?: "") to (c.getString(1) ?: "") }
    return out
}

/** Phone hardware and system functions: calls, contacts, location, sensors, microphone, media, volume and more. */
fun deviceTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "call_phone",
        "Open the phone dialler with a number (or a contact's number) ready; the user taps call.",
        schema("who" to "Phone number or contact name", required = listOf("who")),
    ) { args ->
        val who = args.arg("who").trim()
        val number = if (who.any { it.isDigit() } && who.count { it.isDigit() } >= 5) who else {
            if (!has(app, Manifest.permission.READ_CONTACTS)) return@tool needs("contacts")
            val found = withContext(Dispatchers.IO) { findContacts(app, who) }
            found.firstOrNull()?.second ?: return@tool "No contact matching \"$who\"."
        }
        launch(app, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))))
        "Dialler opened with $number. The user taps the call button."
    },
    tool(
        "find_contact",
        "Look up a contact's phone numbers by name.",
        schema("name" to "Name or part of it", required = listOf("name")),
    ) { args ->
        if (!has(app, Manifest.permission.READ_CONTACTS)) return@tool needs("contacts")
        withContext(Dispatchers.IO) { findContacts(app, args.arg("name")) }
            .joinToString("\n") { "${it.first}: ${it.second}" }.ifEmpty { "No matching contacts." }
    },
    tool(
        "get_location",
        "Get the phone's current location (coordinates and nearest address).",
        schema(),
    ) {
        if (!has(app, Manifest.permission.ACCESS_FINE_LOCATION) && !has(app, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            return@tool needs("location")
        }
        @SuppressLint("MissingPermission")
        val loc = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<android.location.Location?> { cont ->
                LocationServices.getFusedLocationProviderClient(app)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resume(null) }
            }
        } ?: return@tool "Couldn't get a location fix."
        @Suppress("DEPRECATION")
        val address = runCatching {
            withContext(Dispatchers.IO) { Geocoder(app, Locale.UK).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.getAddressLine(0) }
        }.getOrNull()
        "Lat %.5f, lng %.5f (±%.0f m)%s".format(loc.latitude, loc.longitude, loc.accuracy, address?.let { ". Near: $it" } ?: "")
    },
    tool(
        "start_route_recording",
        "Start recording a walk, run or ride with GPS (keeps going with the screen off) so it can be saved as a route.",
        schema("name" to "Name for the route, e.g. Morning walk"),
    ) { args ->
        if (!has(app, Manifest.permission.ACCESS_FINE_LOCATION)) return@tool needs("precise location")
        val current = RouteService.state.value
        if (current.recording) return@tool "Already recording \"${current.name}\": ${RouteService.summary(current)}."
        val name = args.optArg("name") ?: "Walk"
        withContext(Dispatchers.Main) { RouteService.start(app, projectId, name) }
        "Started recording \"$name\" with GPS. A notification shows the distance and has a Stop and save button. Ask me to stop when the walk is finished."
    },
    tool(
        "stop_route_recording",
        "Stop the GPS route recording and save it in the project as a GPX route file.",
        schema(),
    ) {
        if (!RouteService.state.value.recording) {
            return@tool RouteService.state.value.lastSaved?.let { "Nothing is recording. The last route was saved as $it." } ?: "Nothing is recording."
        }
        withContext(Dispatchers.Main) { RouteService.stop(app) }
        val saved = withTimeoutOrNull(5_000) {
            while (RouteService.state.value.recording) kotlinx.coroutines.delay(200)
            RouteService.state.value
        }
        when {
            saved == null -> "Stopping… the route will appear in routes/ shortly."
            saved.lastSaved == null -> "Stopped, but too few GPS points were recorded to save a route."
            else -> "Saved ${saved.lastSaved} (${saved.lastSummary}). It's a GPX file: share it to Google My Maps, OS Maps, Komoot, Strava or Garmin to use it as a route."
        }
    },
    tool(
        "route_status",
        "Show how the current GPS route recording is going (distance, time, pace).",
        schema(),
    ) {
        val s = RouteService.state.value
        if (s.recording) "Recording \"${s.name}\": ${RouteService.summary(s)}."
        else s.lastSaved?.let { "Not recording. Last route: $it (${s.lastSummary})." } ?: "Not recording."
    },
    tool(
        "read_sensors",
        "Read the phone's sensors once: light, air pressure, proximity, motion, compass heading, step count and temperature where available.",
        schema(),
    ) {
        val sm = app.getSystemService(SensorManager::class.java)
        suspend fun once(type: Int): FloatArray? {
            val sensor = sm.getDefaultSensor(type) ?: return null
            return withTimeoutOrNull(2_000) {
                suspendCancellableCoroutine { cont ->
                    val l = object : SensorEventListener {
                        override fun onSensorChanged(e: SensorEvent) {
                            sm.unregisterListener(this)
                            if (cont.isActive) cont.resume(e.values.clone())
                        }
                        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                    }
                    sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
                    cont.invokeOnCancellation { sm.unregisterListener(l) }
                }
            }
        }
        val lines = mutableListOf<String>()
        once(Sensor.TYPE_LIGHT)?.let { lines += "Light: %.0f lux".format(it[0]) }
        once(Sensor.TYPE_PRESSURE)?.let { lines += "Air pressure: %.1f hPa".format(it[0]) }
        once(Sensor.TYPE_PROXIMITY)?.let { lines += "Proximity: %.1f cm".format(it[0]) }
        once(Sensor.TYPE_AMBIENT_TEMPERATURE)?.let { lines += "Temperature: %.1f °C".format(it[0]) }
        once(Sensor.TYPE_RELATIVE_HUMIDITY)?.let { lines += "Humidity: %.0f%%".format(it[0]) }
        val acc = once(Sensor.TYPE_ACCELEROMETER)
        val mag = once(Sensor.TYPE_MAGNETIC_FIELD)
        if (acc != null) lines += "Acceleration x/y/z: %.2f / %.2f / %.2f m/s² (%s)".format(acc[0], acc[1], acc[2], if (acc[2] > 8) "lying face up" else if (acc[2] < -8) "face down" else "upright or moving")
        if (acc != null && mag != null) {
            val r = FloatArray(9); val o = FloatArray(3)
            if (SensorManager.getRotationMatrix(r, null, acc, mag)) {
                SensorManager.getOrientation(r, o)
                lines += "Compass heading: %.0f°".format((Math.toDegrees(o[0].toDouble()) + 360) % 360)
            }
        }
        if (has(app, Manifest.permission.ACTIVITY_RECOGNITION)) once(Sensor.TYPE_STEP_COUNTER)?.let { lines += "Steps since boot: %.0f".format(it[0]) }
        lines.joinToString("\n").ifEmpty { "No sensor readings available." }
    },
    tool(
        "monitor_device",
        "Monitor vibration, sound level/pitch, light, magnetic field or air pressure for a number of seconds and report statistics " +
            "(mean, peaks, spikes, dominant frequency). Use it to analyse e.g. a machine's vibration or noise. Saves the data to the project.",
        schema(
            "sensors" to "Comma-separated: vibration, sound, light, magnetic, pressure",
            "seconds" to "How long to record (5-120, default 15)",
            required = listOf("sensors"),
        ),
    ) { args ->
        val wanted = args.arg("sensors").split(',').mapNotNull { s ->
            MonitorChannel.entries.firstOrNull { it.name.equals(s.trim(), true) || it.label.equals(s.trim(), true) }
        }.toSet().intersect(SensorMonitor.available(app))
        if (wanted.isEmpty()) return@tool "None of those sensors are available. Options: ${SensorMonitor.available(app).joinToString { it.name.lowercase() }}"
        if (MonitorChannel.SOUND in wanted && !has(app, Manifest.permission.RECORD_AUDIO)) return@tool needs("the microphone")
        val seconds = args.optArg("seconds")?.toIntOrNull()?.coerceIn(5, 120) ?: 15
        val samples = SensorMonitor.capture(app, wanted, seconds)
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.UK).format(Date())
        val path = "monitors/monitor_$stamp.csv"
        withContext(Dispatchers.IO) { app.files.write(projectId, path, SensorMonitor.csv(samples)) }
        val stats = wanted.mapNotNull { SensorMonitor.stats(it, samples) }
        "Recorded $seconds s. Data saved to $path.\n" + stats.joinToString("\n") { it.describe() }
    },
    tool(
        "listen",
        "Record a few seconds from the microphone and transcribe what was said (e.g. to capture a quick note).",
        schema("seconds" to "5-60, default 10"),
    ) { args ->
        if (!has(app, Manifest.permission.RECORD_AUDIO)) return@tool needs("the microphone")
        val seconds = args.optArg("seconds")?.toIntOrNull()?.coerceIn(5, 60) ?: 10
        val file = app.files.resolve(projectId, "media/listen_${System.currentTimeMillis()}.m4a")
        file.parentFile?.mkdirs()
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(app) else android.media.MediaRecorder()
        try {
            r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16_000)
            r.setAudioChannels(1)
            r.setOutputFile(file.path)
            r.prepare(); r.start()
            kotlinx.coroutines.delay(seconds * 1000L)
            r.stop()
        } finally {
            r.release()
        }
        val text = Transcriber.transcribe(app, file)
        "Heard (${file.name}): $text"
    },
    tool(
        "media_control",
        "Control whatever is playing (music, podcasts, video).",
        schema("action" to "play, pause, play_pause, next or previous", required = listOf("action")),
    ) { args ->
        val code = when (args.arg("action").lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val am = app.getSystemService(AudioManager::class.java)
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        "Sent ${args.arg("action")}."
    },
    tool(
        "set_volume",
        "Set a volume level.",
        schema("stream" to "media, ring, alarm or notification", "percent" to "0-100", required = listOf("stream", "percent")),
    ) { args ->
        val stream = when (args.arg("stream").lowercase()) {
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            else -> AudioManager.STREAM_MUSIC
        }
        val am = app.getSystemService(AudioManager::class.java)
        val pct = args.arg("percent").toIntOrNull()?.coerceIn(0, 100) ?: error("percent must be 0-100")
        runCatching { am.setStreamVolume(stream, am.getStreamMaxVolume(stream) * pct / 100, AudioManager.FLAG_SHOW_UI) }
            .fold({ "${args.arg("stream")} volume set to $pct%" }, { "Couldn't change that volume (Do Not Disturb may block it): ${it.message}" })
    },
    tool(
        "vibrate",
        "Vibrate the phone (e.g. as a nudge).",
        schema("ms" to "Duration in milliseconds, default 400"),
    ) { args ->
        val ms = args.optArg("ms")?.toLongOrNull()?.coerceIn(50, 5_000) ?: 400
        app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        "Vibrated for $ms ms."
    },
    tool(
        "clipboard",
        "Read or set the clipboard.",
        schema("action" to "get or set", "text" to "Text to copy when setting", required = listOf("action")),
    ) { args ->
        val cm = app.getSystemService(ClipboardManager::class.java)
        if (args.arg("action").equals("set", true)) {
            cm.setPrimaryClip(ClipData.newPlainText("A.S.D Coworker", args.arg("text")))
            "Copied to the clipboard."
        } else {
            cm.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()?.take(5_000)?.ifBlank { null } ?: "The clipboard is empty."
        }
    },
    tool(
        "show_notification",
        "Show a notification on the phone (e.g. a reminder or result to glance at later).",
        schema("title" to "Title", "text" to "Body text", required = listOf("title", "text")),
    ) { args ->
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("agent", "Agent messages", NotificationManager.IMPORTANCE_DEFAULT))
        val n = NotificationCompat.Builder(app, "agent").setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle(args.arg("title")).setContentText(args.arg("text"))
            .setStyle(NotificationCompat.BigTextStyle().bigText(args.arg("text"))).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(app).notify((System.currentTimeMillis() % 100_000).toInt(), n) }
        "Notification shown."
    },
    tool(
        "open_settings",
        "Open a phone settings page for the user (they make the change).",
        schema("page" to "wifi, bluetooth, battery, location, sound, display, notifications, apps, do_not_disturb or nfc", required = listOf("page")),
    ) { args ->
        val action = when (args.arg("page").lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "notifications" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
            "do_not_disturb", "dnd" -> Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action)
        if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) intent.putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
        runCatching { launch(app, intent) }.fold({ "Opened ${args.arg("page")} settings." }, { launch(app, Intent(Settings.ACTION_SETTINGS)); "Opened Settings." })
    },
    tool(
        "use_camera",
        "Open the phone camera for the user: scan barcodes/QR codes (several at once), read printed text, or take a photo. " +
            "Returns the codes or text, or the saved photo's path (then use look_at_image on it).",
        schema("mode" to "scan, text or photo", required = listOf("mode")),
    ) { args ->
        val mode = when (args.arg("mode").lowercase()) {
            "text", "ocr", "read" -> com.asd.coworker.ui.CameraActivity.MODE_TEXT
            "photo", "picture" -> com.asd.coworker.ui.CameraActivity.MODE_PHOTO
            else -> com.asd.coworker.ui.CameraActivity.MODE_SCAN
        }
        com.asd.coworker.ui.CameraBroker.request(app, mode, projectId) ?: "The user closed the camera without a result."
    },
    tool(
        "device_info",
        "Phone model, Android version, free storage and connectivity.",
        schema(),
    ) {
        val stat = StatFs(Environment.getDataDirectory().path)
        val free = stat.availableBytes / 1_073_741_824.0
        val total = stat.totalBytes / 1_073_741_824.0
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}). " +
            "Storage: %.1f GB free of %.0f GB.".format(free, total)
    },
)

@Suppress("unused")
private fun unusedFileRef(f: File) = f
