package com.asd.coworker.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.asd.coworker.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RecState(
    val recording: Boolean = false,
    val paused: Boolean = false,
    val path: String? = null,
    /** Milliseconds recorded before the current stretch. */
    val accumulated: Long = 0,
    /** When the current (unpaused) stretch began. */
    val since: Long = 0,
    val error: String? = null,
) {
    fun elapsed(now: Long = System.currentTimeMillis()) = accumulated + if (recording && !paused) now - since else 0
}

/** Records meeting audio in the foreground so it keeps going with the screen off. */
class RecordingService : Service() {
    private var recorder: MediaRecorder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent.getStringExtra(EXTRA_FILE) ?: return START_NOT_STICKY)
            ACTION_PAUSE -> recorder?.let {
                it.pause()
                val s = _state.value
                _state.value = s.copy(paused = true, accumulated = s.elapsed(), since = 0)
            }
            ACTION_RESUME -> recorder?.let {
                it.resume()
                _state.value = _state.value.copy(paused = false, since = System.currentTimeMillis())
            }
            ACTION_STOP -> stopRecording()
        }
        return START_NOT_STICKY
    }

    private fun start(file: String) {
        val channel = NotificationChannel("recording", "Meeting recording", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(this, "recording")
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle("Recording meeting")
            .setContentText("Open A.S.D Coworker to stop")
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(
            this, 4242, notification,
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        )
        try {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setOutputFile(file)
            r.prepare()
            r.start()
            recorder = r
            _state.value = RecState(recording = true, path = file, since = System.currentTimeMillis())
        } catch (e: Exception) {
            _state.value = RecState(error = "Couldn't start recording: ${e.message}")
            stopSelf()
        }
    }

    private fun stopRecording() {
        val s = _state.value
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        _state.value = s.copy(recording = false, paused = false, accumulated = s.elapsed(), since = 0)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recorder != null) stopRecording()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "start"
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
        const val ACTION_STOP = "stop"
        const val EXTRA_FILE = "file"

        private val _state = MutableStateFlow(RecState())
        val state: StateFlow<RecState> = _state.asStateFlow()

        fun reset() {
            if (!_state.value.recording) _state.value = RecState()
        }

        fun send(context: Context, action: String, file: String? = null) {
            val intent = Intent(context, RecordingService::class.java).setAction(action)
            file?.let { intent.putExtra(EXTRA_FILE, it) }
            if (action == ACTION_START) context.startForegroundService(intent) else context.startService(intent)
        }
    }
}
