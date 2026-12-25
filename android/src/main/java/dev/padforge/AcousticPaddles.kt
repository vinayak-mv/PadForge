package dev.padforge

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.util.concurrent.Executors
import kotlin.math.*

internal class AcousticPaddles(
    private val inputs: PaddleInputs,
    private val preferences: SharedPreferences,
    private val status: (String) -> Unit,
    private val tap: (Int) -> Unit,
    private val channels: (List<String>, String) -> Unit,
    private val levels: (IntArray) -> Unit,
    private val stage: (Int) -> Unit
) {
    private enum class Mode { SETUP, TEST, PLAY }
    private data class Mapping(val left: Int, val right: Int) {
        fun valid(count: Int) = left in 0 until count && right in 0 until count && left != right
    }
    private data class Sample(val level: Double, val balance: Double, val sharpness: Double)
    private data class Profile(
        val route: String, val format: PaddleInputs.Format, val mapping: Mapping,
        val left: Double, val right: Double, val minimum: Double, val sharpness: Double
    )
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile private var muteUntil = 0L
    @Volatile private var requestGrip = false
    @Volatile private var selectedMapping = Mapping(-1, -1)
    @Volatile private var selectedDeviceId = 0
    @Volatile private var rawInput = true

    fun mute(duration: Long) { muteUntil = SystemClock.elapsedRealtime() + duration }
    fun stop() {
        generation++
        requestGrip = false
        channels(emptyList(), "")
        stage(0)
    }
    fun close() { stop(); worker.shutdown() }
    fun listen() = start(Mode.PLAY)
    fun configureInput(id: Int, raw: Boolean) {
        stop()
        selectedDeviceId = id
        rawInput = raw
    }
    fun mapChannels(left: Int, right: Int) { selectedMapping = Mapping(left, right) }
    fun preferredDeviceId(): Int {
        val saved = profile() ?: return 0
        return inputs.devices().firstOrNull { inputs.identity(it) == saved.route }?.id ?: 0
    }
    fun prefersRawInput() = profile()?.format?.source != MediaRecorder.AudioSource.DEFAULT
    fun action(action: String) {
        when (action) {
            "meters" -> start(Mode.SETUP)
            "test" -> start(Mode.TEST)
            "grip" -> requestGrip = true
        }
    }

    private fun profile(): Profile? {
        val route = preferences.getString("tap-v3-route", null) ?: return null
        val format = PaddleInputs.Format(
            preferences.getInt("tap-v3-source", -1), preferences.getInt("tap-v3-count", 0),
            preferences.getInt("tap-v3-mask", 0)
        )
        val mapping = Mapping(preferences.getInt("tap-v3-channel-left", -1), preferences.getInt("tap-v3-channel-right", -1))
        val left = preferences.getFloat("tap-v3-left", Float.NaN).toDouble()
        val right = preferences.getFloat("tap-v3-right", Float.NaN).toDouble()
        val minimum = preferences.getFloat("tap-v3-min", Float.NaN).toDouble()
        val sharpness = preferences.getFloat("tap-v3-sharp", Float.NaN).toDouble()
        if (!mapping.valid(format.count) || format.count !in 2..8 ||
            listOf(left, right, minimum, sharpness).any { !it.isFinite() }) return null
        return Profile(route, format, mapping, left, right, minimum, sharpness)
    }

    private fun start(mode: Mode) {
        val current = ++generation
        val deviceId = selectedDeviceId
        val raw = rawInput
        requestGrip = false
        stage(0)
        worker.execute {
            if (current != generation) return@execute
            runCatching { capture(current, mode, deviceId, raw) }.onFailure {
                if (current == generation) {
                    channels(emptyList(), "")
                    stage(0)
                    status("Could not record from this input. Try another input or use the on-screen paddles.")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun capture(current: Int, mode: Mode, deviceId: Int, raw: Boolean) {
        val saved = if (mode == Mode.SETUP) null else profile()
        if (mode != Mode.SETUP && saved == null) {
            status("Map two microphone channels and calibrate the paddles first.")
            return
        }
        val devices = inputs.devices()
        val device = if (saved != null) devices.firstOrNull { inputs.identity(it) == saved.route }
            else devices.firstOrNull { it.id == deviceId }
        if (device == null && (saved != null || deviceId != 0)) {
            status("That microphone input is unavailable. Choose an available input in Settings.")
            return
        }
        val capture = inputs.open(device, saved?.format, raw)
        val recorder = capture.recorder
        val count = capture.format.count
        try {
            // A short read lets Android report the route it actually opened.
            val samples = ShortArray(384 * count)
            for (attempt in 0 until 20) {
                check(recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING) > 0)
                if (recorder.routedDevice != null || generation != current) break
            }
            if (current != generation) return
            val routed = recorder.routedDevice ?: error("No recording route")
            if (device != null && routed.id != device.id) {
                channels(emptyList(), "")
                status("Android opened ${inputs.label(routed)} instead. Choose that input or try another device.")
                return
            }
            val route = inputs.identity(routed)
            if (mode == Mode.SETUP) selectedMapping = Mapping(-1, -1)
            if (mode != Mode.PLAY) channels(inputs.channelLabels(recorder), inputs.label(routed))
            if (mode == Mode.SETUP) {
                stage(if (count >= 2) 1 else 0)
                status(if (count >= 2) "Gently blow near each mic and watch which meter responds. Assign a different channel to each side."
                    else "Android exposes one channel here. Try another input or recording mode, or use the on-screen paddles.")
            } else if (mode == Mode.TEST) {
                status("Test mode. Adjust your grip and tap each side. The PC receives no paddle input.")
            }

            val energy = DoubleArray(count)
            val edges = DoubleArray(count)
            val previousSamples = DoubleArray(count)
            val meterValues = IntArray(count)
            val left = mutableListOf<Sample>()
            val right = mutableListOf<Sample>()
            var calibration: Mapping? = null
            var floor = 30.0
            var previous = 30.0
            var lastTap = SystemClock.elapsedRealtime()
            var lastMeter = 0L
            var lastRouteCheck = lastTap
            var gripUntil = 0L
            var gripPeak = 0.0
            var tapUntil = 0L

            while (generation == current) {
                val read = recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
                check(read >= count && read % count == 0)
                if (generation != current) break
                val frames = read / count
                energy.fill(0.0)
                edges.fill(0.0)
                for (offset in 0 until read step count) {
                    for (channel in 0 until count) {
                        val value = samples[offset + channel].toDouble()
                        val edge = value - previousSamples[channel]
                        previousSamples[channel] = value
                        energy[channel] += value * value
                        edges[channel] += edge * edge
                    }
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastRouteCheck >= 300) {
                    lastRouteCheck = now
                    if (recorder.routedDevice?.id != routed.id) {
                        channels(emptyList(), "")
                        stage(0)
                        status("The microphone input changed. Restart the meters to select and verify the new input.")
                        return
                    }
                }
                if (mode != Mode.PLAY && now - lastMeter >= 75) {
                    lastMeter = now
                    for (channel in 0 until count) meterValues[channel] = meter(sqrt(energy[channel] / frames))
                    levels(meterValues)
                }

                if (mode == Mode.SETUP && requestGrip) {
                    requestGrip = false
                    val pair = selectedMapping
                    if (!pair.valid(count)) {
                        status("Assign two different active channels before calibrating.")
                        continue
                    }
                    calibration = pair
                    left.clear()
                    right.clear()
                    floor = 30.0
                    previous = 30.0
                    gripPeak = 0.0
                    gripUntil = now + 3800
                    tapUntil = 0
                    stage(2)
                    status("Hold the phone as you play. Shift your grip normally for four seconds.")
                }

                val mapping = saved?.mapping ?: calibration ?: continue
                val a = energy[mapping.left]
                val b = energy[mapping.right]
                val total = a + b
                val sample = Sample(
                    sqrt(total / (2 * frames)),
                    ln((a + 1) / (b + 1)),
                    sqrt((edges[mapping.left] + edges[mapping.right]) / max(1.0, total))
                )
                val before = previous
                previous = sample.level
                if (sample.level < floor * 3.0) floor = floor * .97 + sample.level * .03

                if (mode == Mode.SETUP) {
                    if (gripUntil != 0L) {
                        gripPeak = max(gripPeak, sample.level)
                        if (now < gripUntil) continue
                        gripUntil = 0
                        tapUntil = now + 30_000
                        lastTap = now
                        status("Tap the left side of the frame five times.")
                        continue
                    }
                    if (now >= tapUntil) {
                        calibration = null
                        stage(1)
                        status("Calibration timed out. Check the selected meters and try again.")
                        continue
                    }
                    val minimum = max(max(130.0, floor * 4.5), gripPeak * 1.45)
                    if (now - lastTap < 380 || now < muteUntil || sample.level < minimum ||
                        sample.level < before * 1.8 || sample.sharpness < .14) continue
                    lastTap = now
                    if (left.size < 5) {
                        left.add(sample)
                        status(if (left.size == 5) "Now tap the right frame five times." else "Left frame · ${left.size} / 5")
                    } else {
                        right.add(sample)
                        status("Right frame · ${right.size} / 5")
                        if (right.size == 5) {
                            calibration = null
                            val valid = saveCalibration(route, capture.format, mapping, left, right, gripPeak)
                            stage(1)
                            status(if (valid) "Calibration saved. Use Test taps to check both sides."
                                else "The selected channels did not separate in the expected order. Check the mapping or try another input.")
                        }
                    }
                    continue
                }

                val profile = saved ?: continue
                if (now - lastTap < 165 || now < muteUntil || sample.level < max(profile.minimum, floor * 4.5) ||
                    sample.level < before * 1.8 || sample.sharpness < profile.sharpness) continue
                val dl = abs(sample.balance - profile.left)
                val dr = abs(sample.balance - profile.right)
                val separation = abs(profile.left - profile.right)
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

    private fun saveCalibration(
        route: String, format: PaddleInputs.Format, mapping: Mapping,
        left: List<Sample>, right: List<Sample>, gripPeak: Double
    ): Boolean {
        val l = left.map { it.balance }.sorted()[2]
        val r = right.map { it.balance }.sorted()[2]
        val distance = l - r
        val spread = max(left.map { abs(it.balance - l) }.sorted()[3], right.map { abs(it.balance - r) }.sorted()[3])
        if (l < .20 || r > -.20 || distance < .55 || spread > distance * .40) return false
        val taps = left + right
        val threshold = max(gripPeak * 1.45, taps.map { it.level }.sorted()[1] * .72)
        val sharpness = max(.14, taps.map { it.sharpness }.sorted()[1] * .75)
        preferences.edit()
            .putString("tap-v3-route", route)
            .putInt("tap-v3-source", format.source).putInt("tap-v3-count", format.count).putInt("tap-v3-mask", format.indexMask)
            .putInt("tap-v3-channel-left", mapping.left).putInt("tap-v3-channel-right", mapping.right)
            .putFloat("tap-v3-left", l.toFloat()).putFloat("tap-v3-right", r.toFloat())
            .putFloat("tap-v3-min", threshold.toFloat()).putFloat("tap-v3-sharp", sharpness.toFloat()).apply()
        return true
    }

    private fun meter(rms: Double): Int =
        ((20 * log10(max(1.0, rms) / 32768.0) + 65) * (100.0 / 65)).roundToInt().coerceIn(0, 100)
}
