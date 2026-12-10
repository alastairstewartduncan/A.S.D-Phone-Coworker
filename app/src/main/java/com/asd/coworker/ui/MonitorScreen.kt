@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.asd.coworker.agent.MonitorChannel
import com.asd.coworker.agent.Sample
import com.asd.coworker.agent.SensorMonitor
import com.asd.coworker.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

private val channelColors = mapOf(
    MonitorChannel.VIBRATION to Brand.Coral,
    MonitorChannel.SOUND to Brand.Violet,
    MonitorChannel.LIGHT to Brand.Amber,
    MonitorChannel.MAGNETIC to Brand.Sky,
    MonitorChannel.PRESSURE to Brand.Mint,
)

/** Live sensor monitor with graphs; saves a session to the project and asks the AI to review it. */
@Composable
fun MonitorScreen(projectId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val available = remember { SensorMonitor.available(context) }
    var chosen by remember { mutableStateOf(setOf(MonitorChannel.VIBRATION, MonitorChannel.SOUND).intersect(available)) }
    var job by remember { mutableStateOf<Job?>(null) }
    val samples = remember { Collections.synchronizedList(mutableListOf<Sample>()) }
    val live = remember { mutableStateListOf<Sample>() }
    var tick by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf("") }
    var startedAt by remember { mutableStateOf(0L) }
    val running = job?.isActive == true

    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun start() {
        if (MonitorChannel.SOUND in chosen &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            mic.launch(Manifest.permission.RECORD_AUDIO); return
        }
        samples.clear(); live.clear()
        startedAt = System.currentTimeMillis()
        job = scope.launch {
            SensorMonitor.record(context, chosen, 0) { s ->
                samples += s
                scope.launch {
                    live += s
                    if (live.size > 1500) live.removeRange(0, 300)
                    tick++
                }
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
    }

    fun review() {
        stop()
        val snapshot = synchronized(samples) { samples.toList() }
        if (snapshot.isEmpty()) return
        scope.launch {
            val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.UK).format(Date(startedAt))
            val path = "monitors/monitor_$stamp.csv"
            val seconds = (snapshot.last().t - snapshot.first().t) / 1000
            val stats = chosen.mapNotNull { SensorMonitor.stats(it, snapshot) }
            withContext(Dispatchers.IO) { app.files.write(projectId, path, SensorMonitor.csv(snapshot)) }
            app.pendingPrompts[projectId] = buildString {
                append("I monitored the phone's sensors for $seconds seconds")
                if (note.isNotBlank()) append(" while: $note")
                append(". The data is saved at $path. Summary:\n")
                stats.forEach { append("- ${it.describe()}\n") }
                append("\nPlease review it: what does it suggest, is anything abnormal (spikes, unusual frequencies or levels), ")
                append("what might be causing it, and what should I check or do next? Save a short report next to the data.")
            }
            onBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Device monitor") },
                navigationIcon = { IconButton(onClick = { stop(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Watch vibration, sound, light, magnetic field or pressure live, then ask the AI what it means. " +
                    "e.g. put the phone on a washing machine, a car dashboard, or near a noisy boiler.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonitorChannel.entries.filter { it in available }.forEach { c ->
                    FilterChip(
                        selected = c in chosen,
                        enabled = !running,
                        onClick = { chosen = if (c in chosen) chosen - c else chosen + c },
                        label = { Text(c.label) },
                    )
                }
            }
            OutlinedTextField(
                note, { note = it },
                label = { Text("What are you monitoring? (helps the AI)") },
                placeholder = { Text("e.g. washing machine on spin cycle") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { if (running) stop() else start() }, enabled = chosen.isNotEmpty()) {
                    Icon(if (running) Icons.Filled.Stop else Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (running) "Stop" else "Start")
                }
                Button(onClick = { review() }, enabled = samples.isNotEmpty()) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Ask AI to review")
                }
            }
            if (running || live.isNotEmpty()) {
                val secs = ((live.lastOrNull()?.t ?: startedAt) - startedAt) / 1000
                Text("${if (running) "Recording" else "Stopped"} · ${secs}s · ${samples.size} readings", style = MaterialTheme.typography.labelMedium)
            }
            chosen.forEach { c ->
                val series = live.filter { it.channel == c }.takeLast(300)
                if (series.isNotEmpty()) ChannelCard(c, series)
            }
        }
    }
}

@Composable
private fun ChannelCard(c: MonitorChannel, series: List<Sample>) {
    val color = channelColors[c] ?: Brand.Mint
    val values = series.map { it.value }
    val latest = values.last()
    val freq = series.lastOrNull { it.freq != null }?.freq
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(c.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text("%.2f ${c.unit}".format(latest), fontWeight = FontWeight.Bold, color = color, style = MaterialTheme.typography.titleMedium)
            }
            Row {
                Text("min %.2f · avg %.2f · max %.2f".format(values.min(), values.average(), values.max()),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                freq?.let { Text("≈%.0f Hz".format(it), style = MaterialTheme.typography.labelSmall, color = color) }
            }
            LineChart(values, color, Modifier.fillMaxWidth().height(110.dp))
        }
    }
}

@Composable
private fun LineChart(values: List<Float>, color: Color, modifier: Modifier) {
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val min = values.min()
        val max = values.max().let { if (it - min < 1e-3f) min + 1f else it }
        for (i in 1..3) {
            val y = size.height * i / 4
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        val stepX = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = i * stepX
            val y = size.height - (v - min) / (max - min) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val fill = Path().apply {
            addPath(path)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
}
