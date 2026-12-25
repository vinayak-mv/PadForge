package dev.padforge

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import android.media.AudioRecord
import android.os.SystemClock
import java.util.concurrent.Executors
import kotlin.math.*

internal class AcousticPaddles(
    private val inputs: PaddleInputs,
    private val preferences: SharedPreferences,
    private val status: (String) -> Unit,
    private val tap: (Int) -> Unit,
    private val channels: (List<String>, String, List<Int>) -> Unit,
    private val levels: (IntArray) -> Unit,
    private val stage: (Int) -> Unit
) {
    private enum class Mode { SETUP, TEST, PLAY }
    private data class Mapping(val left: Int, val right: Int) {
        fun valid(count: Int) = left in 0 until count && right in 0 until count && left != right
    }
    private class ChannelGains(val decibels: List<Int>) {
        val power = DoubleArray(decibels.size) { 10.0.pow(decibels[it] / 10.0) }
    }

    private data class Profile(
        val routes: List<PaddleInputs.Route>, val mapping: Mapping, val gains: ChannelGains,
        val model: TapModel?, val legacy: LegacyDetector?
    )

    // Keep existing calibrations usable until the first successful training session.
    private class LegacyDetector(val left: Double, val right: Double, val minimum: Double, val sharpness: Double) {
        private var previous = 30.0
        private var floor = 30.0

        fun detect(a: Double, b: Double, edges: Double): Int? {
            val total = a + b
            val level = sqrt(total / 2)
            val before = previous
            previous = level
            if (level < floor * 3) floor = floor * .97 + level * .03
            if (level < max(minimum, floor * 4.5) || level < before * 1.8 ||
                sqrt(edges / max(1.0, total)) < sharpness) return null
            val balance = ln((a + 1) / (b + 1))
            val dl = abs(balance - left)
            val dr = abs(balance - right)
            val separation = abs(left - right)
            if (abs(dl - dr) < separation * .35 || min(dl, dr) > separation * .65) return null
            return if (dl < dr) 0 else 1
        }
    }
    private data class ActiveInput(val capture: PaddleInputs.Capture, val device: AudioDeviceInfo, val channelStart: Int) {
        val recorder = capture.recorder
        val samples = ShortArray(384 * capture.format.count)
    }

    private class InputUnavailable(message: String) : IllegalStateException(message)

    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile private var muteUntil = 0L
    @Volatile private var requestGrip = false
    @Volatile private var selectedMapping = Mapping(-1, -1)
    @Volatile private var setupGains = ChannelGains(emptyList())
    @Volatile private var selectedDeviceId = 0
    @Volatile private var secondDeviceId = 0
    @Volatile private var source = PaddleInputs.Source.RAW
    @Volatile private var channelFormat = PaddleInputs.Channels.AUTO

    fun mute(duration: Long) { muteUntil = SystemClock.elapsedRealtime() + duration }
    fun stop() {
        generation++
        requestGrip = false
        channels(emptyList(), "", emptyList())
        stage(0)
    }
    fun close() { stop(); worker.shutdown() }
    fun listen() = start(Mode.PLAY)
    fun configureInput(id: Int, secondId: Int, source: String, channelFormat: String) {
        stop()
        selectedDeviceId = id
        secondDeviceId = secondId
        this.source = PaddleInputs.Source.entries.firstOrNull { it.name == source } ?: PaddleInputs.Source.RAW
        this.channelFormat = PaddleInputs.Channels.entries.firstOrNull { it.name == channelFormat } ?: PaddleInputs.Channels.AUTO
    }
    fun mapChannels(left: Int, right: Int) { selectedMapping = Mapping(left, right) }

    fun setChannelGain(channel: Int, decibels: Int) {
        val previous = setupGains.decibels
        if (channel !in previous.indices || decibels !in -12..12 || previous[channel] == decibels) return
        setupGains = ChannelGains(previous.mapIndexed { index, gain -> if (index == channel) decibels else gain })
    }

    data class InputPreferences(
        val primary: Int, val secondary: Int, val source: PaddleInputs.Source, val channels: PaddleInputs.Channels
    )

    fun inputPreferences(): InputPreferences {
        val routes = profile()?.routes.orEmpty()
        fun deviceId(position: Int) =
            routes.getOrNull(position)?.takeUnless { it.systemDefault }?.let(inputs::resolve)?.id ?: 0
        val source = PaddleInputs.Source.fromAudioSource(routes.firstOrNull()?.format?.source)
        val channels = when (routes.singleOrNull()?.format?.indexMask) {
            0 -> PaddleInputs.Channels.STEREO
            0b11 -> PaddleInputs.Channels.INDEXED_2
            0b1111 -> PaddleInputs.Channels.INDEXED_4
            else -> PaddleInputs.Channels.AUTO
        }
        return InputPreferences(deviceId(0), deviceId(1), source, channels)
    }

    fun action(action: String) {
        when (action) {
            "meters" -> start(Mode.SETUP)
            "test" -> start(Mode.TEST)
            "grip" -> requestGrip = true
        }
    }

    private fun profile(): Profile? {
        val routes = mutableListOf<PaddleInputs.Route>()
        val primary = readRoute("tap-v3") ?: return null
        routes.add(primary)
        readRoute("tap-v3-second")?.let(routes::add)
        val mapping = Mapping(preferences.getInt("tap-v3-channel-left", -1), preferences.getInt("tap-v3-channel-right", -1))
        val count = routes.sumOf { it.format.count }
        if (!mapping.valid(count) || count !in 2..8) return null
        val encoded = preferences.getString("tap-model-v1", null)
        val model = encoded?.let { TapModel.decode(it) ?: return null }
        val legacy = if (model == null) {
            fun read(key: String) = preferences.getFloat("tap-v3-$key", Float.NaN).toDouble()
            val detector = LegacyDetector(read("left"), read("right"), read("min"), read("sharp"))
            if (!detector.left.isFinite() || !detector.right.isFinite() ||
                !detector.minimum.isFinite() || !detector.sharpness.isFinite()) return null
            detector
        } else null
        val gains = ChannelGains(List(count) { preferences.getInt("tap-v3-gain-$it", 0).coerceIn(-12, 12) })
        return Profile(routes, mapping, gains, model, legacy)
    }

    private fun readRoute(prefix: String): PaddleInputs.Route? {
        val identity = preferences.getString("$prefix-route", null) ?: return null
        val format = PaddleInputs.Format(
            preferences.getInt("$prefix-source", -1), preferences.getInt("$prefix-count", 0),
            preferences.getInt("$prefix-mask", 0)
        )
        if (format.count !in 1..8 || format.source < 0) return null
        return PaddleInputs.Route(identity, preferences.getInt("$prefix-route-id", 0), format,
            preferences.getBoolean("$prefix-system-default", false))
    }

    private fun start(mode: Mode) {
        val current = ++generation
        val deviceId = selectedDeviceId
        val secondId = secondDeviceId
        val source = source
        val channelFormat = channelFormat
        requestGrip = false
        stage(0)
        worker.execute {
            if (current != generation) return@execute
            runCatching { capture(current, mode, deviceId, secondId, source, channelFormat) }.onFailure { failure ->
                if (current == generation) {
                    channels(emptyList(), "", emptyList())
                    stage(if (mode == Mode.SETUP && secondId != 0) 4 else 0)
                    status((failure as? InputUnavailable)?.message ?: "Could not record from the selected input. Try another input or use the on-screen paddles.")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun capture(
        current: Int, mode: Mode, deviceId: Int, secondId: Int,
        source: PaddleInputs.Source, channelFormat: PaddleInputs.Channels
    ) {
        val previousProfile = profile()
        val saved = previousProfile.takeUnless { mode == Mode.SETUP }
        if (mode != Mode.SETUP && saved == null) {
            status("Map two microphone channels and calibrate the paddles first.")
            return
        }
        val devices = inputs.devices()
        fun byId(id: Int): AudioDeviceInfo? =
            if (id == 0) null else devices.firstOrNull { it.id == id }
                ?: throw InputUnavailable("A selected microphone input is no longer available.")

        val requested = if (saved != null) saved.routes.map {
            inputs.resolve(it) ?: throw InputUnavailable("A saved microphone input is unavailable or ambiguous. Map the inputs again.")
        } else if (secondId != 0) listOf(byId(deviceId), byId(secondId))
        else listOf(byId(deviceId))
        val dual = requested.size == 2
        if (dual && (requested[0] == null || requested[0]?.id == requested[1]?.id)) {
            throw InputUnavailable("Choose two different input devices for two-input recording.")
        }

        val captures = mutableListOf<PaddleInputs.Capture>()
        val systemDefault = saved?.routes?.first()?.systemDefault ?: (deviceId == 0)
        try {
            for ((position, device) in requested.withIndex()) {
                val format = saved?.routes?.get(position)?.format ?: inputs.format(source, channelFormat, dual)
                val preferred = if (systemDefault) null else device
                captures.add(runCatching { inputs.open(preferred, format, source) }.getOrElse {
                    if (dual) throw InputUnavailable("Android could not open both microphone inputs together.")
                    if (mode == Mode.SETUP && format != null) {
                        throw InputUnavailable("Android could not open this channel format. Try another format, input, or recording mode.")
                    }
                    throw it
                })
            }
            for (capture in captures) {
                val recorder = capture.recorder
                val samples = ShortArray(384 * capture.format.count)
                // Warm up the recorder so Android can report its actual route.
                for (attempt in 0 until 20) {
                    check(recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING) > 0)
                    if (recorder.routedDevice != null || generation != current) break
                }
                if (current != generation) return
            }
            val routedDevices = captures.map { it.recorder.routedDevice }
            if (dual && requested.indices.any { requested[it]?.id != routedDevices[it]?.id }) {
                val routes = requested.zip(routedDevices).joinToString("; ") { (expected, routed) ->
                    "${expected?.let(inputs::label)} → ${routed?.let(inputs::label) ?: "no route"}"
                }
                throw InputUnavailable("Android changed the input routes ($routes). Try one stream to check for separate channels.")
            }
            var channelStart = 0
            val active = captures.mapIndexed { position, capture ->
                val expected = requested[position]
                val routed = routedDevices[position] ?: throw InputUnavailable("Android did not report an active recording route.")
                if (expected != null && routed.id != expected.id) {
                    throw InputUnavailable("Android opened ${inputs.label(routed)} instead. Choose that input or try another device.")
                }
                ActiveInput(capture, routed, channelStart).also { channelStart += capture.format.count }
            }
            checkRoutes(active)
            if (dual) {
                // Drop queued startup samples from both streams before comparing their levels.
                for (input in active) repeat(4) {
                    input.recorder.read(input.samples, 0, input.samples.size, AudioRecord.READ_NON_BLOCKING)
                }
            }
            val count = channelStart
            val routes = active.map { PaddleInputs.Route(inputs.identity(it.device), it.device.id, it.capture.format, systemDefault) }
            val initialGains = previousProfile?.takeIf { it.routes == routes }?.gains ?: ChannelGains(List(count) { 0 })
            if (mode == Mode.SETUP) {
                selectedMapping = Mapping(-1, -1)
                setupGains = initialGains
            }
            if (mode != Mode.PLAY) {
                val labels = active.flatMap { input ->
                    val labels = inputs.channelLabels(input.recorder)
                    if (dual) labels.map { "${inputs.label(input.device)} / $it" } else labels
                }
                channels(labels, active.joinToString(" + ") { "${inputs.label(it.device)} · ${inputs.describe(it.capture)}" },
                    (saved?.gains ?: initialGains).decibels)
            }
            if (mode == Mode.SETUP) {
                stage(if (count >= 2) 1 else 0)
                status(if (count >= 2) "Gently blow near each mic and watch which meter responds. Assign a different channel to each side."
                    else "Android returned one channel. Try Stereo, a different input, or another recording mode.")
            } else if (mode == Mode.TEST) {
                status(if (saved?.legacy != null) "Testing previous calibration. Run Grip and taps to train the new detector."
                    else "Testing trained paddles. Adjust your grip and tap each side. The PC receives no paddle input.")
            }

            val energy = DoubleArray(count)
            val edges = DoubleArray(count)
            val previousSamples = DoubleArray(count)
            val meterValues = IntArray(count)
            val left = mutableListOf<Impact>()
            val right = mutableListOf<Impact>()
            val grip = mutableListOf<Impact>()
            var detector = ImpactDetector()
            var calibration: Mapping? = null
            var calibrationGains: ChannelGains? = null
            var lastTap = SystemClock.elapsedRealtime()
            var lastMeter = 0L
            var lastRouteCheck = lastTap
            var gripUntil = 0L
            var tapUntil = 0L

            while (generation == current) {
                energy.fill(0.0)
                edges.fill(0.0)
                for (input in active) {
                    val stride = input.capture.format.count
                    val read = input.recorder.read(input.samples, 0, input.samples.size, AudioRecord.READ_BLOCKING)
                    check(read >= stride && read % stride == 0)
                    if (generation != current) return
                    val frames = read / stride
                    for (offset in 0 until read step stride) {
                        for (channel in 0 until stride) {
                            val index = input.channelStart + channel
                            val value = input.samples[offset + channel].toDouble()
                            val edge = value - previousSamples[index]
                            previousSamples[index] = value
                            energy[index] += value * value
                            edges[index] += edge * edge
                        }
                    }
                    for (index in input.channelStart until input.channelStart + stride) {
                        energy[index] /= frames.toDouble()
                        edges[index] /= frames.toDouble()
                    }
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastRouteCheck >= 300) {
                    lastRouteCheck = now
                    checkRoutes(active)
                }
                // Apply amplitude gain to squared measurements without clipping the samples.
                val gains = saved?.gains ?: calibrationGains ?: setupGains
                for (channel in 0 until count) {
                    energy[channel] *= gains.power[channel]
                    edges[channel] *= gains.power[channel]
                }
                if (mode != Mode.PLAY) {
                    for (channel in 0 until count) {
                        meterValues[channel] = max(meterValues[channel], meter(sqrt(energy[channel])))
                    }
                    if (now - lastMeter >= 75) {
                        lastMeter = now
                        levels(meterValues)
                        meterValues.fill(0)
                    }
                }

                if (mode == Mode.SETUP && requestGrip) {
                    requestGrip = false
                    val pair = selectedMapping
                    if (!pair.valid(count)) {
                        status("Assign two different active channels before calibrating.")
                        continue
                    }
                    calibration = pair
                    calibrationGains = gains
                    left.clear()
                    right.clear()
                    grip.clear()
                    detector = ImpactDetector()
                    lastTap = now
                    gripUntil = now + 3800
                    tapUntil = 0
                    stage(2)
                    status("For four seconds, shift your grip as you play. Avoid paddle taps so the detector can learn grip noise.")
                }

                val mapping = saved?.mapping ?: calibration ?: continue
                val a = energy[mapping.left]
                val b = energy[mapping.right]
                val edgeL = edges[mapping.left]
                val edgeR = edges[mapping.right]
                val muted = now < muteUntil
                val impact = if (saved?.legacy == null) detector.accept(a, b, edgeL, edgeR, muted) else null

                if (mode == Mode.SETUP) {
                    if (gripUntil != 0L) {
                        if (now < gripUntil) {
                            if (impact != null && now - lastTap >= 100 && grip.size < TapModel.MAX_GRIPS) {
                                grip.add(impact)
                                lastTap = now
                            }
                            continue
                        }
                        gripUntil = 0
                        tapUntil = now + 30_000
                        lastTap = now
                        status("Tap the left side of the frame five times.")
                        continue
                    }
                    if (now >= tapUntil) {
                        calibration = null
                        calibrationGains = null
                        stage(1)
                        status("Calibration timed out. Check the selected meters and try again.")
                        continue
                    }
                    if (impact == null || now - lastTap < 380) continue
                    lastTap = now
                    if (left.size < TapModel.TAPS) {
                        left.add(impact)
                        status(if (left.size == TapModel.TAPS) "Now tap the right frame five times." else "Left frame · ${left.size} / 5")
                    } else {
                        right.add(impact)
                        status("Right frame · ${right.size} / 5")
                        if (right.size == TapModel.TAPS) {
                            calibration = null
                            calibrationGains = null
                            val model = TapModel.train(left, right, grip)
                            if (generation != current) return
                            if (model != null) saveCalibration(routes, mapping, gains, model)
                            stage(1)
                            status(if (model != null) "Detector trained and saved. Use Test taps to check both sides."
                                else "Couldn’t reliably tell the sides apart. Check the meters and retry with evenly spaced taps.")
                        }
                    }
                    continue
                }

                val side = saved?.legacy?.detect(a, b, edgeL + edgeR)
                    ?: impact?.let { saved?.model?.predict(it) } ?: continue
                if (now - lastTap < 165 || muted) continue
                if (dual) checkRoutes(active)
                lastTap = now
                if (generation != current) break
                if (mode == Mode.TEST) status(if (side == 0) "Left tap detected" else "Right tap detected") else tap(side)
            }
        } finally {
            for ((recorder) in captures.asReversed()) {
                runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
                recorder.release()
            }
        }
    }

    private fun checkRoutes(active: List<ActiveInput>) {
        for (input in active) {
            if (input.recorder.routedDevice?.id != input.device.id) {
                throw InputUnavailable("The microphone route changed. Restart the meters to select and verify the inputs.")
            }
            if (inputs.isSilenced(input.recorder)) {
                throw InputUnavailable(if (active.size == 2) "Android muted one microphone when both were opened. Try Standard mode or use one multichannel input."
                    else "Android is muting this microphone input. Check microphone access and try again.")
            }
        }
    }

    private fun saveCalibration(
        routes: List<PaddleInputs.Route>, mapping: Mapping, gains: ChannelGains,
        model: TapModel
    ) {
        val editor = preferences.edit()
        for ((index, route) in routes.withIndex()) {
            val prefix = if (index == 0) "tap-v3" else "tap-v3-second"
            editor.putString("$prefix-route", route.identity)
                .putInt("$prefix-route-id", route.deviceId)
                .putInt("$prefix-source", route.format.source)
                .putInt("$prefix-count", route.format.count)
                .putInt("$prefix-mask", route.format.indexMask)
                .putBoolean("$prefix-system-default", route.systemDefault)
        }
        if (routes.size == 1) editor.remove("tap-v3-second-route")
        gains.decibels.forEachIndexed { channel, gain -> editor.putInt("tap-v3-gain-$channel", gain) }
        editor
            .putInt("tap-v3-channel-left", mapping.left).putInt("tap-v3-channel-right", mapping.right)
            .putString("tap-model-v1", model.encode())
            .remove("tap-v3-left").remove("tap-v3-right").remove("tap-v3-min").remove("tap-v3-sharp")
            .apply()
    }

    private fun meter(rms: Double): Int =
        ((20 * log10(max(1.0, rms) / 32768.0) + 65) * (100.0 / 65)).roundToInt().coerceIn(0, 100)
}
