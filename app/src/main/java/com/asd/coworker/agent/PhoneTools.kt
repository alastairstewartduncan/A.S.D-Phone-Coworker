package com.asd.coworker.agent

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.asd.coworker.CoworkerApp
import com.asd.coworker.data.Schedule
import com.asd.coworker.work.ScheduleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * Tools that act on the phone. They only run while the app is open (Android blocks starting other
 * apps from the background). Anything that sends or saves on the user's behalf opens the target app
 * pre-filled so the user confirms it there.
 */
fun phoneTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "set_alarm",
        "Set an alarm in the phone's Clock app.",
        schema(
            "hour" to "Hour, 0-23",
            "minute" to "Minute, 0-59",
            "label" to "Optional alarm label",
            required = listOf("hour", "minute"),
        ),
    ) { args ->
        val hour = args.arg("hour").toIntOrNull()?.takeIf { it in 0..23 } ?: error("hour must be 0-23")
        val minute = args.arg("minute").toIntOrNull()?.takeIf { it in 0..59 } ?: error("minute must be 0-59")
        launch(app, Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            args.optArg("label")?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        })
        "Alarm set for %02d:%02d".format(hour, minute)
    },
    tool(
        "set_timer",
        "Start a countdown timer in the Clock app.",
        schema(
            "minutes" to "Length in minutes (decimals allowed, e.g. 0.5)",
            "label" to "Optional timer label",
            required = listOf("minutes"),
        ),
    ) { args ->
        val seconds = ((args.arg("minutes").toDoubleOrNull() ?: error("minutes must be a number")) * 60).toInt()
        require(seconds in 1..86_400) { "Timer must be between 1 second and 24 hours" }
        launch(app, Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            args.optArg("label")?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        })
        "Timer started for ${seconds / 60} min ${seconds % 60} s"
    },
    tool(
        "list_calendar_events",
        "List upcoming events from the phone's calendars.",
        schema("days" to "How many days ahead to look (default 7)"),
    ) { args ->
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return@tool "Calendar access isn't allowed yet. Ask the user to open Settings → Phone access → Allow calendar."
        }
        val days = args.optArg("days")?.toIntOrNull()?.coerceIn(1, 60) ?: 7
        withContext(Dispatchers.IO) { listEvents(app, days) }
    },
    tool(
        "create_calendar_event",
        "Open the Calendar app with a new event filled in; the user taps Save.",
        schema(
            "title" to "Event title",
            "start" to "Start, format yyyy-MM-dd HH:mm (or yyyy-MM-dd for all day)",
            "end" to "Optional end, same format (default: 1 hour after start)",
            "location" to "Optional location",
            "description" to "Optional notes",
            required = listOf("title", "start"),
        ),
    ) { args ->
        val (start, allDay) = parseWhen(args.arg("start"))
        val end = args.optArg("end")?.let { parseWhen(it).first } ?: (start + if (allDay) 86_400_000L else 3_600_000L)
        launch(app, Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, args.arg("title"))
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            args.optArg("location")?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
            args.optArg("description")?.let { putExtra(CalendarContract.Events.DESCRIPTION, it) }
        })
        "Opened Calendar with \"${args.arg("title")}\" filled in. The user needs to tap Save."
    },
    tool(
        "open_app",
        "Open an installed app by name, e.g. Spotify, Maps, Garmin Connect.",
        schema("name" to "App name", required = listOf("name")),
    ) { args ->
        val name = args.arg("name").trim()
        val apps = withContext(Dispatchers.IO) { launchableApps(app) }
        val match = apps.firstOrNull { it.first.equals(name, ignoreCase = true) }
            ?: apps.firstOrNull { it.first.contains(name, ignoreCase = true) }
            ?: return@tool "No app called \"$name\". Installed apps include: " + apps.joinToString(", ") { it.first }.take(1500)
        val intent = app.packageManager.getLaunchIntentForPackage(match.second) ?: error("${match.first} can't be opened")
        launch(app, intent)
        "Opened ${match.first}"
    },
    tool(
        "open_url",
        "Open a web page or link in the browser or matching app.",
        schema("url" to "Full URL", required = listOf("url")),
    ) { args ->
        val url = args.arg("url")
        require(url.startsWith("http://") || url.startsWith("https://")) { "Only http(s) links" }
        launch(app, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        "Opened $url"
    },
    tool(
        "draft_text_message",
        "Open Messages with a text drafted; the user reviews and sends it.",
        schema(
            "to" to "Phone number (optional)",
            "text" to "Message text",
            required = listOf("text"),
        ),
    ) { args ->
        val to = args.optArg("to").orEmpty()
        launch(app, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(to))).apply {
            putExtra("sms_body", args.arg("text"))
        })
        "Opened Messages with the draft. The user needs to press send."
    },
    tool(
        "draft_email",
        "Open the email app with an email drafted; the user reviews and sends it.",
        schema(
            "to" to "Recipient address (optional)",
            "subject" to "Subject",
            "body" to "Body text",
            required = listOf("subject", "body"),
        ),
    ) { args ->
        launch(app, Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            args.optArg("to")?.let { putExtra(Intent.EXTRA_EMAIL, arrayOf(it)) }
            putExtra(Intent.EXTRA_SUBJECT, args.arg("subject"))
            putExtra(Intent.EXTRA_TEXT, args.arg("body"))
        })
        "Opened email with the draft. The user needs to press send."
    },
    tool(
        "navigate_to",
        "Start Google Maps directions to a place or address.",
        schema(
            "destination" to "Place name, postcode or address",
            "mode" to "Optional: driving, walking, bicycling or transit",
            required = listOf("destination"),
        ),
    ) { args ->
        val mode = when (args.optArg("mode")?.lowercase()) {
            "walking" -> "w"; "bicycling", "cycling" -> "b"; "transit" -> "r"; else -> "d"
        }
        val dest = args.arg("destination")
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(dest)}&mode=$mode"))
        try {
            launch(app, nav)
        } catch (_: ActivityNotFoundException) {
            launch(app, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(dest)}")))
        }
        "Started directions to $dest"
    },
    tool(
        "flashlight",
        "Turn the phone's torch on or off.",
        schema("on" to "true to turn on, false to turn off", required = listOf("on")),
    ) { args ->
        val on = args.arg("on").equals("true", ignoreCase = true) || args.arg("on") == "1"
        val cm = app.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: error("No torch on this phone")
        cm.setTorchMode(id, on)
        if (on) "Torch on" else "Torch off"
    },
    tool(
        "device_status",
        "Get battery level, charging state and network connection.",
        schema(),
    ) {
        val bm = app.getSystemService(BatteryManager::class.java)
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val network = when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            else -> "connected"
        }
        "Battery $level%${if (bm.isCharging) ", charging" else ""}. Network: $network."
    },
    tool(
        "create_scheduled_task",
        "Create a recurring task that this app's agent will run automatically, e.g. a daily briefing.",
        schema(
            "name" to "Short task name",
            "prompt" to "What the agent should do each run",
            "time" to "Daily run time HH:MM (24h). Use this OR every_minutes.",
            "every_minutes" to "Repeat interval in minutes (15 or more)",
            required = listOf("name", "prompt"),
        ),
    ) { args ->
        val every = args.optArg("every_minutes")?.toIntOrNull()
        val time = args.optArg("time")?.let { LocalTime.parse(it.trim(), DateTimeFormatter.ofPattern("H:mm")) }
        require(every != null || time != null) { "Give a daily time (HH:MM) or every_minutes" }
        val schedule = Schedule(
            projectId = projectId,
            name = args.arg("name"),
            prompt = args.arg("prompt"),
            mode = if (every != null) Schedule.MODE_INTERVAL else Schedule.MODE_DAILY,
            intervalMinutes = (every ?: 60).coerceAtLeast(15),
            hour = time?.hour ?: 7,
            minute = time?.minute ?: 0,
        )
        val id = app.db.schedules().insert(schedule)
        ScheduleManager.apply(app, schedule.copy(id = id))
        if (every != null) "Scheduled \"${schedule.name}\" every ${schedule.intervalMinutes} minutes. It's listed under Scheduled tasks."
        else "Scheduled \"${schedule.name}\" daily at %02d:%02d. It's listed under Scheduled tasks.".format(schedule.hour, schedule.minute)
    },
)

