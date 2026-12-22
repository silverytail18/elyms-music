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
    fun targetSwitchFromFrameBreachToThermalResetsCountToOneAndReduceMotionClearsPending() {
        var state = DegradationState(level = AnimationLevel.LEVEL_0)

        // 1st window: frame breach -> pending L1, count = 1.
        state = policy.evaluate(state, MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true))
        assertEquals(AnimationLevel.LEVEL_0, state.level)
        assertEquals(AnimationLevel.LEVEL_1, state.pendingTarget)
        assertEquals(1, state.consecutiveConfirmations)

        // 2nd window: switches to thermal rise -> target changes L1 -> L2, count stays 1 (reset).
        state = policy.evaluate(state, MotionSignalSnapshot(thermalRiseOverThreshold = true))
        assertEquals(AnimationLevel.LEVEL_0, state.level)
        assertEquals(AnimationLevel.LEVEL_2, state.pendingTarget)
        assertEquals(1, state.consecutiveConfirmations)

        // 3rd window: reduce motion interrupts immediately -> L3, pending cleared.
        state = policy.evaluate(state, MotionSignalSnapshot(reduceMotionEnabled = true))
        assertEquals(AnimationLevel.LEVEL_3, state.level)
        assertNull(state.pendingTarget)
        assertEquals(0, state.consecutiveConfirmations)
    }

    @Test
    fun powerSaveAloneTargetsLevel1AndDoesNotDegradeFurtherFromLevel1() {
        val powerSaveOnly = MotionSignalSnapshot(powerSave = true)

        // From LEVEL_0: 2 confirming windows move to LEVEL_1.
        var state = DegradationState(level = AnimationLevel.LEVEL_0)
        state = policy.evaluate(state, powerSaveOnly)
        assertEquals(AnimationLevel.LEVEL_0, state.level)
        assertEquals(AnimationLevel.LEVEL_1, state.pendingTarget)
        assertEquals(1, state.consecutiveConfirmations)

        state = policy.evaluate(state, powerSaveOnly)
        assertEquals(AnimationLevel.LEVEL_1, state.level)
        assertNull(state.pendingTarget)
        assertEquals(0, state.consecutiveConfirmations)

        // Already at LEVEL_1: powerSave alone must stay at LEVEL_1 (never escalate to LEVEL_2).
        repeat(4) {
            state = policy.evaluate(state, powerSaveOnly)
            assertEquals(AnimationLevel.LEVEL_1, state.level)
            assertNull(state.pendingTarget)
            assertEquals(0, state.consecutiveConfirmations)
        }
    }

    @Test
    fun powerSaveCombinedWithFrameBreachOrThermalRiseTargetsLevel2() {
        val combinedSignals = listOf(
            MotionSignalSnapshot(powerSave = true, overBudgetFrameRatio = 0.01f),
            MotionSignalSnapshot(powerSave = true, gpuFrameTimeP95OverBudget = true),
            MotionSignalSnapshot(powerSave = true, consecutiveOverBudgetFrames = 3),
            MotionSignalSnapshot(powerSave = true, thermalRiseOverThreshold = true),
        )

        for (signal in combinedSignals) {
            // From LEVEL_0 -> target L2 -> confirmed L2.
            var fromL0 = DegradationState(level = AnimationLevel.LEVEL_0)
            fromL0 = policy.evaluate(fromL0, signal)
            assertEquals(AnimationLevel.LEVEL_0, fromL0.level)
            assertEquals(AnimationLevel.LEVEL_2, fromL0.pendingTarget)
            assertEquals(1, fromL0.consecutiveConfirmations)

            fromL0 = policy.evaluate(fromL0, signal)
            assertEquals(AnimationLevel.LEVEL_2, fromL0.level)
            assertNull(fromL0.pendingTarget)
            assertEquals(0, fromL0.consecutiveConfirmations)

            // From LEVEL_1 -> target L2 -> confirmed L2.
            var fromL1 = DegradationState(level = AnimationLevel.LEVEL_1)
            fromL1 = policy.evaluate(fromL1, signal)
            assertEquals(AnimationLevel.LEVEL_1, fromL1.level)
            assertEquals(AnimationLevel.LEVEL_2, fromL1.pendingTarget)
            assertEquals(1, fromL1.consecutiveConfirmations)

            fromL1 = policy.evaluate(fromL1, signal)
            assertEquals(AnimationLevel.LEVEL_2, fromL1.level)
        }
    }

    @Test
    fun powerSavePriorityStaysBelowReduceMotionLevel2RetestFailureAndUnderrun() {
        // Reduce motion + powerSave -> immediate LEVEL_3 from any level.
        val reduceAndPowerSave = MotionSignalSnapshot(
            powerSave = true,
            gpuFrameTimeP95OverBudget = true,
            reduceMotionEnabled = true,
        )
        for (start in AnimationLevel.entries) {
            val next = policy.evaluate(DegradationState(level = start), reduceAndPowerSave)
            assertEquals(AnimationLevel.LEVEL_3, next.level)
            assertNull(next.pendingTarget)
            assertEquals(0, next.consecutiveConfirmations)
        }

        // Level 2 retest failure + powerSave -> immediate LEVEL_3.
        val retestFailAndPowerSave = MotionSignalSnapshot(
            powerSave = true,
            level2RetestFailed = true,
        )
        assertEquals(
            AnimationLevel.LEVEL_3,
            policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_2), retestFailAndPowerSave).level,
        )

        // Already at LEVEL_3 + powerSave -> holds LEVEL_3.
        assertEquals(
            AnimationLevel.LEVEL_3,
            policy.evaluate(DegradationState(level = AnimationLevel.LEVEL_3), MotionSignalSnapshot(powerSave = true)).level,
        )

        // Audio underrun + powerSave -> immediate LEVEL_2 from LEVEL_0.
        assertEquals(
            AnimationLevel.LEVEL_2,
            policy.evaluate(
                DegradationState(level = AnimationLevel.LEVEL_0),
                MotionSignalSnapshot(powerSave = true, audioUnderrunDetected = true),
            ).level,
        )
    }

    @Test
    fun connectorCountsTwoEqualConsecutiveWindowsTwice() {
        val source = ManualFrameBudgetSource()
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        controller.start()
        try {
            val gpuBreach = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)

            val first = source.emitWindow(gpuBreach)
            assertEquals(1L, first.windowId)
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertEquals(AnimationLevel.LEVEL_1, controller.state.value.pendingTarget)
            assertEquals(1, controller.state.value.consecutiveConfirmations)

            // Identical snapshot in a second independent sampling window must NOT be conflated.
            val second = source.emitWindow(gpuBreach)
            assertEquals(2L, second.windowId)
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
            assertNull(controller.state.value.pendingTarget)
            assertEquals(0, controller.state.value.consecutiveConfirmations)
        } finally {
            controller.close()
        }
    }

    @Test
    fun connectorCountsSingleWindowOnlyOnceAcrossRepeatedReadsAndResubscribe() {
        val source = ManualFrameBudgetSource()
        val tracker = DegradationTracker(policy = DegradationPolicy(debounceWindowCount = 2))
        val controller = MotionDegradationController(source = source, tracker = tracker)
        controller.start()
        try {
            val singleWindow = source.emitWindow(MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true))
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertEquals(1, controller.state.value.consecutiveConfirmations)

            // Repeatedly reading latestWindow and feeding the same window again must NOT count twice.
            repeat(3) {
                val reread = source.latestWindow!!
                assertEquals(singleWindow.windowId, reread.windowId)
                tracker.onWindow(reread)
            }
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertEquals(1, controller.state.value.consecutiveConfirmations)

            // Stopping and restarting replays latestWindow with the same windowId -> still counted once.
            controller.stop()
            controller.start()
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertEquals(1, controller.state.value.consecutiveConfirmations)
        } finally {
            controller.close()
        }
    }

    @Test
    fun connectorCleanWindowInterruptsPendingConfirmation() {
        val source = ManualFrameBudgetSource()
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        controller.start()
        try {
            val gpuBreach = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)
            val clean = MotionSignalSnapshot()

            source.emitWindow(gpuBreach)
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertEquals(1, controller.state.value.consecutiveConfirmations)

            // Intervening clean window clears pending target and count.
            source.emitWindow(clean)
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertNull(controller.state.value.pendingTarget)
            assertEquals(0, controller.state.value.consecutiveConfirmations)

            // Next breach starts fresh at 1, does not degrade yet.
            source.emitWindow(gpuBreach)
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertEquals(1, controller.state.value.consecutiveConfirmations)

            // Second consecutive breach confirms LEVEL_1.
            source.emitWindow(gpuBreach)
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
        } finally {
            controller.close()
        }
    }

    @Test
    fun connectorReduceMotionImmediatelyForcesLevel3LiveAndOnInitialReplay() {
        // Live emission while subscribed.
        val liveSource = ManualFrameBudgetSource()
        val liveController = MotionDegradationController(source = liveSource)
        liveController.start()
        try {
            assertEquals(AnimationLevel.LEVEL_0, liveController.currentLevel)
            liveSource.emitWindow(MotionSignalSnapshot(reduceMotionEnabled = true))
            assertEquals(AnimationLevel.LEVEL_3, liveController.currentLevel)
        } finally {
            liveController.close()
        }

        // Pre-emitted window before subscription starts -> immediately lands on LEVEL_3 on start().
        val preloadedSource = ManualFrameBudgetSource(
            initial = MotionSignalSnapshot(reduceMotionEnabled = true),
        )
        val preloadedController = MotionDegradationController(source = preloadedSource)
        assertEquals(AnimationLevel.LEVEL_0, preloadedController.currentLevel)
        preloadedController.start()
        try {
            assertEquals(AnimationLevel.LEVEL_3, preloadedController.currentLevel)
        } finally {
            preloadedController.close()
        }
    }

    @Test
    fun connectorHoldsDegradedLevelAfterRecoveryAndRetestResetIgnoresStaleWindow() {
        val source = ManualFrameBudgetSource()
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        controller.start()
        try {
            val powerSave = MotionSignalSnapshot(powerSave = true)
            source.emitWindow(powerSave)
            source.emitWindow(powerSave)
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)

            // Recovering clean windows never auto-upgrade.
            repeat(5) {
                source.emitWindow(MotionSignalSnapshot())
                assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
            }

            // Degrade again with a fresh breach window, then explicitly reset for retest.
            source.emitWindow(MotionSignalSnapshot(reduceMotionEnabled = true))
            assertEquals(AnimationLevel.LEVEL_3, controller.currentLevel)

            controller.resetForRetest()
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)

            // Resubscribing must NOT re-apply the stale pre-reset reduceMotion window.
            controller.stop()
            controller.start()
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)

            // Fresh post-reset windows work normally.
            source.emitWindow(powerSave)
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)
            assertEquals(1, controller.state.value.consecutiveConfirmations)
            source.emitWindow(powerSave)
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
        } finally {
            controller.close()
        }
    }

    @Test
    fun connectorReentrantEmitDuringReduceMotionDeliversInOrderAndKeepsLevel3() {
        val source = ManualFrameBudgetSource()
        val deliveryTrace = mutableListOf<String>()
        var reentrantEmitted: MotionSampleWindow? = null

        val listenerA = source.observeWindows { window ->
            deliveryTrace.add("A:${window.windowId}")
            if (window.windowId == 1L) {
                reentrantEmitted = source.emitWindow(MotionSignalSnapshot())
            }
        }
        val controller = MotionDegradationController(source = source)
        controller.start()
        val listenerB = source.observeWindows { window ->
            deliveryTrace.add("B:${window.windowId}")
        }
        try {
            assertEquals(AnimationLevel.LEVEL_0, controller.currentLevel)

            val first = source.emitWindow(MotionSignalSnapshot(reduceMotionEnabled = true))
            assertEquals(1L, first.windowId)
            assertEquals(2L, reentrantEmitted?.windowId)

            // Window 1 must finish notifying all listeners before window 2 starts dispatching.
            assertEquals(listOf("A:1", "B:1", "A:2", "B:2"), deliveryTrace)
            assertEquals(AnimationLevel.LEVEL_3, controller.currentLevel)
            assertNull(controller.state.value.pendingTarget)
            assertEquals(0, controller.state.value.consecutiveConfirmations)

            // Subsequent clean window still holds LEVEL_3.
            val third = source.emitWindow(MotionSignalSnapshot())
            assertEquals(3L, third.windowId)
            assertEquals(AnimationLevel.LEVEL_3, controller.currentLevel)
        } finally {
            listenerB.close()
            controller.close()
            listenerA.close()
        }
    }

    @Test
    fun connectorReentrantEmitBothGpuBreachConfirmsTwiceAndDegradesToLevel1() {
        val source = ManualFrameBudgetSource()
        val gpuBreach = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)
        val deliveryTrace = mutableListOf<String>()
        var reentrantEmitted: MotionSampleWindow? = null

        val listenerA = source.observeWindows { window ->
            deliveryTrace.add("A:${window.windowId}")
            if (window.windowId == 1L) {
                reentrantEmitted = source.emitWindow(gpuBreach)
            }
        }
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        controller.start()
        val listenerB = source.observeWindows { window ->
            deliveryTrace.add("B:${window.windowId}")
        }
        try {
            val first = source.emitWindow(gpuBreach)
            assertEquals(1L, first.windowId)
            assertEquals(2L, reentrantEmitted?.windowId)

            assertEquals(listOf("A:1", "B:1", "A:2", "B:2"), deliveryTrace)
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
            assertNull(controller.state.value.pendingTarget)
            assertEquals(0, controller.state.value.consecutiveConfirmations)
        } finally {
            listenerB.close()
            controller.close()
            listenerA.close()
        }
    }

    @Test
    fun connectorInitialReplayInterleavedWithReentrantEmitPreservesOrderAndCount() {
        // Case 1: During replay of ID 1 (GPU breach), listener A starts controller and then
        // reentrantly emits ID 2 (GPU breach). Controller must receive ID 1 then ID 2 and reach L1.
        val gpuBreach = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)
        val gpuSource = ManualFrameBudgetSource(initial = gpuBreach)
        val gpuController = MotionDegradationController(
            source = gpuSource,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        val gpuTrace = mutableListOf<String>()
        var gpuObserver: AutoCloseable? = null

        val gpuListenerA = gpuSource.observeWindows { window ->
            gpuTrace.add("A:${window.windowId}")
            if (window.windowId == 1L) {
                gpuController.start()
                gpuObserver = gpuSource.observeWindows { observed ->
                    gpuTrace.add("O:${observed.windowId}")
                }
                gpuSource.emitWindow(gpuBreach)
            }
        }
        try {
            assertEquals(listOf("A:1", "O:1", "A:2", "O:2"), gpuTrace)
            assertEquals(AnimationLevel.LEVEL_1, gpuController.currentLevel)
            assertNull(gpuController.state.value.pendingTarget)
            assertEquals(0, gpuController.state.value.consecutiveConfirmations)
        } finally {
            gpuObserver?.close()
            gpuController.close()
            gpuListenerA.close()
        }

        // Case 2: During replay of ID 1 (reduceMotion), listener A starts controller and then
        // reentrantly emits ID 2 (clean). Controller must still receive ID 1 before ID 2 -> L3.
        val reduceSource = ManualFrameBudgetSource(
            initial = MotionSignalSnapshot(reduceMotionEnabled = true),
        )
        val reduceController = MotionDegradationController(source = reduceSource)
        val reduceTrace = mutableListOf<String>()
        var reduceObserver: AutoCloseable? = null

        val reduceListenerA = reduceSource.observeWindows { window ->
            reduceTrace.add("A:${window.windowId}")
            if (window.windowId == 1L) {
                reduceController.start()
                reduceObserver = reduceSource.observeWindows { observed ->
                    reduceTrace.add("O:${observed.windowId}")
                }
                reduceSource.emitWindow(MotionSignalSnapshot())
            }
        }
        try {
            assertEquals(listOf("A:1", "O:1", "A:2", "O:2"), reduceTrace)
            assertEquals(AnimationLevel.LEVEL_3, reduceController.currentLevel)
        } finally {
            reduceObserver?.close()
            reduceController.close()
            reduceListenerA.close()
        }

        // Case 3: During replay of ID 1 (GPU breach), listener A emits ID 2 BEFORE controller
        // subscribes. Controller replays latestWindow (ID 2) once with count = 1 (never receives
        // stale ID 1 after ID 2), then ID 3 confirms degradation to L1.
        val lateSubSource = ManualFrameBudgetSource(initial = gpuBreach)
        val lateSubController = MotionDegradationController(
            source = lateSubSource,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        val lateObservedIds = mutableListOf<Long>()
        var lateObserver: AutoCloseable? = null

        val lateListenerA = lateSubSource.observeWindows { window ->
            if (window.windowId == 1L) {
                lateSubSource.emitWindow(gpuBreach)
                lateSubController.start()
                lateObserver = lateSubSource.observeWindows { observed ->
                    lateObservedIds.add(observed.windowId)
                }
            }
        }
        try {
            assertEquals(listOf(2L), lateObservedIds)
            assertEquals(AnimationLevel.LEVEL_0, lateSubController.currentLevel)
            assertEquals(1, lateSubController.state.value.consecutiveConfirmations)

            lateSubSource.emitWindow(gpuBreach)
            assertEquals(listOf(2L, 3L), lateObservedIds)
            assertEquals(AnimationLevel.LEVEL_1, lateSubController.currentLevel)
        } finally {
            lateObserver?.close()
            lateSubController.close()
            lateListenerA.close()
        }
    }
}
