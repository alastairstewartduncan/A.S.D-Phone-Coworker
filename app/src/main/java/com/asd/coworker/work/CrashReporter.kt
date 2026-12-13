package com.asd.coworker.work

import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Catches crashes, saves a report (app build, phone, Android version, what happened) and offers it
 * on the next launch so it can be shared or pasted to Claude to fix. Nothing is sent anywhere automatically.
 */
object CrashReporter {
    private fun dir(context: Context) = File(context.filesDir, "crashes").apply { mkdirs() }

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(app, thread.name, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun save(context: Context, thread: String, error: Throwable) {
        val sw = StringWriter().also { error.printStackTrace(PrintWriter(it)) }
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val build = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date())
        val report = buildString {
            appendLine("A.S.D Coworker crash report")
            appendLine("Time: $time")
            appendLine("App build: $build (${info.versionName})")
            appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Thread: $thread")
            appendLine()
            append(sw.toString().take(20_000))
        }
        File(dir(context), "crash-${System.currentTimeMillis()}.txt").writeText(report)
        dir(context).listFiles()?.sortedByDescending { it.name }?.drop(10)?.forEach { it.delete() }
    }

    /**
     * Android also records why the app's process ended (native crash, freeze/ANR, killed for memory). The Java crash
     * handler can't see those, so on each launch we turn any new ones into reports too (Android 11+).
     */
    fun checkExitReasons(context: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val prefs = context.getSharedPreferences("crashes", Context.MODE_PRIVATE)
        val last = prefs.getLong("exit_checked", System.currentTimeMillis() - 86_400_000L)
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        val reasons = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 10) }.getOrDefault(emptyList())
        var newest = last
        // What the on-device model was doing when the last process ended (set by GemmaEngine), then cleared.
        val statePrefs = context.getSharedPreferences(com.asd.coworker.ai.GemmaEngine.STATE_PREFS, Context.MODE_PRIVATE)
        val gemmaLoaded = statePrefs.getString("loaded", null)
        statePrefs.edit().remove("loaded").apply()
        val latest = reasons.maxOfOrNull { it.timestamp }
        for (r in reasons) {
            if (r.timestamp <= last) continue
            newest = maxOf(newest, r.timestamp)
            // Android routinely closes cached apps in the background to free memory. That's normal, not a crash.
            if (r.reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY &&
                r.importance >= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) continue
            val kind = when (r.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash (in a library such as the on-device AI or speech engine)"
                android.app.ApplicationExitInfo.REASON_ANR -> "App froze (not responding)"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by Android to free memory"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Closed by Android for using too much CPU or battery"
                android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Failed to start"
                else -> null // normal exits, and Java crashes (already reported by the handler)
            } ?: continue
            val trace = runCatching { r.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()?.take(15_000)
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date(r.timestamp))
            val report = buildString {
                appendLine("A.S.D Coworker crash report")
                appendLine("Time: $time")
                appendLine("App build: ${info.longVersionCode} (${info.versionName})")
                appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("What happened: $kind")
                appendLine()
                appendLine("Details: ${r.description ?: "-"}")
                appendLine("Memory: ${if (r.pss > 0) "${r.pss / 1024} MB PSS" else "PSS not measured"}, ${r.rss / 1024} MB RSS · importance ${r.importance} (${state(r.importance)})")
                if (r.timestamp == latest && gemmaLoaded != null) appendLine("On-device model loaded: $gemmaLoaded")
                trace?.let { appendLine(); appendLine("Trace:"); append(it) }
            }
            File(dir(context), "crash-${r.timestamp}.txt").writeText(report)
        }
        prefs.edit().putLong("exit_checked", newest.coerceAtLeast(last)).apply()
    }

    private fun state(importance: Int): String = when {
        importance <= 100 -> "on screen"
        importance <= 125 -> "running a foreground service"
        importance <= 230 -> "visible"
        importance <= 300 -> "background service"
        importance < 400 -> "background"
        else -> "cached in the background"
    }

    fun reports(context: Context): List<File> = dir(context).listFiles()?.sortedByDescending { it.name }.orEmpty()

    /** Reports not yet shown to the user. */
    fun unseen(context: Context): List<File> {
        val seen = context.getSharedPreferences("crashes", Context.MODE_PRIVATE).getLong("seen", 0)
        return reports(context).filter { (it.name.removePrefix("crash-").removeSuffix(".txt").toLongOrNull() ?: 0) > seen }
    }

    fun markSeen(context: Context) =
        context.getSharedPreferences("crashes", Context.MODE_PRIVATE).edit().putLong("seen", System.currentTimeMillis()).apply()

    fun clear(context: Context) { reports(context).forEach { it.delete() } }

    private const val REPO = "alastairstewartduncan/A.S.D-Phone-Coworker"

    /**
     * Opens GitHub's "new issue" page with the report filled in. Nothing is filed until you press Submit there,
     * so GitHub's own page is the approval step.
     */
    fun fileIssue(context: Context, file: File) {
        val text = file.readText()
        val lines = text.lines()
        val what = lines.firstOrNull { it.startsWith("What happened: ") }?.removePrefix("What happened: ")
            ?: lines.drop(5).firstOrNull { it.isNotBlank() }?.take(90) ?: "Crash"
        val build = lines.firstOrNull { it.startsWith("App build: ") }?.removePrefix("App build: ")?.substringBefore(' ').orEmpty()
        val title = "Crash: $what" + if (build.isNotBlank()) " (build $build)" else ""
        // GitHub rejects very long URLs (about 8 KB once encoded), so long stack traces are trimmed.
        val body = "Filed from the app's crash reports.\n\n```\n${text.take(2_500)}\n```" +
            if (text.length > 2_500) "\n\n(Trimmed. Use Share in the app for the full report.)" else ""
        val url = "https://github.com/$REPO/issues/new?title=${android.net.Uri.encode(title)}&body=${android.net.Uri.encode(body)}"
        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        context.getSharedPreferences("crashes", Context.MODE_PRIVATE).edit()
            .putStringSet("issued", issued(context) + file.name).apply()
    }

    /** Reports already opened as a GitHub issue. */
    fun issued(context: Context): Set<String> =
        context.getSharedPreferences("crashes", Context.MODE_PRIVATE).getStringSet("issued", emptySet()).orEmpty().toSet()

    fun share(context: Context, file: File) {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "A.S.D Coworker crash report")
            .putExtra(Intent.EXTRA_TEXT, file.readText()), "Share crash report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
