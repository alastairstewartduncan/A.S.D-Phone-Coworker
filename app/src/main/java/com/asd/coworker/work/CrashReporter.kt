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

    fun reports(context: Context): List<File> = dir(context).listFiles()?.sortedByDescending { it.name }.orEmpty()

    /** Reports not yet shown to the user. */
    fun unseen(context: Context): List<File> {
        val seen = context.getSharedPreferences("crashes", Context.MODE_PRIVATE).getLong("seen", 0)
        return reports(context).filter { (it.name.removePrefix("crash-").removeSuffix(".txt").toLongOrNull() ?: 0) > seen }
    }

    fun markSeen(context: Context) =
        context.getSharedPreferences("crashes", Context.MODE_PRIVATE).edit().putLong("seen", System.currentTimeMillis()).apply()

    fun clear(context: Context) { reports(context).forEach { it.delete() } }

    fun share(context: Context, file: File) {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "A.S.D Coworker crash report")
            .putExtra(Intent.EXTRA_TEXT, file.readText()), "Share crash report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
