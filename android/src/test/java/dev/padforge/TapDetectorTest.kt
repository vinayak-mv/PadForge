package dev.padforge

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class TapDetectorTest {
    // Synthetic interleaved audio with independent gain, polarity and arrival time.
    private fun tap(
        delay: Int, leftGain: Double = 1.0, rightGain: Double = 1.0,
        onset: Int = 420, mutedBlock: Int? = null, swap: Boolean = false
    ): Impact? {
        val detector = ImpactDetector()
        val audio = ShortArray(384 * 5 * 2)
        val random = Random(42)
        repeat(160) { frame ->
            val value = random.nextInt(-4000, 4000) * (160 - frame) / 160
            audio[(onset + frame) * 2] = (value * leftGain).toInt().toShort()
            audio[(onset + delay + frame) * 2 + 1] = (value * rightGain).toInt().toShort()
        }
        val previous = DoubleArray(2)
        for (block in 0 until 5) {
            val pcm = audio.copyOfRange(block * 768, (block + 1) * 768)
            val energy = DoubleArray(2)
            val edges = DoubleArray(2)
            for (i in pcm.indices) {
                val channel = i % 2
                val value = pcm[i].toDouble()
                val edge = value - previous[channel]
                energy[channel] += value * value / 384
                edges[channel] += edge * edge / 384
                previous[channel] = value
            }
            val event = detector.accept(pcm, 384, 2, if (swap) 1 else 0, if (swap) 0 else 1,
                energy, edges, block == mutedBlock)
            if (event != null) return event
        }
        return null
    }

    private val left = List(5) { requireNotNull(tap(5 + it % 2)) }
    private val right = List(5) { requireNotNull(tap(-5 - it % 2)) }

    @Test fun earlierMicWinsEvenIfItIsQuieter() {
        val model = requireNotNull(TapModel.train(left, right, emptyList()))
        val quietLeft = requireNotNull(tap(5, .15, 2.0))
        assertEquals(5.0, quietLeft.delay, .1)
        assertEquals(0, model.predict(quietLeft))
        assertEquals(1, model.predict(requireNotNull(tap(-5, 2.0, -.15))))
        assertEquals(1, model.predict(requireNotNull(tap(5, swap = true))))
        assertNull(model.predict(requireNotNull(tap(0))))
        assertNull(model.predict(requireNotNull(tap(23))))
    }

    @Test fun handlesBoundariesDeadChannelsAndMutedImpacts() {
        for (onset in listOf(380, 383, 384, 386, 399)) {
            assertEquals(-7.0, requireNotNull(tap(-7, onset = onset)).delay, .1)
        }
        assertNull(tap(5, rightGain = 0.0))
        assertNull(tap(5, mutedBlock = 2))
    }

    @Test fun timingRejectsRepeatedAmbiguousPeaksAndRespectsMappedChannels() {
        val timing = TapTiming()
        val pcm = ShortArray(384 * 4)
        for (i in 0 until 384) {
            pcm[i * 4 + 1] = (if (i % 8 == 0) 3000 else 0).toShort()
            pcm[i * 4 + 3] = pcm[i * 4 + 1]
        }
        timing.append(pcm, 384, 4, 1, 3, false)
        assertNull(timing.estimate())
        pcm.fill(0)
        pcm[100 * 4 + 3] = 2000
        pcm[108 * 4 + 1] = 1000
        timing.append(pcm, 384, 4, 3, 1, false)
        assertEquals(8.0, requireNotNull(timing.estimate()).delaySamples, .1)
    }

    @Test fun motionCanRejectAGripButCannotChooseTheOtherSide() {
        val training = left.map { it.copy(acceleration = 1.2, rotation = 1.0) }
        val grip = left.first().copy(acceleration = .1, rotation = .1)
        val model = requireNotNull(TapModel.train(training, right, listOf(grip)))
        val restored = requireNotNull(TapModel.decode(model.encode()))
        assertNull(restored.predict(grip.copy(acceleration = .15)))
        assertEquals(0, restored.predict(training[1]))
        assertNull(restored.predict(training[1].copy(rotation = 4.5)))
        assertEquals(1, restored.predict(right[0]))
        assertNull(TapModel.decode("invalid"))
        assertNull(TapModel.decode(model.encode().replaceFirst(";",";NaN,")))
    }

    @Test fun motionTraceUsesOnlyNearbySamplesAndIgnoresSteadyMovement() {
        val trace = MotionTrace()
        val time = 1_000_000_000L
        repeat(10) { trace.add(time + it * 5_000_000L, 1.0, 0.0, 9.81) }
        assertEquals(0.0, requireNotNull(trace.peak(time + 10_000_000)), .001)
        trace.add(time + 50_000_000, 4.0, 4.0, 9.81)
        assertEquals(5.0, requireNotNull(trace.peak(time + 45_000_000)), .001)
        assertNull(trace.peak(time + 200_000_000))
    }

    @Test fun rejectsMirroredChannelsRegardlessOfMotionOrGain() {
        val mirrored = List(5) { requireNotNull(tap(0, .4, 1.5)) }
        assertNull(TapModel.train(mirrored, mirrored.map { it.copy(acceleration = 3.0) }, emptyList()))
        assertNull(TapModel.train(left, right.take(4), emptyList()))
        assertNull(TapModel.train(left, right, listOf(left.first())))
        assertNull(TapModel.train(left.take(3) + right.take(2), right, emptyList()))
    }
}
