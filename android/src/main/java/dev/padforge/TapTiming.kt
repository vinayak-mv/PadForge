package dev.padforge

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Positive delay means the same transient reached the mapped left channel first. */
internal data class Arrival(val delaySamples: Double, val framesAgo: Int)

/** Match a short attack in two channels of the same 48 kHz stream. */
internal class TapTiming {
    companion object {
        const val MAX_DELAY = 32
        private const val HISTORY = 96
    }

    private val left = DoubleArray(HISTORY + 3 * 384)
    private val right = DoubleArray(left.size)
    private val scores = DoubleArray(2 * MAX_DELAY + 1)
    private var end = HISTORY
    private var previousLeft = 0
    private var previousRight = 0

    fun append(pcm: ShortArray, frames: Int, stride: Int, channelL: Int, channelR: Int, collecting: Boolean) {
        if (!collecting) {
            // Keep the leading edge when the earlier mic fired just before a block boundary.
            left.copyInto(left, 0, end - HISTORY, end)
            right.copyInto(right, 0, end - HISTORY, end)
            end = HISTORY
        }
        for (frame in 0 until frames) {
            val a = pcm[frame * stride + channelL].toInt()
            val b = pcm[frame * stride + channelR].toInt()
            left[end] = (a - previousLeft).toDouble()
            right[end] = (b - previousRight).toDouble()
            previousLeft = a
            previousRight = b
            end++
        }
    }

    fun estimate(): Arrival? {
        // Find the first strong edge before later reflections and case resonance.
        val limit = minOf(end - MAX_DELAY, HISTORY + 2 * 384)
        var peak = 0.0
        for (i in HISTORY until limit) peak = max(peak, abs(left[i]))
        if (peak == 0.0) return null
        val onset = (HISTORY until limit).first { abs(left[it]) >= peak * .25 }
        val start = onset - MAX_DELAY
        val stop = minOf(end - MAX_DELAY, onset + 192)
        var best = 0
        for (lag in -MAX_DELAY..MAX_DELAY) {
            var aa = 0.0
            var bb = 0.0
            var ab = 0.0
            for (i in start until stop) {
                val a = left[i]
                val b = right[i + lag]
                aa += a * a
                bb += b * b
                ab += a * b
            }
            // Normalized cross-correlation removes gain differences and tolerates reversed polarity.
            val index = lag + MAX_DELAY
            scores[index] = abs(ab) / sqrt(max(1.0, aa * bb))
            if (scores[index] > scores[best]) best = index
        }
        val center = scores[best]
        if (center < .35 || best == 0 || best == scores.lastIndex) return null
        if (scores.indices.any { abs(it - best) > 2 && scores[it] > center * .92 }) return null
        val before = scores[best - 1]
        val after = scores[best + 1]
        val curvature = 2 * center - before - after
        if (curvature < 1e-6) return null
        val fraction = .5 * (after - before) / curvature
        return Arrival(best - MAX_DELAY + fraction, end - onset)
    }
}
