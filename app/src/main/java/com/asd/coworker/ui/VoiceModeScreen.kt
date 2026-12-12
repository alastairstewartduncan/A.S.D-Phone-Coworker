package com.asd.coworker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.asd.coworker.ai.LiveSpeech
import com.asd.coworker.app
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private enum class Phase(val label: String) { STARTING("Getting ready…"), LISTENING("Listening…"), THINKING("Thinking…"), SPEAKING("Speaking… tap to interrupt"), PAUSED("Paused") }

/**
 * Hands-free voice mode: speak, it answers out loud, then listens again. Uses the full agent (tools, phone actions,
 * projects) and saves the conversation as a chat. Say "pause", "stop" or "goodbye" at any time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceModeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val view = LocalView.current
    var phase by remember { mutableStateOf(Phase.STARTING) }
    var partial by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var chatId by remember { mutableLongStateOf(0L) }
    var paused by remember { mutableStateOf(false) }
    var interrupt by remember { mutableStateOf(0) }
    val turns = remember { mutableStateListOf<Pair<Boolean, String>>() }
    val approvals = remember { Approvals() }
    val pending by approvals.pending.collectAsState()
    var hasMic by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasMic = it }
    val tts = remember { mutableStateOf<TextToSpeech?>(null) }
    val ttsReady = remember { CompletableDeferred<Boolean>() }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        val engine = TextToSpeech(context) { ok -> ttsReady.complete(ok == TextToSpeech.SUCCESS) }
        tts.value = engine
        onDispose { view.keepScreenOn = false; engine.stop(); engine.shutdown() }
    }
    LaunchedEffect(Unit) { if (!hasMic) askMic.launch(Manifest.permission.RECORD_AUDIO) }

    suspend fun say(text: String) {
        val engine = tts.value ?: return
        if (!ttsReady.await()) return
        engine.language = Locale.UK
        val clean = text.replace(Regex("[*#`_>|]"), " ").replace(Regex("\\[(.+?)]\\(.+?\\)"), "$1").replace(Regex("\\s+"), " ").trim().take(3_500)
        val done = CompletableDeferred<Unit>()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { done.complete(Unit) }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { done.complete(Unit) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { done.complete(Unit) }
        })
        engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "voice")
        val startInterrupt = interrupt
        while (!done.isCompleted) {
            if (interrupt != startInterrupt || paused) { engine.stop(); break }
            delay(100)
        }
    }

    LaunchedEffect(hasMic) {
        if (!hasMic) return@LaunchedEffect
        if (chatId == 0L) chatId = app.newChat()
        say("Hi, I'm listening.")
        while (isActive) {
            if (paused || pending != null) { phase = if (paused) Phase.PAUSED else Phase.THINKING; delay(250); continue }
            phase = Phase.LISTENING
            var heard: String? = null
            val speech = LiveSpeech(context, Locale.UK,
                onPartial = { partial = it },
                onFinal = { heard = it },
                onStatus = { status = it })
            val ok = speech.run(keepGoing = { heard == null && !paused && isActive }, paused = { false })
            if (!ok) { status = "Speech recognition isn't available on this phone."; paused = true; continue }
            partial = ""
            val text = heard?.trim().orEmpty()
            if (text.isEmpty()) continue
            val lower = text.lowercase().trim('.', '!', '?', ' ')
            when (lower) {
                "stop", "goodbye", "bye", "end", "that's all", "thats all" -> { say("Bye for now."); onBack(); return@LaunchedEffect }
                "pause", "wait", "hold on" -> { paused = true; say("Paused. Tap resume when you're ready."); continue }
            }
            turns += true to text
            phase = Phase.THINKING
            val reply = runCatching {
                app.runner.chat(chatId, text + "\n\n(Voice mode: answer in 1–3 short spoken sentences, no lists, tables or markdown.)", approve = approvals::request)
                app.db.messages().list(chatId).lastOrNull { it.role == "ASSISTANT" && it.text.isNotBlank() }?.text
            }.getOrElse { "Sorry, that didn't work: ${it.message}" } ?: "Done."
            turns += false to reply
            phase = Phase.SPEAKING
            say(reply)
        }
    }

    val pulse by rememberInfiniteTransition(label = "orb").animateFloat(
        0.92f, 1.08f, infiniteRepeatable(tween(if (phase == Phase.SPEAKING) 450 else 1100), RepeatMode.Reverse), label = "s",
    )
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Hands-free") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (chatId > 0) TextButton(onClick = { app.navRequests.value = com.asd.coworker.NavRequest(chatId) }) { Text("Open chat") }
                })
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(24.dp))
            Box(
                Modifier.size(180.dp).scale(if (phase == Phase.LISTENING || phase == Phase.SPEAKING) pulse else 1f)
                    .clip(CircleShape).background(Brand.hero)
                    .let { m -> if (phase == Phase.SPEAKING) m.then(Modifier) else m },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.RecordVoiceOver, null, tint = Color.White, modifier = Modifier.size(64.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text(if (!hasMic) "Microphone permission needed" else phase.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
            if (partial.isNotBlank()) Text("“$partial”", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            Column(Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                turns.takeLast(6).forEach { (mine, t) ->
                    Text((if (mine) "You: " else "AI: ") + t, style = MaterialTheme.typography.bodyMedium,
                        color = if (mine) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary)
                }
                if (turns.isEmpty()) Text("Try: \"What's on my calendar today?\", \"Add a task to call Jetchem\", \"Summarise my last meeting\". " +
                    "Say \"pause\" or \"goodbye\" any time.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(onClick = { paused = !paused }, modifier = Modifier.size(64.dp)) {
                    Icon(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (paused) "Resume" else "Pause")
                }
                FilledIconButton(onClick = { interrupt++ }, enabled = phase == Phase.SPEAKING, modifier = Modifier.size(64.dp)) {
                    Text("✋")
                }
                FilledIconButton(onClick = onBack, modifier = Modifier.size(64.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Icon(Icons.Filled.CallEnd, "End")
                }
            }
        }
    }
    pending?.let { req -> ApprovalDialog(req) { approvals.answer(it) } }
}
