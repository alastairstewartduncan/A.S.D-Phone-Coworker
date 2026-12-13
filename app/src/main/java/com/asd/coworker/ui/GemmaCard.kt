package com.asd.coworker.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.asd.coworker.ai.ChatMsg
import com.asd.coworker.ai.GemmaEngine
import com.asd.coworker.ai.GemmaModel
import com.asd.coworker.ai.GemmaModels
import com.asd.coworker.ai.GemmaProvider
import com.asd.coworker.ai.LlmRequest
import com.asd.coworker.ai.Role
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Settings → On-device (Gemma 4): download, pick, test and remove Gemma 4 models. */
@Composable
fun GemmaCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var mobileData by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var importFor by remember { mutableStateOf<GemmaModel?>(null) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    val active = remember(tick) { GemmaModels.activeDownloads(context) }
    val have = remember(tick) { GemmaModels.downloaded(context).map { it.id }.toSet() }
    val preferred = remember(tick) { GemmaModels.preferred(context)?.id }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val m = importFor ?: return@rememberLauncherForActivityResult
        if (uri != null) scope.launch {
            Toast.makeText(context, "Importing ${m.name}…", Toast.LENGTH_SHORT).show()
            runCatching { GemmaModels.import(context, uri, m) }
                .onSuccess { Toast.makeText(context, "${m.name} imported", Toast.LENGTH_SHORT).show(); tick++ }
                .onFailure { Toast.makeText(context, "Import failed: ${it.message}", Toast.LENGTH_LONG).show() }
        }
        importFor = null
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("On-device (Gemma 4)", style = MaterialTheme.typography.titleSmall)
            Text("Google's open Gemma 4 running on the phone: works with no signal, nothing leaves the phone, sees photos, " +
                "and has a much bigger window than Gemini Nano, so it handles phone actions and longer chats. " +
                "Once downloaded, Auto uses it for free tasks and whenever you're offline.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Allow mobile data for downloads", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Switch(mobileData, { mobileData = it })
            }
            GemmaModels.all.forEach { m ->
                val progress = active[m.id]
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (m.id in have) RadioButton(preferred == m.id, { GemmaModels.setPreferred(context, m.id); GemmaEngine.release(); tick++ })
                        Column(Modifier.weight(1f)) {
                            Text("${m.name} · ${m.size}", fontWeight = FontWeight.SemiBold)
                            Text(m.note, style = MaterialTheme.typography.bodySmall)
                        }
                        when {
                            progress != null -> TextButton(onClick = { GemmaModels.cancel(context, m); tick++ }) { Text("Cancel") }
                            m.id in have -> TextButton(onClick = { GemmaModels.delete(context, m); tick++ }) {
                                Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                            else -> Button(onClick = {
                                GemmaModels.download(context, m, mobileData); tick++
                                Toast.makeText(context, if (mobileData) "Downloading ${m.name}" else "Downloading ${m.name} on Wi-Fi", Toast.LENGTH_SHORT).show()
                            }) { Text("Get") }
                        }
                    }
                    if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    if (m.id !in have && progress == null) TextButton(onClick = { importFor = m; pick.launch(arrayOf("*/*")) }) {
                        Text("Already have ${m.file}? Import it", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (have.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        testing = true; test = null
                        scope.launch {
                            val started = System.currentTimeMillis()
                            test = runCatching {
                                val r = GemmaProvider().complete(LlmRequest(preferred ?: "gemma-4-e2b", "You are a helpful assistant. Reply in one sentence.",
                                    listOf(ChatMsg(Role.USER, "Say hello and tell me one fun fact about Lancashire.")), emptyList()))
                                "✅ ${r.text}\n(${(System.currentTimeMillis() - started) / 1000.0}s, ${GemmaEngine.status})"
                            }.getOrElse { "⚠️ ${it.message}" }
                            testing = false
                        }
                    }, enabled = !testing) { Text("Test") }
                    Spacer(Modifier.width(8.dp))
                    if (testing) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Loading the model (first time ~10 s)…", style = MaterialTheme.typography.bodySmall) }
                }
                test?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            Text("Gemma 4 is licensed under Apache 2.0. Models download from Google's LiteRT community on Hugging Face.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

/** Settings → Memory: what's using the phone's memory, with a button to free the on-device model. */
@Composable
fun MemoryCard() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var mem by remember { mutableStateOf(com.asd.coworker.ai.PhoneMemory.read(context)) }
    var appMb by remember { mutableIntStateOf(0) }
    var lightBg by remember { mutableStateOf(GemmaModels.lightInBackground(context)) }
    var cloudLow by remember { mutableStateOf(GemmaModels.cloudWhenLowMemory(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            mem = com.asd.coworker.ai.PhoneMemory.read(context)
            // The app's own total (Java, native and GPU), measured off the main thread.
            appMb = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val mi = android.os.Debug.MemoryInfo()
                android.os.Debug.getMemoryInfo(mi)
                mi.totalPss / 1024
            }
            tick++
            delay(5_000)
        }
    }
    val status = remember(tick) { GemmaEngine.status }
    val loaded = remember(tick) { GemmaEngine.loadedModel }
    val fallback = remember(tick) { GemmaEngine.lastFallback }
    val have = remember(tick) { GemmaModels.downloaded(context) }
    val preferred = remember(tick) { GemmaModels.preferred(context) }
    val needGb = preferred?.let { m -> GemmaModels.file(context, m.id)?.let { GemmaEngine.needed(it, false) / 1e9 } }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("🧠 Memory", style = MaterialTheme.typography.titleSmall)
            Text("Android closes apps that hold too much memory, even mid-meeting. The on-device model is the big one.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val used = (mem.total - mem.available).toFloat() / mem.total.coerceAtLeast(1)
            LinearProgressIndicator(progress = { used }, modifier = Modifier.fillMaxWidth(),
                color = if (mem.low || used > 0.85f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            Text("Phone: %.1f GB free of %.1f GB%s".format(mem.available / 1e9, mem.total / 1e9, if (mem.low) " · ⚠️ low" else ""),
                style = MaterialTheme.typography.bodySmall)
            Text("This app: ${if (appMb > 0) "%,d MB".format(appMb) else "measuring…"}", style = MaterialTheme.typography.bodySmall)
            Text("Gemma 4: ${loaded?.let { "$it · $status" } ?: status}", style = MaterialTheme.typography.bodySmall)
            if (needGb != null && loaded == null) {
                val fits = mem.available / 1e9 >= needGb && !mem.low
                Text(if (fits) "✅ Enough free memory to load ${preferred?.name} (needs at least %.1f GB free)".format(needGb)
                    else "⚠️ Not enough free memory to load ${preferred?.name} right now (needs at least %.1f GB free)".format(needGb),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (fits) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            fallback?.let { Text("Last low-memory switch to the cloud: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
            if (loaded != null) OutlinedButton(onClick = {
                GemmaEngine.release()
                Toast.makeText(context, "Freeing Gemma 4…", Toast.LENGTH_SHORT).show()
            }) { Text("Unload Gemma 4 now") }
            if (have.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Lighter model when off screen", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text(if (have.any { it.id == GemmaModels.LIGHT_ID }) "Scheduled tasks, workflows and meetings use Gemma 4 E2B (about half the memory)."
                            else "Download Gemma 4 E2B below to use this.", style = MaterialTheme.typography.labelSmall)
                    }
                    Switch(lightBg, { lightBg = it; GemmaModels.setLightInBackground(context, it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Use the cloud when memory is low", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("If Gemma 4 won't fit, the job's cloud model answers (needs its API key). Off keeps everything on the phone.",
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Switch(cloudLow, { cloudLow = it; GemmaModels.setCloudWhenLowMemory(context, it) })
                }
            }
        }
    }
}
