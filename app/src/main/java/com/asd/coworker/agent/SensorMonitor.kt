package com.asd.coworker.agent

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** What the monitor can watch. */
enum class MonitorChannel(val label: String, val unit: String) {
    VIBRATION("Vibration", "m/s²"),
    SOUND("Sound", "dB"),
    LIGHT("Light", "lux"),
    MAGNETIC("Magnetic field", "µT"),
    PRESSURE("Air pressure", "hPa"),
}

/** One reading every ~100 ms; [freq] is the dominant frequency (Hz) for vibration and sound. */
data class Sample(val t: Long, val channel: MonitorChannel, val value: Float, val freq: Float? = null)

data class ChannelStats(
    val channel: MonitorChannel,
    val count: Int,
    val min: Float,
    val mean: Float,
    val max: Float,
    val p95: Float,
    val spikes: Int,
    val dominantHz: Float?,
) {
    fun describe() = buildString {
        append("${channel.label}: mean %.2f, min %.2f, max %.2f, 95th pct %.2f %s".format(mean, min, max, p95, channel.unit))
        append(", $spikes spikes")
        dominantHz?.let { append(", dominant frequency ≈%.0f Hz".format(it)) }
        append(" ($count readings)")
    }
}

/** Reads sensors and the microphone, summarises them, and keeps a CSV-able series. */
object SensorMonitor {
    /** Small radix-2 FFT magnitude peak; returns dominant frequency in Hz (ignores DC). */
    fun dominantFrequency(samples: FloatArray, sampleRate: Float): Float? {
        var n = 1
        while (n * 2 <= samples.size) n *= 2
        if (n < 32) return null
        val re = DoubleArray(n) { samples[it].toDouble() * (0.5 - 0.5 * cos(2 * PI * it / (n - 1))) }
        val im = DoubleArray(n)
        // bit reversal
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            for (i in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val wr = cos(ang * k); val wi = sin(ang * k)
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * wr - im[i + k + len / 2] * wi
                    val vi = re[i + k + len / 2] * wi + im[i + k + len / 2] * wr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                }
            }
            len = len shl 1
        }
        var best = 1; var bestMag = 0.0
        for (i in 1 until n / 2) {
            val m = re[i] * re[i] + im[i] * im[i]
            if (m > bestMag) { bestMag = m; best = i }
        }
        return if (bestMag <= 1e-9) null else (best * sampleRate / n)
    }

    fun stats(channel: MonitorChannel, samples: List<Sample>): ChannelStats? {
        val values = samples.filter { it.channel == channel }.map { it.value }
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mean = values.average().toFloat()
        val sd = sqrt(values.map { (it - mean) * (it - mean) }.average()).toFloat()
        val freqs = samples.filter { it.channel == channel }.mapNotNull { it.freq }
        val dominant = freqs.groupingBy { (it / 5).toInt() * 5f }.eachCount().maxByOrNull { it.value }?.key
        return ChannelStats(
            channel, values.size, sorted.first(), mean, sorted.last(),
            sorted[((sorted.size - 1) * 0.95).toInt()],
            values.count { it > mean + 3 * sd && sd > 0 },
            dominant,
        )
    }

    fun csv(samples: List<Sample>): String = buildString {
        appendLine("time_ms,channel,value,dominant_hz")
        val start = samples.firstOrNull()?.t ?: 0
        samples.forEach { appendLine("${it.t - start},${it.channel.name},${it.value},${it.freq ?: ""}") }
    }

    fun available(context: Context): Set<MonitorChannel> {
        val sm = context.getSystemService(SensorManager::class.java)
        return buildSet {
            if (sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null) add(MonitorChannel.VIBRATION)
            add(MonitorChannel.SOUND)
            if (sm.getDefaultSensor(Sensor.TYPE_LIGHT) != null) add(MonitorChannel.LIGHT)
            if (sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null) add(MonitorChannel.MAGNETIC)
            if (sm.getDefaultSensor(Sensor.TYPE_PRESSURE) != null) add(MonitorChannel.PRESSURE)
        }
    }

    /**
     * Records [channels] until the coroutine is cancelled or [seconds] pass (0 = until cancelled),
     * calling [onSample] for each ~100 ms reading.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(context: Context, channels: Set<MonitorChannel>, seconds: Int, onSample: (Sample) -> Unit) = coroutineScope {
        val sm = context.getSystemService(SensorManager::class.java)
        val listeners = mutableListOf<SensorEventListener>()
        val end = if (seconds > 0) System.currentTimeMillis() + seconds * 1000L else Long.MAX_VALUE

        // Vibration: linear acceleration (gravity removed), 100 ms RMS windows + FFT over the last ~1.3 s.
        if (MonitorChannel.VIBRATION in channels) {
            val sensor = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val linear = sensor?.type == Sensor.TYPE_LINEAR_ACCELERATION
            val buffer = ArrayDeque<Float>()
            var windowSum = 0.0; var windowN = 0; var windowStart = System.currentTimeMillis()
            var lastT = 0L; var rate = 200f
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
                    var mag = sqrt(x * x + y * y + z * z)
                    if (!linear) mag -= SensorManager.GRAVITY_EARTH
                    if (lastT > 0) rate = 0.9f * rate + 0.1f * (1e9f / (e.timestamp - lastT).coerceAtLeast(1))
                    lastT = e.timestamp
                    buffer.addLast(mag); if (buffer.size > 256) buffer.removeFirst()
                    windowSum += mag * mag; windowN++
                    val now = System.currentTimeMillis()
                    if (now - windowStart >= 100 && windowN > 0) {
                        val rms = sqrt(windowSum / windowN).toFloat()
                        onSample(Sample(now, MonitorChannel.VIBRATION, rms, if (buffer.size >= 64) dominantFrequency(buffer.toFloatArray(), rate) else null))
                        windowSum = 0.0; windowN = 0; windowStart = now
                    }
                }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            sensor?.let { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_FASTEST); listeners += l }
        }

        fun simple(type: Int, channel: MonitorChannel, pick: (FloatArray) -> Float) {
            val sensor = sm.getDefaultSensor(type) ?: return
            var last = 0L
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val now = System.currentTimeMillis()
                    if (now - last >= 100) { last = now; onSample(Sample(now, channel, pick(e.values))) }
                }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI)
            listeners += l
        }
        if (MonitorChannel.LIGHT in channels) simple(Sensor.TYPE_LIGHT, MonitorChannel.LIGHT) { it[0] }
        if (MonitorChannel.PRESSURE in channels) simple(Sensor.TYPE_PRESSURE, MonitorChannel.PRESSURE) { it[0] }
        if (MonitorChannel.MAGNETIC in channels) simple(Sensor.TYPE_MAGNETIC_FIELD, MonitorChannel.MAGNETIC) { sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]) }

        // Sound: 16 kHz mic, 100 ms windows: level in dB (relative to full scale + 90) and dominant pitch.
        val mic = if (MonitorChannel.SOUND in channels &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            launch(Dispatchers.IO) {
                val rate = 16_000
                val size = maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 3_200)
                val ar = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2)
                val buf = ShortArray(1_600)
                try {
                    ar.startRecording()
                    while (isActive && System.currentTimeMillis() < end) {
                        val n = ar.read(buf, 0, buf.size)
                        if (n <= 0) continue
                        var sum = 0.0
                        for (i in 0 until n) sum += buf[i] * buf[i].toDouble()
                        val rms = sqrt(sum / n)
                        val db = (20 * log10((rms / 32768.0).coerceAtLeast(1e-6)) + 90).toFloat().coerceAtLeast(0f)
                        val freq = dominantFrequency(FloatArray(minOf(n, 1024)) { buf[it] / 32768f }, rate.toFloat())
                        onSample(Sample(System.currentTimeMillis(), MonitorChannel.SOUND, db, freq))
                    }
                } finally {
                    runCatching { ar.stop() }
                    ar.release()
                }
            }
        } else null

        try {
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < end) delay(100)
        } finally {
            listeners.forEach { sm.unregisterListener(it) }
            mic?.cancel()
        }
    }

    /** Records for [seconds] and returns the samples (used by the agent's monitor_device tool). */
    suspend fun capture(context: Context, channels: Set<MonitorChannel>, seconds: Int): List<Sample> = withContext(Dispatchers.Default) {
        val out = java.util.Collections.synchronizedList(mutableListOf<Sample>())
        record(context, channels, seconds) { out += it }
        out.toList()
    }
}
