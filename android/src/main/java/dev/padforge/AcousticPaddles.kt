package dev.padforge

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Learns the stereo balance of taps on each frame edge. Samples stay in memory. */
internal class AcousticPaddles(
    private val preferences: SharedPreferences,
    private val status: (String) -> Unit,
    private val tap: (Int) -> Unit
) {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile private var muteUntil = 0L

    fun mute(duration: Long) { muteUntil = SystemClock.elapsedRealtime() + duration }
    fun stop() { generation++ }
    fun close() { stop(); worker.shutdown() }
    fun listen() = start(calibrating = false)
    fun calibrate() = start(calibrating = true)

    private fun start(calibrating: Boolean) {
        val current = ++generation
        worker.execute {
            if (current != generation) return@execute
            runCatching { capture(current, calibrating) }.onFailure {
                if (current == generation) status("Stereo recording unavailable. Use the on-screen paddles.")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun capture(current: Int, calibrating: Boolean) {
        val storedLeft = preferences.getFloat("leftTap", Float.NaN)
        val storedRight = preferences.getFloat("rightTap", Float.NaN)
        if (!calibrating && (!storedLeft.isFinite() || !storedRight.isFinite())) {
            status("Calibrate left and right taps before playing.")
            return
        }
        val rate = 48000
        val channelMask = AudioFormat.CHANNEL_IN_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(rate, channelMask, encoding)
        require(minimum > 0)
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setChannelMask(channelMask).setEncoding(encoding).build())
            .setBufferSizeInBytes(max(minimum, 4096))
            .build()
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED && recorder.channelCount == 2)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val start = SystemClock.elapsedRealtime()
            val samples = ShortArray(768)
            val left = mutableListOf<Double>()
            val right = mutableListOf<Double>()
            var floor = 30.0
            var lastTap = start
            if (calibrating) status("Hold the phone as you play. Tap the left frame five times.")
            else status("Listening for frame taps.")
            while (generation == current) {
                val count = recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
                check(count > 1)
                var a = 0.0
                var b = 0.0
                for (index in 0 until count - 1 step 2) {
                    val x = samples[index].toDouble()
                    val y = samples[index + 1].toDouble()
                    a += x * x
                    b += y * y
                }
                val level = sqrt((a + b) / count)
                val now = SystemClock.elapsedRealtime()
                if (calibrating && now - start > 30_000) {
                    status("Calibration timed out. Try again in a quiet room.")
                    return
                }
                val impact = now - start > 420 && level > max(100.0, floor * 4.0)
                if (!impact) floor = .97 * floor + .03 * level
                val cooldown = if (calibrating) 380 else 145
                if (!impact || now < muteUntil || now - lastTap < cooldown) continue
                lastTap = now
                val balance = ln((a + 1.0) / (b + 1.0))
                if (calibrating) {
                    if (left.size < 5) {
                        left.add(balance)
                        status(if (left.size == 5) "Now tap the right frame five times."
                            else "Left frame · ${left.size} / 5")
                        continue
                    }
                    right.add(balance)
                    status("Right frame · ${right.size} / 5")
                    if (right.size != 5) continue
                    val l = left.sorted()[2]
                    val r = right.sorted()[2]
                    val distance = abs(l - r)
                    val spread = max(left.map { abs(it - l) }.sorted()[3], right.map { abs(it - r) }.sorted()[3])
                    if (distance < .40 || spread > distance * .42) {
                        status("The two sides sound too similar on this phone. Use touch paddles or try another grip.")
                    } else {
                        preferences.edit().putFloat("leftTap", l.toFloat()).putFloat("rightTap", r.toFloat()).apply()
                        status("Calibration saved. Close settings to try the paddles.")
                    }
                    return
                }
                val dl = abs(balance - storedLeft)
                val dr = abs(balance - storedRight)
                val separation = abs(storedLeft - storedRight)
                if (abs(dl - dr) >= separation * .30 && minOf(dl, dr) < separation * .82 && current == generation) {
                    tap(if (dl < dr) 0 else 1)
                }
            }
        } finally {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            recorder.release()
        }
    }
}