private fun launch(context: Context, intent: Intent) {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun launchableApps(context: Context): List<Pair<String, String>> {
    val pm = context.packageManager
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(query, 0)
        .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        .distinctBy { it.second }
        .sortedBy { it.first.lowercase() }
}

/** Returns epoch millis and whether it's an all-day date. */
private fun parseWhen(value: String): Pair<Long, Boolean> {
    val v = value.trim().replace('T', ' ').removeSuffix("Z")
    val zone = ZoneId.systemDefault()
    return runCatching {
        LocalDateTime.parse(v.take(16), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")).atZone(zone).toInstant().toEpochMilli() to false
    }.recoverCatching {
        LocalDate.parse(v.take(10)).atStartOfDay(zone).toInstant().toEpochMilli() to true
    }.getOrElse { throw IllegalArgumentException("Use yyyy-MM-dd HH:mm for dates, got \"$value\"") }
}

private fun listEvents(context: Context, days: Int): String {
    val begin = System.currentTimeMillis()
    val end = begin + days * 86_400_000L
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
        ContentUris.appendId(it, begin)
        ContentUris.appendId(it, end)
    }.build()
    val fmt = SimpleDateFormat("EEE d MMM HH:mm", Locale.UK)
    val dayFmt = SimpleDateFormat("EEE d MMM", Locale.UK)
    val lines = mutableListOf<String>()
    context.contentResolver.query(
        uri,
        arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
        ),
        null, null, "${CalendarContract.Instances.BEGIN} ASC",
    )?.use { c ->
        while (c.moveToNext() && lines.size < 60) {
            val title = c.getString(0) ?: "(no title)"
            val start = c.getLong(1)
            val finish = c.getLong(2)
            val allDay = c.getInt(3) == 1
            val location = c.getString(4)?.takeIf { it.isNotBlank() }?.let { " @ $it" }.orEmpty()
            val time = if (allDay) "${dayFmt.format(Date(start))} (all day)"
            else "${fmt.format(Date(start))}–${SimpleDateFormat("HH:mm", Locale.UK).format(Date(finish))}"
            lines += "$time  $title$location"
        }
    }
    return if (lines.isEmpty()) "No events in the next $days days." else lines.joinToString("\n")
}
