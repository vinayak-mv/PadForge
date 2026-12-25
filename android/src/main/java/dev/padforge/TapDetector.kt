package dev.padforge

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Measurements in dB from a short impact, with the selected channel gains already applied. */
internal data class Impact(
    val balance: Double,
    val edgeBalance: Double,
    val sharpness: Double,
    val decay: Double,
    val level: Double
)

/** Collect the onset and two more 8 ms blocks. Keep no audio between blocks. */
internal class ImpactDetector {
    private var floor = 30.0
    private var previous = 30.0
    private var remaining = 0
    private var leftSum = 0.0
    private var rightSum = 0.0
    private var leftEdges = 0.0
    private var rightEdges = 0.0
    private var peak = 0.0

    fun accept(left: Double, right: Double, edgeL: Double, edgeR: Double, muted: Boolean): Impact? {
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
            leftEdges = 0.0
            rightEdges = 0.0
            peak = 0.0
        }
        leftSum += left
        rightSum += right
        leftEdges += edgeL
        rightEdges += edgeR
        peak = max(peak, total)
        if (--remaining > 0) return null
        val energy = leftSum + rightSum
        val edges = leftEdges + rightEdges
        if (min(leftSum, rightSum) < energy * .0001 || edges < energy * .004) return null
        return Impact(
            db(leftSum, rightSum), db(leftEdges, rightEdges), db(edges, energy),
            db(peak, total).coerceAtMost(30.0), db(peak, 2.0 * 32768 * 32768)
        )
    }

    private fun db(a: Double, b: Double) = 10 * log10((a + 1) / (b + 1))
}

/** A small nearest-neighbor classifier trained on this phone and grip. */
internal class TapModel private constructor(
    private val left: List<Impact>,
    private val right: List<Impact>,
    private val grip: List<Impact>
) {
    fun predict(event: Impact): Int? = classify(event, left, right)

    private fun classify(event: Impact, leftExamples: List<Impact>, rightExamples: List<Impact>): Int? {
        val leftScore = score(event, leftExamples)
        val rightScore = score(event, rightExamples)
        val best = min(leftScore, rightScore)
        // Reject unfamiliar impacts, ambiguous directions and events resembling a grip adjustment.
        if (best > 8 || best + .35 >= .75 * max(leftScore, rightScore)) return null
        if (grip.any { distance(event, it) <= best * 1.25 + .4 }) return null
        return if (leftScore < rightScore) 0 else 1
    }

    private fun score(event: Impact, examples: List<Impact>): Double {
        var nearest = Double.POSITIVE_INFINITY
        var second = Double.POSITIVE_INFINITY
        for (example in examples) {
            val d = distance(event, example)
            if (d < nearest) {
                second = nearest
                nearest = d
            } else if (d < second) second = d
        }
        return (nearest + second) / 2
    }

    private fun passesValidation(): Boolean {
        // Hold each tap out in turn so it cannot be its own nearest neighbor.
        val leftHits = left.indices.count { index ->
            classify(left[index], left.filterIndexed { i, _ -> i != index }, right) == 0
        }
        val rightHits = right.indices.count { index ->
            classify(right[index], left, right.filterIndexed { i, _ -> i != index }) == 1
        }
        return leftHits >= TAPS - 1 && rightHits >= TAPS - 1
    }

    // Weight stereo cues more heavily than changes in tap strength and timing.
    private fun distance(a: Impact, b: Impact): Double {
        fun squared(value: Double) = value * value
        return squared((a.balance - b.balance) / 2.5) +
            squared((a.edgeBalance - b.edgeBalance) / 3) +
            squared((a.sharpness - b.sharpness) / 5) +
            squared((a.decay - b.decay) / 12) +
            squared((a.level - b.level) / 9)
    }

    fun encode() = (left + right + grip).joinToString(";") {
        listOf(it.balance, it.edgeBalance, it.sharpness, it.decay, it.level).joinToString(",")
    }

    companion object {
        const val TAPS = 5
        const val MAX_GRIPS = 32

        fun train(left: List<Impact>, right: List<Impact>, grip: List<Impact>): TapModel? {
            if (left.size != TAPS || right.size != TAPS || grip.size > MAX_GRIPS) return null
            fun separation(feature: (Impact) -> Double): Double =
                abs(left.map(feature).sorted()[TAPS / 2] - right.map(feature).sorted()[TAPS / 2])
            // Both sides can favor the same mic. Require a reproducible stereo difference.
            if (max(separation { it.balance }, separation { it.edgeBalance }) < 1.5) return null
            return TapModel(left.toList(), right.toList(), grip.toList()).takeIf { it.passesValidation() }
        }

        fun decode(encoded: String): TapModel? {
            val rows = encoded.split(';')
            if (rows.size !in 2 * TAPS..2 * TAPS + MAX_GRIPS) return null
            val examples = rows.map { row ->
                val values = row.split(',').map { it.toDoubleOrNull() ?: return null }
                if (values.size != 5 || values.any { !it.isFinite() }) return null
                Impact(values[0], values[1], values[2], values[3], values[4])
            }
            return train(examples.take(TAPS), examples.subList(TAPS, 2 * TAPS), examples.drop(2 * TAPS))
        }
    }
}
