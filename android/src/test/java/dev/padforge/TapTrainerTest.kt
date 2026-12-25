package dev.padforge

import org.junit.Assert.*
import org.junit.Test

class TapTrainerTest {
    private val trainer = TapTrainer(0)
    private var time = 0L
    private val taps = listOf(
        Impact(2.0, -6.0, 11.0, .6, .4),
        Impact(-5.0, -6.0, 11.0, .7, .3)
    )

    private fun advance(ms: Long, impact: Impact? = null) {
        time += ms
        trainer.advance(time, impact)
    }

    private fun startPractice() {
        advance(4000)
        for (side in 0..1) repeat(4) {
            assertEquals(side, trainer.targetSide)
            advance(800, taps[side])
        }
        assertNull(trainer.targetSide)
        advance(3500)
    }

    private fun practiceUntilGripCheck(): IntArray {
        val counts = IntArray(2)
        repeat(80) {
            val side = trainer.targetSide ?: return counts
            counts[side]++
            advance(800, taps[side].copy(sharpness = -7.0 + counts[side] % 3))
        }
        fail("Did not reach grip check")
        return counts
    }

    @Test fun waitsForNewEvidenceAndACleanGripCheck() {
        startPractice()
        val counts = practiceUntilGripCheck()
        assertTrue(counts.all { it > 5 })
        assertFalse(trainer.finished)
        assertNull(trainer.result)
        advance(1000, taps[0].copy(acceleration = 4.0))
        advance(3800)
        assertTrue(trainer.finished)
        val restored = requireNotNull(TapModel.decode(requireNotNull(trainer.result).encode()))
        assertEquals(0, restored.predict(taps[0]))
        assertEquals(1, restored.predict(taps[1]))
    }

    @Test fun asksForMoreExamplesAfterAGripChangeOnOneSide() {
        startPractice()
        val shifted = taps[0].copy(delay = 12.0)
        val counts = IntArray(2)
        while (trainer.targetSide != null) {
            val side = requireNotNull(trainer.targetSide)
            counts[side]++
            assertTrue(counts[side] < 40)
            advance(800, if (side == 0) shifted else taps[1])
        }
        assertTrue(counts[0] > counts[1])
        advance(4800)
        val model = requireNotNull(TapModel.decode(requireNotNull(trainer.result).encode()))
        assertEquals(0, model.predict(shifted))
        assertEquals(0, model.predict(taps[0]))
        assertEquals(1, model.predict(taps[1]))
    }

    @Test fun falseGripTriggerResumesPracticeAndTeachesRejection() {
        startPractice()
        practiceUntilGripCheck()
        val grip = taps[1].copy(sharpness = -14.0)
        advance(1500, grip)
        advance(3300)
        assertFalse(trainer.finished)
        assertNull(trainer.result)
        assertEquals(1, trainer.targetSide)
        practiceUntilGripCheck()
        advance(1500, grip)
        advance(3300)
        val model = requireNotNull(trainer.result)
        assertNull(model.predict(grip))
        assertEquals(1, model.predict(taps[1]))
    }

    @Test fun ambiguousSignalsNeverPassByAccumulatingTaps() {
        startPractice()
        repeat(100) { advance(800, taps[0].copy(delay = 0.0)) }
        assertFalse(trainer.finished)
        assertNotNull(trainer.targetSide)
        advance(60_000)
        assertTrue(trainer.finished)
        assertNull(trainer.result)
    }

    @Test fun ignoresTransitionNoiseAndContinuesWhileTheUserIsPracticing() {
        advance(4000)
        repeat(3) { advance(120, taps[1]) }
        assertEquals(0, trainer.targetSide)
        advance(8000)
        assertTrue(trainer.message.contains("No clear arrival timing"))
        repeat(4) { advance(16_000, taps[0]) }
        assertFalse(trainer.finished)
        assertEquals(1, trainer.targetSide)
        assertFalse(trainer.message.contains("No clear arrival timing"))
    }

    @Test fun requiresNewTimingSamplesForOlderProfilesAndRejectsInvalidCounts() {
        val original = TapModel(List(5) { taps[0] }, List(5) { taps[1] }, emptyList())
        val oldFormat = original.encode().substringAfter(';')
        assertNull(TapModel.decode(oldFormat))
        assertNull(TapModel.decode("v2,5,5;$oldFormat"))
        assertNull(TapModel.decode("v3,5,8;$oldFormat"))
        assertNull(TapModel.decode("v3,-1,11;$oldFormat"))
    }
}
