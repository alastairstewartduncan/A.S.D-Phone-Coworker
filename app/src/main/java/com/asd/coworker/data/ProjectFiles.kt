package com.asd.coworker.data

import android.content.Context
import java.io.File

/** Each project owns a private folder: filesDir/projects/<id>/. Every path is kept inside it. */
class ProjectFiles(private val context: Context) {

    fun root(projectId: Long): File =
        File(context.filesDir, "projects/$projectId").apply { mkdirs() }

    fun resolve(projectId: Long, path: String): File {
        val root = root(projectId).canonicalFile
        val file = File(root, path.trim().trimStart('/')).canonicalFile
        require(file.path == root.path || file.path.startsWith(root.path + File.separator)) {
            "Path is outside the project folder: $path"
        }
        return file
    }

    fun list(projectId: Long): List<String> {
        val root = root(projectId)
        return root.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(root).path }
            .filterNot { it.startsWith(".") }
            .sorted()
            .toList()
    }

    fun read(projectId: Long, path: String, maxChars: Int = 100_000): String {
        val file = resolve(projectId, path)
        require(file.isFile) { "No such file: $path" }
        val bytes = file.readBytes()
        if (bytes.take(4096).any { it == 0.toByte() }) return "(binary file, ${bytes.size} bytes)"
        val text = bytes.toString(Charsets.UTF_8)
        return if (text.length > maxChars) text.take(maxChars) + "\n…(truncated, ${text.length} chars total)" else text
    }

    fun write(projectId: Long, path: String, content: String) {
        val file = resolve(projectId, path)
        file.parentFile?.mkdirs()
        keepVersion(projectId, path, file)
        file.writeText(content)
    }

    fun append(projectId: Long, path: String, content: String) {
        val file = resolve(projectId, path)
        file.parentFile?.mkdirs()
        keepVersion(projectId, path, file)
        file.appendText(content)
    }

    fun writeBytes(projectId: Long, path: String, bytes: ByteArray) {
        val file = resolve(projectId, path)
        file.parentFile?.mkdirs()
        keepVersion(projectId, path, file)
        file.writeBytes(bytes)
    }

    // ---- Undo: earlier versions of text files are kept in .history/<path>/<time> (last 20) ----

    private fun historyDir(projectId: Long, path: String) = resolve(projectId, ".history/" + path.trim().trimStart('/'))

    private fun keepVersion(projectId: Long, path: String, file: File) {
        if (!file.isFile || file.length() == 0L || file.length() > 2_000_000) return
        if (path.startsWith(".") || Media.isImage(path) || Media.isVideo(path) || Media.isPdf(path) || path.endsWith(".m4a")) return
        runCatching {
            val dir = historyDir(projectId, path).apply { mkdirs() }
            file.copyTo(File(dir, System.currentTimeMillis().toString()), overwrite = true)
            dir.listFiles()?.sortedByDescending { it.name }?.drop(20)?.forEach { it.delete() }
        }
    }

    /** Earlier versions, newest first: (saved at millis, file). */
    fun versions(projectId: Long, path: String): List<Pair<Long, File>> =
        historyDir(projectId, path).listFiles()?.mapNotNull { f -> f.name.toLongOrNull()?.let { it to f } }
            ?.sortedByDescending { it.first }.orEmpty()

    /** Puts an earlier version back (the current one is kept as a version too, so this can be undone). */
    fun restore(projectId: Long, path: String, savedAt: Long) {
        val version = versions(projectId, path).firstOrNull { it.first == savedAt }?.second ?: error("Version not found")
        val file = resolve(projectId, path)
        keepVersion(projectId, path, file)
        version.copyTo(file, overwrite = true)
    }

    fun delete(projectId: Long, path: String) {
        val file = resolve(projectId, path)
        keepVersion(projectId, path, file)
        file.delete()
    }

    fun deleteProject(projectId: Long) {
        File(context.filesDir, "projects/$projectId").deleteRecursively()
    }
}
