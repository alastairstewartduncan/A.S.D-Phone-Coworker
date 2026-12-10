package com.asd.coworker.wear

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

private val Mint = Color(0xFF3DDC97)
private val Violet = Color(0xFF7C5CFF)

/** Watch companion: ask by voice, run workflows and see today's focus. Everything runs on the phone. */
class WatchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { WatchApp() } }
    }
}

private suspend fun sendToPhone(context: android.content.Context, path: String, text: String): Boolean {
    val nodes = Wearable.getNodeClient(context).connectedNodes.await()
    if (nodes.isEmpty()) return false
    nodes.forEach { Wearable.getMessageClient(context).sendMessage(it.id, path, text.toByteArray()).await() }
    return true
}

@Composable
private fun WatchApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var reply by remember { mutableStateOf<String?>(null) }
    var workflows by remember { mutableStateOf<List<String>>(emptyList()) }
    var waiting by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = MessageClient.OnMessageReceivedListener { e ->
            val text = String(e.data)
            when (e.path) {
                "/reply" -> { reply = text; waiting = false }
                "/workflows" -> { workflows = text.lines().filter { it.isNotBlank() }; waiting = false }
            }
        }
        Wearable.getMessageClient(context).addListener(listener)
        onDispose { Wearable.getMessageClient(context).removeListener(listener) }
    }

    fun send(path: String, text: String = "") {
        scope.launch {
            waiting = true
            if (!sendToPhone(context, path, text)) {
                reply = "Phone not connected. Open A.S.D Coworker on your phone."
                waiting = false
            }
        }
    }

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { q ->
            reply = "“$q”\n\nThinking…"
            send("/ask", q)
        }
    }

    val state = rememberScalingLazyListState()
    Scaffold(timeText = { TimeText() }) {
        ScalingLazyColumn(Modifier.fillMaxSize(), state = state) {
            item { ListHeader { Text("A.S.D Coworker", color = Mint) } }
            item {
                Chip(
                    onClick = { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)) },
                    label = { Text("Ask") },
                    secondaryLabel = { Text("Speak to your agent") },
                    icon = { Icon(Icons.Filled.Mic, null) },
                    colors = ChipDefaults.gradientBackgroundChipColors(startBackgroundColor = Violet, endBackgroundColor = Mint),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { reply = "Loading…"; send("/nudge") },
                    label = { Text("Today's focus") },
                    icon = { Icon(Icons.Filled.WbSunny, null) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { send("/workflows") },
                    label = { Text("Workflows") },
                    icon = { Icon(Icons.Filled.AccountTree, null) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            items(workflows) { name ->
                Chip(
                    onClick = { reply = "Running $name…"; send("/run", name) },
                    label = { Text(name) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            reply?.let { r ->
                item {
                    Text(
                        if (waiting && !r.endsWith("…")) "$r\n…" else r,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}
