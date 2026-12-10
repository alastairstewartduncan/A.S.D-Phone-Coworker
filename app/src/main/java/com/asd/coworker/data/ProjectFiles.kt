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
        file.writeText(content)
    }

    fun append(projectId: Long, path: String, content: String) {
        val file = resolve(projectId, path)
        file.parentFile?.mkdirs()
        file.appendText(content)
    }

    fun writeBytes(projectId: Long, path: String, bytes: ByteArray) {
        val file = resolve(projectId, path)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    fun deleteProject(projectId: Long) {
        File(context.filesDir, "projects/$projectId").deleteRecursively()
    }
}
