package dev.padforge

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Delay in samples, transient shape in dB and optional motion around the onset. */
internal data class Impact(
    val delay: Double,
    val sharpness: Double,
    val decay: Double,
    val acceleration: Double? = null,
    val rotation: Double? = null
)

/** Collect the onset and two more 8 ms blocks. */
internal class ImpactDetector {
    private val timing = TapTiming()
    var framesAgo = 0
        private set
    private var floor = 30.0
    private var previous = 30.0
    private var remaining = 0
    private var leftSum = 0.0
    private var rightSum = 0.0
    private var edgeSum = 0.0
    private var peak = 0.0

    fun accept(
        pcm: ShortArray, frames: Int, stride: Int, channelL: Int, channelR: Int,
        energy: DoubleArray, edges: DoubleArray, muted: Boolean
    ): Impact? {
        timing.append(pcm, frames, stride, channelL, channelR, remaining > 0)
        val left = energy[channelL]
        val right = energy[channelR]
        val total = left + right
        val rms = sqrt(total / 2)
        val before = previous
        previous = rms
        if (muted) {
            remaining = 0
            return null
        }
        if (remaining == 0) {
            // Limit how much a single loud block can raise the background estimate.
            floor += .03 * (min(rms, floor * 3) - floor)
            if (rms < max(90.0, floor * 3.5) || rms < before * 1.6) return null
            remaining = 3
            leftSum = 0.0
            rightSum = 0.0
            edgeSum = 0.0
            peak = 0.0
        }
        leftSum += left
        rightSum += right
        edgeSum += edges[channelL] + edges[channelR]
        peak = max(peak, total)
        if (--remaining > 0) return null
        val power = leftSum + rightSum
        if (min(leftSum, rightSum) < power * .0001 || edgeSum < power * .004) return null
        val arrival = timing.estimate() ?: return null
        framesAgo = arrival.framesAgo
        return Impact(arrival.delaySamples, db(edgeSum, power), db(peak, total).coerceAtMost(30.0))
    }

    private fun db(a: Double, b: Double) = 10 * log10((a + 1) / (b + 1))
}

/** A small nearest-neighbor classifier trained on this phone and grip. */
internal class TapModel(
    private val left: List<Impact>,
    private val right: List<Impact>,
    private val grip: List<Impact>
) {
    private fun medianDelay(examples: List<Impact>) = examples.map { it.delay }.sorted()[examples.size / 2]
    private val separation = abs(medianDelay(left) - medianDelay(right))
    private val delayScale = (separation / 3).coerceIn(.4, 3.0)

    fun predict(event: Impact): Int? {
        // Only arrival timing chooses a side. Shape and motion can veto a poor match.
        val leftScore = score(event, left, timingOnly = true)
        val rightScore = score(event, right, timingOnly = true)
        val best = min(leftScore, rightScore)
        if (best > 8 || best + .35 >= .75 * max(leftScore, rightScore)) return null
        val matches = if (leftScore < rightScore) left else right
        val jointScore = score(event, matches, timingOnly = false)
        if (jointScore > 8 || grip.any { distance(event, it) <= jointScore * 1.25 + .4 }) return null
        return if (leftScore < rightScore) 0 else 1
    }

    private fun score(event: Impact, examples: List<Impact>, timingOnly: Boolean): Double {
        var nearest = Double.POSITIVE_INFINITY
        var second = Double.POSITIVE_INFINITY
        for (example in examples) {
            val d = if (timingOnly) timingDistance(event, example) else distance(event, example)
            if (d < nearest) {
                second = nearest
                nearest = d
            } else if (d < second) second = d
        }
        return (nearest + second) / 2
    }

    fun validationRate(side: Int): Double {
        // Hold each tap out in turn so it cannot be its own nearest neighbor.
        val examples = if (side == 0) left else right
        val hits = examples.indices.count { index ->
            val others = examples.filterIndexed { i, _ -> i != index }
            val heldOut = if (side == 0) TapModel(others, right, grip) else TapModel(left, others, grip)
            heldOut.predict(examples[index]) == side
        }
        return hits.toDouble() / examples.size
    }

    fun hasStereoSeparation() = separation >= .5

    private fun squared(value: Double) = value * value

    private fun timingDistance(a: Impact, b: Impact) = squared((a.delay - b.delay) / delayScale)

    private fun distance(a: Impact, b: Impact): Double {
        fun motion(x: Double?, y: Double?) = if (x == null || y == null) 0.0 else squared((x - y) / .75)
        return timingDistance(a, b) +
            squared((a.sharpness - b.sharpness) / 5) +
            squared((a.decay - b.decay) / 12) +
            motion(a.acceleration, b.acceleration) + motion(a.rotation, b.rotation)
    }

    fun encode() = (left + right + grip).joinToString(";", prefix = "v3,${left.size},${right.size};") {
        listOf(it.delay, it.sharpness, it.decay, it.acceleration, it.rotation).joinToString(",") { value ->
            value?.toString() ?: "-"
        }
    }

    companion object {
        const val MAX_TAPS_PER_SIDE = 24
        const val MAX_GRIPS = 32
        private const val MIN_TAPS = 5

        fun train(left: List<Impact>, right: List<Impact>, grip: List<Impact>): TapModel? {
            if (left.size !in MIN_TAPS..MAX_TAPS_PER_SIDE || right.size !in MIN_TAPS..MAX_TAPS_PER_SIDE ||
                grip.size > MAX_GRIPS) return null
            return TapModel(left.toList(), right.toList(), grip.toList()).takeIf {
                it.hasStereoSeparation() && it.validationRate(0) >= .8 && it.validationRate(1) >= .8
            }
        }

        fun decode(encoded: String): TapModel? {
            val header = encoded.substringBefore(';').split(',')
            if (header.size != 3 || header[0] != "v3") return null
            val leftCount = header[1].toIntOrNull() ?: return null
            val rightCount = header[2].toIntOrNull() ?: return null
            if (leftCount !in MIN_TAPS..MAX_TAPS_PER_SIDE || rightCount !in MIN_TAPS..MAX_TAPS_PER_SIDE) return null
            val rows = encoded.substringAfter(';').split(';')
            val tapCount = leftCount + rightCount
            if (rows.size !in tapCount..tapCount + MAX_GRIPS) return null
            val examples = rows.map { row ->
                val values = row.split(',').map { if (it == "-") null else it.toDoubleOrNull() ?: return null }
                if (values.size != 5 || values.any { it != null && !it.isFinite() }) return null
                val delay = values[0] ?: return null
                if (abs(delay) > TapTiming.MAX_DELAY) return null
                Impact(delay, values[1] ?: return null, values[2] ?: return null, values[3], values[4])
            }
            return train(examples.take(leftCount), examples.subList(leftCount, tapCount), examples.drop(tapCount))
        }
    }
}
