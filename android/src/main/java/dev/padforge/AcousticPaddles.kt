package dev.padforge

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.util.concurrent.Executors
import kotlin.math.*

internal class AcousticPaddles(
    private val preferences: SharedPreferences,
    private val status: (String) -> Unit,
    private val tap: (Int) -> Unit,
    private val levels: (Int, Int) -> Unit,
    private val stage: (Int) -> Unit
) {
    private enum class Mode { SETUP, TEST, PLAY }
    private data class Sample(val level: Double, val balance: Double, val sharpness: Double)
    private data class Profile(val left: Double, val right: Double, val minimum: Double, val sharpness: Double)
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile private var muteUntil = 0L
    @Volatile private var command = ""

    fun mute(duration: Long) { muteUntil = SystemClock.elapsedRealtime() + duration }
    fun stop() {
        generation++
        command = ""
        levels(0, 0)
        stage(0)
    }
    fun close() { stop(); worker.shutdown() }
    fun listen() = start(Mode.PLAY)
    fun action(action: String) {
        when (action) {
            "meters" -> start(Mode.SETUP)
            "test" -> start(Mode.TEST)
            "first", "second", "grip" -> command = action
        }
    }

    private fun profile(): Profile? {
        val left = preferences.getFloat("tap-v2-left", Float.NaN).toDouble()
        val right = preferences.getFloat("tap-v2-right", Float.NaN).toDouble()
        val minimum = preferences.getFloat("tap-v2-min", Float.NaN).toDouble()
        val sharpness = preferences.getFloat("tap-v2-sharp", Float.NaN).toDouble()
        return if (listOf(left, right, minimum, sharpness).all { it.isFinite() }) {
            Profile(left, right, minimum, sharpness)
        } else null
    }

    private fun start(mode: Mode) {
        val current = ++generation
        command = ""
        worker.execute {
            if (current != generation) return@execute
            runCatching { capture(current, mode) }.onFailure {
                if (current == generation) {
                    status("Stereo recording unavailable. Use the on-screen paddles.")
                    levels(0, 0)
                    stage(0)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun capture(current: Int, mode: Mode) {
        var profile = profile()
        if (mode != Mode.SETUP && profile == null) {
            status("Run microphone verification and tap calibration first.")
            stage(0)
            return
        }
        val rate = 48000
        val stereo = AudioFormat.CHANNEL_IN_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(rate, stereo, encoding)
        require(minimum > 0)
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setChannelMask(stereo).setEncoding(encoding).build())
            .setBufferSizeInBytes(max(minimum, 4096)).build()
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED && recorder.channelCount == 2)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val samples = ShortArray(768)
            var floor = 30.0
            var previous = 30.0
            var priorA = 0.0
            var priorB = 0.0
            var lastTap = SystemClock.elapsedRealtime()
            var lastMeter = 0L
            var microphone = 0
            var micUntil = 0L
            val micSamples = mutableListOf<Sample>()
            var firstBalance: Double? = null
            var verified = false
            var gripUntil = 0L
            var gripPeak = 0.0
            var tapUntil = 0L
            val left = mutableListOf<Sample>()
            val right = mutableListOf<Sample>()
            if (mode == Mode.SETUP) {
                status("Watch the channel meters. Select First mic, then gently blow near one microphone.")
                stage(1)
            } else if (mode == Mode.TEST) {
                status("Test mode. Adjust your grip and tap each side. The PC receives no paddle input.")
                stage(0)
            }
            while (generation == current) {
                val count = recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
                check(count > 1)
                var a = 0.0
                var b = 0.0
                var edges = 0.0
                for (index in 0 until count - 1 step 2) {
                    val x = samples[index].toDouble()
                    val y = samples[index + 1].toDouble()
                    a += x * x
                    b += y * y
                    val edgeA = x - priorA
                    val edgeB = y - priorB
                    edges += edgeA * edgeA + edgeB * edgeB
                    priorA = x
                    priorB = y
                }
                val now = SystemClock.elapsedRealtime()
                val sample = Sample(sqrt((a + b) / count), ln((a + 1.0) / (b + 1.0)), sqrt(edges / max(1.0, a + b)))
                if (mode != Mode.PLAY && now - lastMeter >= 75) {
                    lastMeter = now
                    levels(meter(sqrt(2 * a / count)), meter(sqrt(2 * b / count)))
                }
                val before = previous
                previous = sample.level
                if (sample.level < floor * 3.0) floor = floor * .97 + sample.level * .03
                if (mode == Mode.SETUP) {
                    val requested = command
                    if (requested.isNotEmpty()) command = ""
                    if (requested == "first" || (requested == "second" && firstBalance != null)) {
                        if (requested == "first") { firstBalance = null; verified = false }
                        microphone = if (requested == "first") 1 else 2
                        micSamples.clear()
                        micUntil = now + 2300
                        gripUntil = 0
                        tapUntil = 0
                        stage(0)
                        status(if (microphone == 1) "Gently blow near the first microphone now." else "Gently blow near the other microphone now.")
                    }
                    if (requested == "grip" && verified && microphone == 0) {
                        gripPeak = 0.0
                        left.clear()
                        right.clear()
                        gripUntil = now + 3800
                        tapUntil = 0
                        stage(0)
                        status("Hold the phone as you play. Shift your grip normally for four seconds.")
                    }
                    if (microphone != 0) {
                        if (sample.level > max(95.0, floor * 2.8)) micSamples.add(sample)
                        if (now < micUntil) continue
                        val strengths = micSamples.sortedByDescending { it.level }.take(25)
                        val balance = strengths.map { it.balance }.sorted().let { it.getOrNull(it.size / 2) }
                        if (balance == null || strengths.size < 5 || abs(balance) < .32) {
                            status("Could not isolate this microphone. Move closer and try that microphone again.")
                            stage(microphone)
                        } else if (microphone == 1) {
                            firstBalance = balance
                            status("First microphone measured. Select Other mic and blow near the second microphone.")
                            stage(2)
                        } else if (firstBalance != null && balance * firstBalance < 0 && abs(balance - firstBalance) >= .90) {
                            verified = true
                            status("Both microphones respond independently. Start Grip and tap calibration.")
                            stage(3)
                        } else {
                            status("The microphones did not separate. Try the second mic again. Android may mix the channels.")
                            stage(2)
                        }
                        microphone = 0
                        continue
                    }
                    if (gripUntil != 0L) {
                        gripPeak = max(gripPeak, sample.level)
                        if (now < gripUntil) continue
                        gripUntil = 0
                        tapUntil = now + 30_000
                        lastTap = now
                        status("Tap the left side of the frame five times.")
                        continue
                    }
                    if (tapUntil != 0L && now >= tapUntil) {
                        tapUntil = 0
                        status("Tap calibration timed out. Repeat grip and tap calibration.")
                        stage(3)
                    }
                    if (tapUntil == 0L) continue
                    val minimumTap = max(max(130.0, floor * 4.5), gripPeak * 1.45)
                    if (now - lastTap < 380 || now < muteUntil || sample.level < minimumTap ||
                        sample.level < before * 1.8 || sample.sharpness < .14) continue
                    lastTap = now
                    if (left.size < 5) {
                        left.add(sample)
                        status(if (left.size == 5) "Now tap the right frame five times." else "Left frame · ${left.size} / 5")
                    } else {
                        right.add(sample)
                        status("Right frame · ${right.size} / 5")
                        if (right.size == 5) {
                            tapUntil = 0
                            profile = saveCalibration(left, right, gripPeak)
                            status(if (profile == null) "Tap signatures overlap. Try again or use touch paddles."
                                else "Calibration saved. Select Test taps and adjust your grip to check for false triggers.")
                            stage(3)
                        }
                    }
                    continue
                }
                val saved = profile ?: continue
                if (now - lastTap < 165 || now < muteUntil || sample.level < max(saved.minimum, floor * 4.5) ||
                    sample.level < before * 1.8 || sample.sharpness < saved.sharpness) continue
                val dl = abs(sample.balance - saved.left)
                val dr = abs(sample.balance - saved.right)
                val separation = abs(saved.left - saved.right)
                if (abs(dl - dr) < separation * .35 || min(dl, dr) > separation * .65) continue
                lastTap = now
                val side = if (dl < dr) 0 else 1
                if (generation != current) break
                if (mode == Mode.TEST) status(if (side == 0) "Left tap detected" else "Right tap detected") else tap(side)
            }
        } finally {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            recorder.release()
        }
    }

    private fun saveCalibration(left: List<Sample>, right: List<Sample>, gripPeak: Double): Profile? {
        val l = left.map { it.balance }.sorted()[2]
        val r = right.map { it.balance }.sorted()[2]
        val distance = abs(l - r)
        val spread = max(left.map { abs(it.balance - l) }.sorted()[3], right.map { abs(it.balance - r) }.sorted()[3])
        if (distance < .40 || spread > distance * .40) return null
        val taps = left + right
        val threshold = max(gripPeak * 1.45, taps.map { it.level }.sorted()[1] * .72)
        val sharpness = max(.14, taps.map { it.sharpness }.sorted()[1] * .75)
        preferences.edit().putFloat("tap-v2-left", l.toFloat()).putFloat("tap-v2-right", r.toFloat())
            .putFloat("tap-v2-min", threshold.toFloat()).putFloat("tap-v2-sharp", sharpness.toFloat()).apply()
        return Profile(l, r, threshold, sharpness)
    }

    private fun meter(rms: Double): Int =
        ((20 * log10(max(1.0, rms) / 32768.0) + 65) * (100.0 / 65)).roundToInt().coerceIn(0, 100)
}
