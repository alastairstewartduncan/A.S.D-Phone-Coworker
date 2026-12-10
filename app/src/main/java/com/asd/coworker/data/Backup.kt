package com.asd.coworker.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.asd.coworker.CoworkerApp
import com.asd.coworker.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.system.exitProcess

/**
 * Backup to a zip anywhere the phone can save (Google Drive, a home server share, Downloads…):
 * the database (chats, projects, agents, skills, workflows), project files and settings.
 * API keys are locked to this phone's Keystore, so they need re-entering after restoring on a new phone.
 */
object Backup {
    private fun roots(context: Context): List<Pair<String, File>> {
        val dataDir = context.filesDir.parentFile ?: context.filesDir
        return listOf(
            "databases" to File(dataDir, "databases"),
            "files/projects" to File(context.filesDir, "projects"),
            "files/datastore" to File(context.filesDir, "datastore"),
        )
    }

    suspend fun export(app: CoworkerApp, target: Uri): Int = withContext(Dispatchers.IO) {
        // Flush the write-ahead log so the .db file is complete.
        runCatching { app.db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
        var count = 0
        app.contentResolver.openOutputStream(target)?.use { out ->
            ZipOutputStream(out.buffered()).use { zip ->
                roots(app).forEach { (prefix, dir) ->
                    if (!dir.exists()) return@forEach
                    dir.walkTopDown().filter { it.isFile }.forEach { f ->
                        zip.putNextEntry(ZipEntry("$prefix/${f.relativeTo(dir).path}"))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        count++
                    }
                }
            }
        } ?: throw IllegalStateException("Couldn't write the backup file")
        count
    }

    /** Replaces the app's data with the backup, then restarts the app. */
    suspend fun restore(app: CoworkerApp, source: Uri) {
        withContext(Dispatchers.IO) {
            val staging = File(app.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
            app.contentResolver.openInputStream(source)?.use { input ->
                ZipInputStream(input.buffered()).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val out = File(staging, entry.name).canonicalFile
                        require(out.path.startsWith(staging.canonicalPath)) { "Bad entry in backup" }
                        if (!entry.isDirectory) {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zip.copyTo(it) }
                        }
                        entry = zip.nextEntry
                    }
                }
            } ?: throw IllegalStateException("Couldn't read the backup file")
            require(File(staging, "databases").exists()) { "That isn't an A.S.D Coworker backup" }
            app.db.close()
            roots(app).forEach { (prefix, dir) ->
                val from = File(staging, prefix)
                if (from.exists()) {
                    dir.deleteRecursively()
                    from.copyRecursively(dir, overwrite = true)
                }
            }
            staging.deleteRecursively()
        }
        restart(app)
    }

    private fun restart(context: Context) {
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        exitProcess(0)
    }
}
