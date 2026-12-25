package dev.padforge

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import kotlin.math.ln
import kotlin.math.sqrt

/** Short changes in motion suppress the steady components of gravity and steering. */
internal class MotionTrace {
    private val times = LongArray(64)
    private val changes = DoubleArray(times.size)
    private var index = 0
    private var previousTime = 0L
    private var x = 0.0
    private var y = 0.0
    private var z = 0.0

    @Synchronized fun add(time: Long, nextX: Double, nextY: Double, nextZ: Double) {
        if (time <= previousTime || !nextX.isFinite() || !nextY.isFinite() || !nextZ.isFinite()) return
        if (previousTime != 0L && time - previousTime <= 30_000_000L) {
            val dx = nextX - x
            val dy = nextY - y
            val dz = nextZ - z
            times[index] = time
            changes[index] = sqrt(dx * dx + dy * dy + dz * dz)
            index = (index + 1) % times.size
        }
        previousTime = time
        x = nextX
        y = nextY
        z = nextZ
    }

    @Synchronized fun peak(time: Long): Double? {
        var samples = 0
        var peak = 0.0
        for (i in times.indices) {
            if (times[i] == 0L || times[i] !in time - 12_000_000L..time + 20_000_000L) continue
            peak = maxOf(peak, changes[i])
            samples++
        }
        return if (samples >= 2) peak else null
    }
}

internal class PaddleMotion(private val sensors: SensorManager) : SensorEventListener {
    private val acceleration = MotionTrace()
    private val rotation = MotionTrace()
    private val timestamp = AudioTimestamp()

    fun start() {
        for (type in intArrayOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE)) {
            val sensor = sensors.getDefaultSensor(type) ?: continue
            runCatching { sensors.registerListener(this, sensor, 5000) }
        }
    }

    fun stop() = sensors.unregisterListener(this)

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent) {
        val trace = if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) acceleration else rotation
        val v = event.values
        trace.add(event.timestamp, v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
    }

    fun enrich(impact: Impact, recorder: AudioRecord, onsetFrame: Long): Impact {
        // Audio timestamps and SensorEvent.timestamp share the boot clock. Exclude
        // missing samples instead of treating a delayed sensor callback as a still phone.
        val status = runCatching { recorder.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_BOOTTIME) }.getOrNull()
        if (status != AudioRecord.SUCCESS) return impact
        val time = timestamp.nanoTime + (onsetFrame - timestamp.framePosition) * 1_000_000_000L / 48000
        return impact.copy(
            acceleration = acceleration.peak(time)?.let { ln(1 + it) },
            rotation = rotation.peak(time)?.let { ln(1 + it * 10) }
        )
    }
}
