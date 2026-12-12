package com.asd.coworker.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.asd.coworker.MainActivity
import com.asd.coworker.R
import com.asd.coworker.agent.MeetingAdvisor
import com.asd.coworker.ai.Transcriber
import com.asd.coworker.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** One line of the live transcript, at this many milliseconds into the meeting. */
data class TLine(val atMs: Long, val text: String)

data class RecState(
    val recording: Boolean = false,
    val paused: Boolean = false,
    val projectId: Long = 0,
    /** Absolute folder for this meeting (parts, transcript, agenda, notes). */
    val folder: String? = null,
    /** Folder relative to the project, e.g. meetings/2026-12-10_1400 */
    val relFolder: String? = null,
    val agenda: String = "",
    val plannedMin: Int? = null,
    val liveAssist: Boolean = true,
    val accumulated: Long = 0,
    val since: Long = 0,
    /** Transcript text per one-minute part; null while still transcribing or if it failed. */
    val parts: List<String?> = emptyList(),
    val pending: Int = 0,
    val advice: String? = null,
    val adviceAt: Long = 0,
    val advising: Boolean = false,
    val error: String? = null,
    /** Live (on-device, as you speak) lines; empty when the slower part-by-part transcription is used. */
    val lines: List<TLine> = emptyList(),
    /** Words being heard right now, before the sentence is final. */
    val partial: String = "",
    val live: Boolean = false,
    /** When speech was last heard, for the "listening" pulse. */
    val heardAt: Long = 0,
    val status: String? = null,
    /** Your own notes, typed during the meeting (Granola style); the AI builds on them afterwards. */
    val myNotes: String = "",
) {
    fun elapsed(now: Long = System.currentTimeMillis()) = accumulated + if (recording && !paused) now - since else 0
    /** Built once per state, not on every read (the screen reads it often during a meeting). */
    val transcript: String by lazy { if (lines.isNotEmpty()) lines.joinToString("\n") { it.text } else parts.filterNotNull().joinToString(" ").trim() }
    val transcriptLength: Int get() = if (lines.isNotEmpty()) lines.sumOf { it.text.length + 1 } else transcript.length
    val done: Boolean get() = !recording && pending == 0 && (lines.isNotEmpty() || parts.isNotEmpty() || myNotes.isNotBlank())
}

