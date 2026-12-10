package com.asd.coworker.share

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.asd.coworker.CoworkerTheme
import com.asd.coworker.MainActivity
import com.asd.coworker.R
import com.asd.coworker.app
import com.asd.coworker.data.Project
import com.asd.coworker.ui.AgentAvatar
import com.asd.coworker.ui.MarkdownText
import com.asd.coworker.ui.TypingDots
import com.asd.coworker.work.ScreenAgentService
import kotlinx.coroutines.launch

/** A floating bubble over other apps; tap it to ask the agent, optionally about what's on screen. */
class BubbleService : Service() {
    private var view: ImageView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        val wm = getSystemService(WindowManager::class.java)
        val size = (56 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = (220 * resources.displayMetrics.density).toInt() }
        val bubble = ImageView(this).apply {
            setImageResource(R.drawable.ic_stat_agent)
            val pad = size / 4
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF3DDC97.toInt(), 0xFF7C5CFF.toInt())).apply { shape = GradientDrawable.OVAL }
            elevation = 12f
            contentDescription = "Ask A.S.D Coworker"
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (kotlin.math.abs(dx) > 12 || kotlin.math.abs(dy) > 12) moved = true
                    params.x = startX + dx.toInt(); params.y = startY + dy.toInt()
                    wm.updateViewLayout(bubble, params)
                }
                MotionEvent.ACTION_UP -> if (!moved) open()
            }
            true
        }
        wm.addView(bubble, params)
        view = bubble
        // Hide the bubble while the app itself is open, so it never covers the chat.
        val handler = android.os.Handler(mainLooper)
        val tick = object : Runnable {
            override fun run() {
                val v = view ?: return
                v.visibility = if (app.inForeground) android.view.View.GONE else android.view.View.VISIBLE
                handler.postDelayed(this, 600)
            }
        }
        handler.post(tick)
    }

    private fun open() {
        // Read the screen behind the bubble first, so the question can be about it.
        val screen = ScreenAgentService.instance?.readScreen()
        startActivity(
            Intent(this, QuickAskActivity::class.java)
                .putExtra(QuickAskActivity.EXTRA_SCREEN, screen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }

    override fun onDestroy() {
        view?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        view = null
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) { context.startService(Intent(context, BubbleService::class.java)) }
        fun stop(context: Context) { context.stopService(Intent(context, BubbleService::class.java)) }
    }
}

/** Small floating window over the current app for a quick question. Uses a standalone "Quick ask" chat. */
class QuickAskActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = intent.getStringExtra(EXTRA_SCREEN)
        setContent {
            CoworkerTheme {
                val scope = rememberCoroutineScope()
                var input by remember { mutableStateOf("") }
                var useScreen by remember { mutableStateOf(screen != null) }
                var busy by remember { mutableStateOf(false) }
                var reply by remember { mutableStateOf<String?>(null) }
                var chatId by remember { mutableStateOf<Long?>(null) }
                Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AgentAvatar(28.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Quick ask", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { finish() }) { Text("Close") }
                        }
                        if (screen != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = useScreen, onCheckedChange = { useScreen = it })
                                Text("Include what's on screen", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        reply?.let {
                            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) { MarkdownText(it) }
                        }
                        if (busy) TypingDots()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(input, { input = it }, placeholder = { Text("Ask anything…") }, modifier = Modifier.weight(1f), maxLines = 4)
                            IconButton(enabled = input.isNotBlank() && !busy, onClick = {
                                val q = input.trim(); input = ""
                                scope.launch {
                                    busy = true
                                    try {
                                        val id = chatId ?: quickChat().also { chatId = it }
                                        val text = if (useScreen && screen != null) "$q\n\n[What's on my screen right now]\n${screen.take(6000)}" else q
                                        app.runner.chat(id, text)
                                        reply = app.db.messages().list(id).lastOrNull { it.role == "ASSISTANT" && it.text.isNotBlank() }?.text
                                    } catch (e: Exception) {
                                        reply = "⚠️ ${e.message}"
                                    } finally {
                                        busy = false
                                    }
                                }
                            }) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
                        }
                        TextButton(onClick = {
                            val id = chatId
                            startActivity(Intent(this@QuickAskActivity, MainActivity::class.java)
                                .apply { if (id != null) putExtra(MainActivity.EXTRA_OPEN_PROJECT, id) }
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                            finish()
                        }) { Text("Open in the app") }
                    }
                }
            }
        }
    }

    private suspend fun quickChat(): Long {
        val existing = app.db.projects().all().firstOrNull { it.kind == Project.KIND_CHAT && it.name == "Quick ask" }
        return existing?.id ?: app.db.projects().insert(Project(name = "Quick ask", kind = Project.KIND_CHAT))
    }

    companion object {
        const val EXTRA_SCREEN = "screen"
    }
}

@Suppress("unused")
private val keepSizeImport = Modifier.size(1.dp)
