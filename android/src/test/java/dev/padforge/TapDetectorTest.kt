package dev.padforge

import org.junit.Assert.*
import org.junit.Test

class TapDetectorTest {
    // Mean-square block levels. Even a left tap is louder at the right microphone.
    private fun impact(ratio: Double, strength: Double = 1.0, sharpness: Double = .25): Impact {
        val detector = ImpactDetector()
        fun block(level: Double): Impact? {
            val power = level * strength
            return detector.accept(power * ratio, power, power * ratio * sharpness, power * sharpness, false)
        }
        assertNull(block(400000.0))
        assertNull(block(160000.0))
        return requireNotNull(block(40000.0))
    }

    private val left = List(5) { impact(.62 + it * .02, .8 + it * .1) }
    private val right = List(5) { impact(.12 + it * .01, .8 + it * .1) }

    @Test fun learnsBiasedChannelsAndRejectsAmbiguousOrUnfamiliarEvents() {
        val model = requireNotNull(TapModel.train(left, right, emptyList()))
        assertEquals(0, model.predict(impact(.60, 1.4)))
        assertEquals(1, model.predict(impact(.14, .55)))
        assertNull(model.predict(impact(.30)))
        assertNull(model.predict(impact(20.0)))
    }

    @Test fun learnsGripNoiseAndRestoresItAlongsideTapExamples() {
        val grip = impact(.66, 1.3, .04)
        val similarGrip = impact(.64, 1.2, .05)
        assertEquals(0, TapModel.train(left, right, emptyList())?.predict(similarGrip))
        val model = requireNotNull(TapModel.train(left, right, listOf(grip)))
        val restored = requireNotNull(TapModel.decode(model.encode()))
        assertNull(restored.predict(similarGrip))
        assertEquals(1, restored.predict(impact(.16)))
        assertEquals(0, restored.predict(impact(.64)))
        assertNull(TapModel.decode("invalid"))
        assertNull(TapModel.decode(model.encode().replaceFirst(",", "NaN,")))
    }

    @Test fun refusesUnreliableTraining() {
        assertNull(TapModel.train(left, left, emptyList()))
        assertNull(TapModel.train(left, right.take(4), emptyList()))
        assertNull(TapModel.train(left, right, listOf(impact(.66))))
        assertNull(TapModel.train(left.take(3) + right.take(2), right, emptyList()))
        val mirrored = List(5) { impact(1.0, it + 1.0) }
        assertNull(TapModel.train(mirrored, mirrored.map { it.copy(level = it.level - 15) }, emptyList()))
    }

    @Test fun aggregatesAcrossBlocksAndCancelsPendingImpactsOnMute() {
        val detector = ImpactDetector()
        fun block(level: Double, muted: Boolean = false) =
            detector.accept(level * .65, level, level * .13, level * .2, muted)
        assertNull(block(30000.0))
        assertNull(block(400000.0))
        val delayedPeak = requireNotNull(block(40000.0))
        assertEquals(0, TapModel.train(left, right, emptyList())?.predict(delayedPeak))
        assertNull(block(400000.0))
        assertNull(block(160000.0, true))
        assertNull(block(40000.0))
        repeat(60) { assertNull(block(40000.0)) }
    }

    @Test fun rejectsDeadChannelAndSlowGripChanges() {
        val detector = ImpactDetector()
        repeat(3) { assertNull(detector.accept(0.0, 400000.0, 0.0, 100000.0, false)) }
        repeat(100) { step ->
            val level = (step + 1.0) * (step + 1.0) * 100.0
            assertNull(detector.accept(level, level, level * .1, level * .1, false))
        }
    }

    @Test fun usesHighFrequencyBalanceWhenOverallLevelsAreSimilar() {
        val softLeft = left.map { it.copy(balance = -2.0) }
        val softRight = right.map { it.copy(balance = -2.0) }
        val model = requireNotNull(TapModel.train(softLeft, softRight, emptyList()))
        assertEquals(0, model.predict(impact(.65).copy(balance = -2.1)))
        assertEquals(1, model.predict(impact(.13).copy(balance = -1.9)))
    }
}