/**
 * Records a meeting in one-minute parts so each can be transcribed while the meeting goes on,
 * and (with live assist) asks the AI every couple of minutes how the meeting is going against the agenda.
 * Runs in the foreground so it keeps going with the screen off; advice also shows in the notification.
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recorder: MediaRecorder? = null
    private var currentPart: File? = null
    private var rotator: Job? = null
    private val queue = Channel<Int>(Channel.UNLIMITED)
    private var lastAdvisedChars = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            for (index in queue) transcribe(index)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> {
                recorder?.let { runCatching { it.pause() } }
                _state.update { s -> s.copy(paused = true, accumulated = s.elapsed(), since = 0, partial = "") }
                if (_state.value.live) liveJob?.cancel()
            }
            ACTION_RESUME -> {
                recorder?.let { runCatching { it.resume() } }
                _state.update { s -> s.copy(paused = false, since = System.currentTimeMillis()) }
                if (_state.value.live && liveJob?.isActive != true) liveJob = scope.launch { runLive() }
            }
            ACTION_STOP -> stopRecording()
            ACTION_ADVISE -> scope.launch { advise(force = true) }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String) = NotificationCompat.Builder(this, "recording")
        .setSmallIcon(R.drawable.ic_stat_agent)
        .setContentTitle(if (_state.value.recording) "Meeting in progress" else "Finishing meeting transcript")
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 7, Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_MEETING, _state.value.projectId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        )
        .build()

    private fun updateNotification(text: String) {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text)) }
    }

    private fun start(intent: Intent) {
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("recording", "Meeting recording", NotificationManager.IMPORTANCE_LOW))
        _state.value = RecState(
            recording = true,
            projectId = intent.getLongExtra(EXTRA_PROJECT, 0),
            folder = folder,
            relFolder = intent.getStringExtra(EXTRA_REL_FOLDER),
            agenda = intent.getStringExtra(EXTRA_AGENDA).orEmpty(),
            plannedMin = intent.getIntExtra(EXTRA_PLANNED, 0).takeIf { it > 0 },
            liveAssist = intent.getBooleanExtra(EXTRA_LIVE, true),
            since = System.currentTimeMillis(),
        )
        lastAdvisedChars = 0
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification("Recording… tap to open"),
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        )
        File(folder).mkdirs()
        liveJob = scope.launch {
            if (!runLive()) startParts()
        }
    }

    /** The fallback: record short parts and transcribe each with the provider chosen in Settings. */
    private fun startParts() {
        if (!_state.value.recording) return
        _state.update { it.copy(live = false, status = "Transcribing every 20 seconds with your Settings provider") }
        if (!startPart()) return
        rotator = scope.launch {
            while (true) {
                delay(PART_MS)
                if (_state.value.recording && !_state.value.paused) rotate()
            }
        }
    }

    private var liveJob: Job? = null
    private var lastAdviceAt = 0L

    /**
     * Live transcription on the phone as people speak (no audio is kept, like Granola).
     * Returns false if this phone can't do it, so the part-by-part fallback takes over.
     */
    private suspend fun runLive(): Boolean {
        val speech = com.asd.coworker.ai.LiveSpeech(
            this, java.util.Locale.UK,
            onPartial = { p -> _state.update { it.copy(partial = p, heardAt = if (p.isNotBlank()) System.currentTimeMillis() else it.heardAt) } },
            onFinal = { line -> onLine(line) },
            onStatus = { st -> _state.update { it.copy(status = st) } },
        )
        _state.update { it.copy(live = true, status = null) }
        updateNotification("Listening… tap to see the live transcript")
        val ok = speech.run(keepGoing = { _state.value.recording }, paused = { _state.value.paused })
        if (!ok) _state.update { it.copy(live = false, status = "Live speech isn't available on this phone") }
        return ok || !_state.value.recording
    }

    private var lastWriteAt = 0L
    private val advisingNow = java.util.concurrent.atomic.AtomicBoolean(false)

    private suspend fun onLine(text: String) {
        val s = _state.value
        _state.update { it.copy(lines = it.lines + TLine(s.elapsed(), text), partial = "", heardAt = System.currentTimeMillis(), status = null) }
        val now = System.currentTimeMillis()
        // Save at most every 5 seconds (the file is rewritten whole), and always at the end.
        if (now - lastWriteAt > 5_000) { lastWriteAt = now; writeTranscript() }
        val st = _state.value
        if (st.liveAssist && st.transcriptLength - lastAdvisedChars >= 600 && now - lastAdviceAt > 90_000) {
            lastAdviceAt = now
            // Never make the microphone wait for the AI: advice runs alongside.
            scope.launch { advise(force = false) }
        } else updateNotification(text.takeLast(160))
    }

    private fun startPart(): Boolean {
        val s = _state.value
        val file = File(s.folder, "part_%02d.m4a".format(s.parts.size + 1))
        return try {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setOutputFile(file.path)
            r.prepare()
            r.start()
            recorder = r
            currentPart = file
            true
        } catch (e: Exception) {
            _state.update { it.copy(recording = false, error = "Couldn't start recording: ${e.message}") }
            stopSelf()
            false
        }
    }

    /** Closes the current part, queues it for transcription and starts the next. */
    @Synchronized
    private fun finishPart() {
        val r = recorder ?: return
        runCatching { r.stop() }
        runCatching { r.release() }
        recorder = null
        val file = currentPart ?: return
        currentPart = null
        val index = _state.value.parts.size
        _state.update { it.copy(parts = it.parts + listOf(null), pending = it.pending + 1) }
        queue.trySend(index)
        if (file.length() == 0L) file.delete()
    }

    private fun rotate() {
        finishPart()
        if (_state.value.recording) startPart()
    }

    private fun stopRecording() {
        rotator?.cancel()
        liveJob?.cancel()
        val s = _state.value
        if (recorder != null) finishPart()
        s.folder?.let { f -> if (s.myNotes.isNotBlank()) runCatching { File(f, "my-notes.md").writeText(s.myNotes) } }
        writeTranscript()
        _state.update { it.copy(recording = false, paused = false, accumulated = s.elapsed(), since = 0, partial = "") }
        updateNotification("Finishing the transcript…")
        scope.launch {
            while (_state.value.pending > 0) delay(500)
            if (_state.value.liveAssist) advise(force = true)
            ServiceCompat.stopForeground(this@RecordingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun transcribe(index: Int) {
        val s = _state.value
        val file = File(s.folder, "part_%02d.m4a".format(index + 1))
        val text = if (!file.exists() || file.length() == 0L) "" else runCatching { Transcriber.transcribe(app, file) }
            .getOrElse { e ->
                _state.update { it.copy(error = "Part ${index + 1}: ${e.message}") }
                null
            }
        _state.update { st ->
            val parts = st.parts.toMutableList()
            if (index < parts.size) parts[index] = text
            st.copy(parts = parts, pending = (st.pending - 1).coerceAtLeast(0))
        }
        writeTranscript()
        if (_state.value.liveAssist && _state.value.recording && (index + 1) % 6 == 0) scope.launch { advise(force = false) }
        else if (_state.value.recording) updateNotification(_state.value.transcript.takeLast(160).ifBlank { "Recording…" })
    }

    @Synchronized
    private fun writeTranscript() {
        val s = _state.value
        val folder = s.folder ?: return
        fun stamp(ms: Long) = "%02d:%02d".format(ms / 60_000, ms / 1000 % 60)
        val text = if (s.lines.isNotEmpty()) s.lines.joinToString("\n") { "[${stamp(it.atMs)}] ${it.text}" }
            else s.parts.mapIndexed { i, t -> "[${stamp(i * PART_MS)}] ${t ?: "(not transcribed yet)"}" }.joinToString("\n\n")
        runCatching { File(folder, "transcript.md").writeText("# Transcript\n\n$text\n") }
    }

    private suspend fun advise(force: Boolean) {
        val s = _state.value
        val transcript = s.transcript
        if (transcript.isBlank()) return
        if (!force && transcript.length - lastAdvisedChars < 300) return
        if (!advisingNow.compareAndSet(false, true)) return // one piece of advice at a time
        lastAdvisedChars = transcript.length
        _state.update { it.copy(advising = true) }
        val advice = try {
            runCatching {
                MeetingAdvisor.advise(app, s.projectId, s.agenda, transcript, s.elapsed() / 60_000, s.plannedMin)
            }.getOrElse { "Couldn't get advice: ${it.message}" }
        } finally {
            advisingNow.set(false)
        }
        _state.update { it.copy(advice = advice, adviceAt = System.currentTimeMillis(), advising = false) }
        val ask = advice.substringAfter("Ask next", "").lineSequence().drop(1).firstOrNull { it.isNotBlank() }?.trim()
        updateNotification(ask?.let { "Ask: ${it.trimStart('-', '*', ' ', '1', '.', ')')}" } ?: advice.take(160))
    }

    override fun onDestroy() {
        if (recorder != null) finishPart()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "start"
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
        const val ACTION_STOP = "stop"
        const val ACTION_ADVISE = "advise"
        const val EXTRA_FOLDER = "folder"
        const val EXTRA_REL_FOLDER = "rel"
        const val EXTRA_PROJECT = "project"
        const val EXTRA_AGENDA = "agenda"
        const val EXTRA_PLANNED = "planned"
        const val EXTRA_LIVE = "live"
        private const val NOTIFICATION_ID = 4242
        private const val PART_MS = 20_000L

        private val _state = MutableStateFlow(RecState())
        val state: StateFlow<RecState> = _state.asStateFlow()

        /** Saves what you type in the notes pad during the meeting. */
        fun setNotes(text: String) = _state.update { it.copy(myNotes = text) }

        fun reset() {
            if (!_state.value.recording && _state.value.pending == 0) _state.value = RecState()
        }

        fun start(
            context: Context,
            projectId: Long,
            folder: File,
            relFolder: String,
            agenda: String,
            plannedMin: Int?,
            live: Boolean,
        ) {
            context.startForegroundService(
                Intent(context, RecordingService::class.java).setAction(ACTION_START)
                    .putExtra(EXTRA_PROJECT, projectId)
                    .putExtra(EXTRA_FOLDER, folder.path)
                    .putExtra(EXTRA_REL_FOLDER, relFolder)
                    .putExtra(EXTRA_AGENDA, agenda)
                    .putExtra(EXTRA_PLANNED, plannedMin ?: 0)
                    .putExtra(EXTRA_LIVE, live)
            )
        }

        fun send(context: Context, action: String) {
            context.startService(Intent(context, RecordingService::class.java).setAction(action))
        }
    }
}
