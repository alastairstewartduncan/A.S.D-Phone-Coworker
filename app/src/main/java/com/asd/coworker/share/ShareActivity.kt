@file:OptIn(ExperimentalMaterial3Api::class)

package com.asd.coworker.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.service.quicksettings.TileService
import android.app.PendingIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.asd.coworker.CoworkerTheme
import com.asd.coworker.Draft
import com.asd.coworker.MainActivity
import com.asd.coworker.app
import com.asd.coworker.data.Media
import com.asd.coworker.data.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Share to A.S.D Coworker" from any app: pick a new chat or a project, then the chat opens with it attached. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = listOfNotNull(
            intent.getStringExtra(Intent.EXTRA_SUBJECT),
            intent.getStringExtra(Intent.EXTRA_TEXT),
        ).joinToString("\n").trim()
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        setContent {
            CoworkerTheme {
                val projects by app.db.projects().observeAll().collectAsState(initial = emptyList())
                Scaffold(topBar = { TopAppBar(title = { Text("Send to A.S.D Coworker") }) }) { padding ->
                    LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                        item {
                            ListItem(
                                headlineContent = { Text("New chat") },
                                leadingContent = { Icon(Icons.Outlined.ChatBubbleOutline, null) },
                                modifier = Modifier.clickable { deliver(null, text, uris) },
                            )
                        }
                        item {
                            Text("Projects", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp))
                        }
                        items(projects.filter { it.kind == Project.KIND_PROJECT }, key = { it.id }) { p ->
                            ListItem(
                                headlineContent = { Text(p.name) },
                                leadingContent = { Icon(Icons.Outlined.Folder, null) },
                                modifier = Modifier.clickable { deliver(p.id, text, uris) },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun deliver(projectId: Long?, text: String, uris: List<Uri>) {
        lifecycleScope.launch {
            // Shared project or template files are imported rather than attached.
            val bundle = uris.firstOrNull { u ->
                val n = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }.orEmpty()
                n.endsWith(".asdproject") || n.endsWith(".asdtemplate.json")
            }
            if (bundle != null) {
                val (msg, newId) = runCatching { com.asd.coworker.data.Bundles.import(app, bundle) }.getOrElse { ("Import failed: ${it.message}") to null }
                android.widget.Toast.makeText(this@ShareActivity, msg, android.widget.Toast.LENGTH_LONG).show()
                newId?.let {
                    startActivity(Intent(this@ShareActivity, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PROJECT, it)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                }
                finish()
                return@launch
            }
            val id = projectId ?: app.newChat()
            val saved = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { i, uri ->
                    runCatching {
                        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }?.replace('/', '_') ?: "shared_${System.currentTimeMillis()}_$i"
                        val visual = Media.isImage(name) || Media.isVideo(name) || Media.isPdf(name)
                        val path = (if (visual) "media/" else "imports/") + name
                        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                        app.files.writeBytes(id, path, bytes)
                        path
                    }.getOrNull()
                }
            }
            // A shared recording (e.g. from the phone's recorder app) goes to the meeting screen to be transcribed.
            saved.firstOrNull { it.substringAfterLast('.').lowercase() in setOf("m4a", "mp3", "wav", "ogg", "aac", "flac", "amr", "3gp") }?.let { audio ->
                app.pendingMeetingFiles[id] = app.files.resolve(id, audio).path
                startActivity(
                    Intent(this@ShareActivity, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_OPEN_MEETING, id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                finish()
                return@launch
            }
            val visual = saved.filter { it.startsWith("media/") }
            val others = saved - visual.toSet()
            val draft = buildString {
                append(text)
                if (others.isNotEmpty()) append("\n\nShared file(s) saved to: ${others.joinToString()}.")
            }.trim()
            app.pendingDrafts[id] = Draft(draft, visual)
            startActivity(
                Intent(this@ShareActivity, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_PROJECT, id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
            finish()
        }
    }
}

/** Quick Settings tile: opens a new chat and starts listening. */
class AskTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_VOICE_CHAT, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
