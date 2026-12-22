package my.elyms.music.ui.player.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DegradationPolicyTest {

    private val policy = DegradationPolicy(debounceWindowCount = 2)

    @Test
    fun cleanSignalsKeepLevel0() {
        var state = DegradationState(level = AnimationLevel.LEVEL_0)
        val clean = MotionSignalSnapshot()

        repeat(5) {
            state = policy.evaluate(state, clean)
            assertEquals(AnimationLevel.LEVEL_0, state.level)
            assertNull(state.pendingTarget)
            assertEquals(0, state.consecutiveConfirmations)
        }
    }

    @Test
    fun level0ToLevel1TriggeredByOverBudgetRatioThreshold() {
        // Strictly below 1% threshold does not trigger.
        val belowThreshold = MotionSignalSnapshot(overBudgetFrameRatio = 0.0099f)
        assertFalse(belowThreshold.isFrameBudgetBreached())
        var state = DegradationState(level = AnimationLevel.LEVEL_0)
        repeat(3) {
            state = policy.evaluate(state, belowThreshold)
            assertEquals(AnimationLevel.LEVEL_0, state.level)
        }

        // At 1% threshold (>= 0.01f), 2 consecutive samples confirm L0 -> L1.
        val atThreshold = MotionSignalSnapshot(overBudgetFrameRatio = 0.01f)
        assertTrue(atThreshold.isFrameBudgetBreached())
        state = policy.evaluate(state, atThreshold)
        assertEquals(AnimationLevel.LEVEL_0, state.level)
        assertEquals(AnimationLevel.LEVEL_1, state.pendingTarget)
        assertEquals(1, state.consecutiveConfirmations)

        state = policy.evaluate(state, atThreshold)
        assertEquals(AnimationLevel.LEVEL_1, state.level)
        assertNull(state.pendingTarget)
        assertEquals(0, state.consecutiveConfirmations)
    }

    @Test
    fun level0ToLevel1TriggeredByGpuP95OverBudget() {
        val signal = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)
        var state = DegradationState(level = AnimationLevel.LEVEL_0)

        state = policy.evaluate(state, signal)
        assertEquals(AnimationLevel.LEVEL_0, state.level)

        state = policy.evaluate(state, signal)
        assertEquals(AnimationLevel.LEVEL_1, state.level)
    }

    @Test
    fun level0ToLevel1TriggeredByThreeConsecutiveOverBudgetFrames() {
        // 2 consecutive frames stay below threshold.
        val twoFrames = MotionSignalSnapshot(consecutiveOverBudgetFrames = 2)
        assertFalse(twoFrames.isFrameBudgetBreached())
        var state = DegradationState(level = AnimationLevel.LEVEL_0)
        repeat(3) {
            state = policy.evaluate(state, twoFrames)
            assertEquals(AnimationLevel.LEVEL_0, state.level)
        }

        // 3 consecutive frames trigger after debounce confirmation.
        val threeFrames = MotionSignalSnapshot(consecutiveOverBudgetFrames = 3)
        assertTrue(threeFrames.isFrameBudgetBreached())
        state = policy.evaluate(state, threeFrames)
        assertEquals(AnimationLevel.LEVEL_0, state.level)
        state = policy.evaluate(state, threeFrames)
        assertEquals(AnimationLevel.LEVEL_1, state.level)
    }

    @Test
    fun singleFrameOrAlternatingSpikesDoNotDegradeDueToHysteresis() {
        val spike = MotionSignalSnapshot(overBudgetFrameRatio = 0.05f)
        val clean = MotionSignalSnapshot()
        var state = DegradationState(level = AnimationLevel.LEVEL_0)

        // Alternating spike -> clean -> spike -> clean never reaches 2 consecutive confirmations.
        repeat(4) {
            state = policy.evaluate(state, spike)
            assertEquals(AnimationLevel.LEVEL_0, state.level)
            assertEquals(1, state.consecutiveConfirmations)

            state = policy.evaluate(state, clean)
            assertEquals(AnimationLevel.LEVEL_0, state.level)
            assertEquals(0, state.consecutiveConfirmations)
            assertNull(state.pendingTarget)
        }
    }

    @Test
    fun level1ToLevel2TriggeredByContinuedBudgetBreachWithoutCascadeJump() {
        val budgetBreach = MotionSignalSnapshot(
            overBudgetFrameRatio = 0.03f,
            gpuFrameTimeP95OverBudget = true,
            consecutiveOverBudgetFrames = 4,
        )
        var state = DegradationState(level = AnimationLevel.LEVEL_0)

        // Samples 1..2 confirm L0 -> L1 (does NOT jump straight to L2).
        state = policy.evaluate(state, budgetBreach)
        assertEquals(AnimationLevel.LEVEL_0, state.level)
        state = policy.evaluate(state, budgetBreach)
        assertEquals(AnimationLevel.LEVEL_1, state.level)
        assertEquals(0, state.consecutiveConfirmations)

        // Sample 3 starts confirmation for L1 -> L2 without immediate jump.
        state = policy.evaluate(state, budgetBreach)
        assertEquals(AnimationLevel.LEVEL_1, state.level)
        assertEquals(AnimationLevel.LEVEL_2, state.pendingTarget)
        assertEquals(1, state.consecutiveConfirmations)

        // Sample 4 confirms L1 -> L2.
        state = policy.evaluate(state, budgetBreach)
        assertEquals(AnimationLevel.LEVEL_2, state.level)
    }

    @Test
    fun level1ToLevel2TriggeredByThermalRise() {
        val thermal = MotionSignalSnapshot(thermalRiseOverThreshold = true)
        var state = DegradationState(level = AnimationLevel.LEVEL_1)

        state = policy.evaluate(state, thermal)
        assertEquals(AnimationLevel.LEVEL_1, state.level)

        state = policy.evaluate(state, thermal)
        assertEquals(AnimationLevel.LEVEL_2, state.level)
    }

    @Test
    fun thermalRiseAtLevel0DegradesToLevel2AfterDebounce() {
        val thermal = MotionSignalSnapshot(thermalRiseOverThreshold = true)
        var state = DegradationState(level = AnimationLevel.LEVEL_0)

        state = policy.evaluate(state, thermal)
        assertEquals(AnimationLevel.LEVEL_0, state.level)
        assertEquals(AnimationLevel.LEVEL_2, state.pendingTarget)

        state = policy.evaluate(state, thermal)
        assertEquals(AnimationLevel.LEVEL_2, state.level)
    }

    @Test
    fun audioUnderrunImmediatelyDegradesToLevel2FromLevel0OrLevel1() {
        val underrun = MotionSignalSnapshot(audioUnderrunDetected = true)

        val fromL0 = policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_0), underrun)
        assertEquals(AnimationLevel.LEVEL_2, fromL0.level)

        val fromL1 = policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_1), underrun)
        assertEquals(AnimationLevel.LEVEL_2, fromL1.level)

        // Already at L2 stays at L2 (only reduce-motion or L2 retest failure promotes to L3).
        val fromL2 = policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_2), underrun)
        assertEquals(AnimationLevel.LEVEL_2, fromL2.level)
    }

    @Test
    fun reduceMotionImmediatelyForcesLevel3FromAnyLevel() {
        val reduceMotion = MotionSignalSnapshot(reduceMotionEnabled = true)

        for (start in AnimationLevel.entries) {
            val next = policy.evaluate(DegradationState(level = start), reduceMotion)
            assertEquals(AnimationLevel.LEVEL_3, next.level)
            assertNull(next.pendingTarget)
            assertEquals(0, next.consecutiveConfirmations)
        }
    }

    @Test
    fun level2RetestFailureImmediatelyForcesLevel3() {
        val retestFailed = MotionSignalSnapshot(level2RetestFailed = true)

        val fromL2 = policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_2), retestFailed)
        assertEquals(AnimationLevel.LEVEL_3, fromL2.level)

        val fromL0 = policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_0), retestFailed)
        assertEquals(AnimationLevel.LEVEL_3, fromL0.level)
    }

    @Test
    fun combinedReduceMotionAndBudgetBreachStillLandsAtLevel3Immediately() {
        val combined = MotionSignalSnapshot(
            overBudgetFrameRatio = 0.05f,
            gpuFrameTimeP95OverBudget = true,
            audioUnderrunDetected = true,
            reduceMotionEnabled = true,
        )
        val next = policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_0), combined)
        assertEquals(AnimationLevel.LEVEL_3, next.level)
    }

    @Test
    fun recoveringSignalsNeverAutoUpgradeAfterDegradation() {
        val clean = MotionSignalSnapshot()

        for (degradedLevel in listOf(
            AnimationLevel.LEVEL_1,
            AnimationLevel.LEVEL_2,
            AnimationLevel.LEVEL_3,
        )) {
            var state = DegradationState(level = degradedLevel)
            repeat(10) {
                state = policy.evaluate(state, clean)
                assertEquals(degradedLevel, state.level)
            }
        }
    }

    @Test
    fun manualFrameBudgetSourceAndTrackerDriveTransitionsAndExplicitRetestReset() {
        val source = ManualFrameBudgetSource()
        val tracker = DegradationTracker(policy = DegradationPolicy(debounceWindowCount = 2))

        assertEquals(AnimationLevel.LEVEL_0, tracker.currentLevel)

        source.emit(MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true))
        tracker.onSignal(source.signals.value)
        assertEquals(AnimationLevel.LEVEL_0, tracker.currentLevel)

        tracker.onSignal(source.signals.value)
        assertEquals(AnimationLevel.LEVEL_1, tracker.currentLevel)

        // Clean signals do not auto-upgrade.
        source.emit(MotionSignalSnapshot())
        tracker.onSignal(source.signals.value)
        tracker.onSignal(source.signals.value)
        assertEquals(AnimationLevel.LEVEL_1, tracker.currentLevel)

        // Explicit retest reset restores LEVEL_0.
        tracker.resetForRetest()
        assertEquals(AnimationLevel.LEVEL_0, tracker.currentLevel)
    }
}
