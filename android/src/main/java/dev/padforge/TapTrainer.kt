package dev.padforge

import kotlin.math.sqrt

/** A guided, labeled session. Gameplay never feeds predictions back as training labels. */
internal class TapTrainer(start: Long) {
    private enum class Phase { GRIP, BASELINE, REGRIP, PRACTICE, VERIFY, FINISHED }

    private class Side {
        val examples = mutableListOf<Impact>()
        private val checks = mutableListOf<Boolean>()
        private var hits = 0
        val progress get() = if (checks.isEmpty()) "—" else "$hits/${checks.size}"

        fun check(correct: Boolean) {
            checks.add(correct)
            if (checks.size > 20) checks.removeAt(0)
            hits = checks.count { it }
        }

        // A one-sided score test against 70% as a stopping heuristic. A miss costs
        // more practice, and we always require a clean run after a recent mistake.
        fun ready(): Boolean {
            val n = checks.size
            return n >= 3 && checks.takeLast(3).all { it } &&
                hits - .70 * n >= 1.645 * sqrt(.70 * .30 * n)
        }
    }

    private val sides = listOf(Side(), Side())
    private val grip = mutableListOf<Impact>()
    private var phase = Phase.GRIP
    private var side = 0
    private var consecutive = 0
    private var acceptAfter = start + 300
    private var deadline = start + 4000
    private var candidate: TapModel? = null
    private var falseTrigger = false
    private var showHintAt = 0L

    val targetSide: Int? get() = if (phase == Phase.BASELINE || phase == Phase.PRACTICE) side else null
    val finished get() = phase == Phase.FINISHED
    val result: TapModel? get() = if (finished) candidate else null
    var message = "Keep your usual case on. Shift your grip for four seconds without tapping."
        private set

    fun advance(now: Long, impact: Impact?) {
        if (finished) return
        if (targetSide == null) {
            observeGrip(now, impact)
            return
        }
        if (now >= deadline) {
            phase = Phase.FINISHED
            message = "No tap detected for a minute. Check the meters and start again."
            return
        }
        if (impact == null || now < acceptAfter) {
            if (now >= showHintAt) {
                message += "\nNo clear arrival timing. Check mic clearance or try Unprocessed stereo."
                showHintAt = Long.MAX_VALUE
            }
            return
        }
        val current = sides[side]
        if (phase == Phase.PRACTICE) {
            // Predict first. This tap must never help classify itself.
            current.check(model().predict(impact) == side)
        }
        current.examples.add(impact)
        if (current.examples.size > TapModel.MAX_TAPS_PER_SIDE) current.examples.removeAt(0)
        consecutive++
        if (phase == Phase.BASELINE) {
            when {
                current.examples.size < 4 -> prompt(now, side)
                side == 0 -> prompt(now, 1)
                else -> {
                    phase = Phase.REGRIP
                    acceptAfter = now + 800
                    deadline = now + 3500
                    message = "Pause taps. Settle into a slightly different playing grip for three seconds."
                }
            }
        } else choosePractice(now)
    }

    private fun model() = TapModel(sides[0].examples, sides[1].examples, grip.toList())

    private fun observeGrip(now: Long, impact: Impact?) {
        if (now < deadline) {
            if (now >= acceptAfter && impact != null) {
                val triggered = candidate?.predict(impact)
                if (triggered != null) {
                    sides[triggered].check(false)
                    falseTrigger = true
                }
                if (candidate == null || triggered != null) {
                    grip.add(impact)
                    if (grip.size > TapModel.MAX_GRIPS) grip.removeAt(0)
                }
                acceptAfter = now + 100
            }
            return
        }
        if (phase == Phase.VERIFY && !falseTrigger) {
            phase = Phase.FINISHED
            message = "Training complete. Use Test taps to check both sides."
            return
        }
        val retry = phase == Phase.VERIFY
        phase = if (phase == Phase.GRIP) Phase.BASELINE else Phase.PRACTICE
        candidate = null
        consecutive = 0
        prompt(now, if (retry && sides[0].ready()) 1 else 0)
        if (retry) message += " A grip change triggered a paddle. Let’s check again."
    }

    private fun choosePractice(now: Long) {
        val model = model()
        val leftReady = sides[0].ready() && model.validationRate(0) >= .85
        val rightReady = sides[1].ready() && model.validationRate(1) >= .85
        if (leftReady && rightReady && model.hasStereoSeparation()) {
            // Freeze the exact model being tested. Only failed checks teach new grip examples.
            candidate = model
            phase = Phase.VERIFY
            falseTrigger = false
            acceptAfter = now + 800
            deadline = now + 4800
            message = "Final check. Stop tapping and shift your grip for four seconds as you would in play."
            return
        }
        val next = when {
            // Recheck both sides if the user has spent a long time on one grip.
            consecutive >= 6 -> 1 - side
            leftReady && !rightReady -> 1
            rightReady && !leftReady -> 0
            consecutive >= 3 -> 1 - side
            else -> side
        }
        prompt(now, next)
    }

    private fun prompt(now: Long, next: Int) {
        if (next != side) consecutive = 0
        side = next
        acceptAfter = now + if (consecutive == 0) 750 else 350
        deadline = now + 60_000
        showHintAt = now + 8000
        val name = if (side == 0) "LEFT" else "RIGHT"
        val count = sides[side].examples.size
        message = if (phase == Phase.BASELINE) {
            "Tap $name at your usual strength. Pause half a second between taps.\nExamples collected · $count"
        } else {
            val advice = when {
                sides.all { it.examples.size >= 10 } && !model().hasStereoSeparation() ->
                    "Both sides have similar arrival times. Check mic clearance or try another stereo mode."
                count >= TapModel.MAX_TAPS_PER_SIDE -> "Tap the edge consistently with your normal grip."
                else -> "Vary tap strength slightly."
            }
            "Tap $name. $advice\nRecent checks passed · Left ${sides[0].progress} · Right ${sides[1].progress}"
        }
    }
}
