package com.asd.coworker.work

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.asd.coworker.ai.Http
import com.asd.coworker.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.io.File
import java.io.IOException

data class UpdateInfo(val build: Int, val notes: String, val assetUrl: String, val size: Long)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val build: Int) : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    data class Ready(val info: UpdateInfo, val file: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Updates the app from the GitHub releases that CI publishes (build-N). Every build is signed with the
 * same key, so a new APK installs over the old one and keeps all chats, projects and settings.
 */
object Updater {
    private const val REPO = "alastairstewartduncan/A.S.D-Phone-Coworker"
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    fun currentBuild(context: Context): Int {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return (if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()).toInt()
    }

    private suspend fun request(context: Context, url: String, accept: String): Request {
        val token = context.app.settings.updateToken()
        return Request.Builder().url(url)
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
            .build()
    }

    /** Looks for a newer build. Quiet = only when it's been a few hours (used at app start). */
    suspend fun check(context: Context, quiet: Boolean = false): UpdateState {
        val s = context.app.settings
        if (quiet && System.currentTimeMillis() - s.lastUpdateCheck() < 3 * 3_600_000L) return _state.value
        if (quiet && s.updateToken().isBlank()) return _state.value
        _state.value = UpdateState.Checking
        val result = try {
            val req = request(context, "https://api.github.com/repos/$REPO/releases?per_page=10", "application/vnd.github+json")
            val body = withContext(Dispatchers.IO) {
                Http.client.newCall(req).execute().use { r ->
                    when (r.code) {
                        200 -> r.body?.string().orEmpty()
                        401, 403 -> throw IOException("GitHub refused the token. Check it can read this repo's contents.")
                        404 -> throw IOException("The repo is private: add a GitHub token below so the app can see new builds.")
                        else -> throw IOException("GitHub answered ${r.code}")
                    }
                }
            }
            s.setLastUpdateCheck(System.currentTimeMillis())
            val current = currentBuild(context)
            val newest = Http.json.parseToJsonElement(body).jsonArray.mapNotNull { el ->
                val o = el.jsonObject
                val build = (o["tag_name"] as? JsonPrimitive)?.contentOrNull?.removePrefix("build-")?.toIntOrNull() ?: return@mapNotNull null
                val asset = (o["assets"] as? JsonArray)?.map { it.jsonObject }?.firstOrNull { a ->
                    val n = (a["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    n.startsWith("ASD-Coworker-") && n.endsWith(".apk") && !n.contains("Watch")
                } ?: return@mapNotNull null
                UpdateInfo(
                    build,
                    (o["body"] as? JsonPrimitive)?.contentOrNull.orEmpty().substringBefore("\n\nDebug build").removePrefix("What's new: ").trim(),
                    (asset["url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                    (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0,
                )
            }.maxByOrNull { it.build }
            if (newest != null && newest.build > current) UpdateState.Available(newest) else UpdateState.UpToDate(current)
        } catch (e: Exception) {
            UpdateState.Failed(e.message ?: "Couldn't check for updates")
        }
        _state.value = result
        return result
    }

    /** Downloads the APK into the app's cache, showing progress. */
    suspend fun download(context: Context, info: UpdateInfo) {
        _state.value = UpdateState.Downloading(info, 0f)
        try {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val file = File(dir, "update-${info.build}.apk")
            val req = request(context, info.assetUrl, "application/octet-stream")
            withContext(Dispatchers.IO) {
                // GitHub redirects to its file store; OkHttp drops the token on the cross-site redirect.
                Http.client.newBuilder().readTimeout(5, java.util.concurrent.TimeUnit.MINUTES).build()
                    .newCall(req).execute().use { r ->
                        if (!r.isSuccessful) throw IOException("Download failed (${r.code})")
                        val body = r.body ?: throw IOException("Empty download")
                        val total = body.contentLength().takeIf { it > 0 } ?: info.size
                        file.outputStream().use { out ->
                            body.byteStream().use { input ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                var lastShown = 0f
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    val p = if (total > 0) done.toFloat() / total else 0f
                                    if (p - lastShown >= 0.01f) { lastShown = p; _state.value = UpdateState.Downloading(info, p) }
                                }
                            }
                        }
                    }
            }
            dir.listFiles()?.filter { it.name.startsWith("update-") && it != file }?.forEach { it.delete() }
            _state.value = UpdateState.Ready(info, file)
        } catch (e: Exception) {
            _state.value = UpdateState.Failed(e.message ?: "Download failed")
        }
    }

    /** Opens Android's installer. The first time, Android asks to allow installs from this app. */
    fun install(context: Context, file: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
