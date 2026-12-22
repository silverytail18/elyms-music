package my.elyms.music.ui.player.motion

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Four-tier motion degradation levels aligned with SYNTHESIS §5.
 *
 * - [LEVEL_0]: Baseline tier (dynamic palette flow background, cover rotation while playing,
 *   340 ms expand / 260 ms collapse container transition with spring-like feel; AGSL shader
 *   implementation itself is deferred to E6).
 * - [LEVEL_1]: Static two-color radial gradient (`drawWithCache`), transition kept without spring.
 * - [LEVEL_2]: Static cover image (`CoverSlot`) + semantic scrim, shared/container transition off.
 * - [LEVEL_3]: Solid semantic surface background + 120 ms short fade-in.
 */
enum class AnimationLevel {
    LEVEL_0,
    LEVEL_1,
    LEVEL_2,
    LEVEL_3,
}

/**
 * Immutable snapshot of runtime performance and accessibility signals fed into [DegradationPolicy].
 *
 * Pure Kotlin value object with no Android runtime dependency.
 */
data class MotionSignalSnapshot(
    val overBudgetFrameRatio: Float = 0f,
    val gpuFrameTimeP95OverBudget: Boolean = false,
    val consecutiveOverBudgetFrames: Int = 0,
    val thermalRiseOverThreshold: Boolean = false,
    val audioUnderrunDetected: Boolean = false,
    val reduceMotionEnabled: Boolean = false,
    val level2RetestFailed: Boolean = false,
) {
    /**
     * Returns true when any §5 Level 0 -> Level 1 frame-budget breach condition holds:
     * - over-budget frame ratio >= 1% (`0.01f`),
     * - GPU frame time P95 over budget, or
     * - at least 3 consecutive over-budget frames.
     */
    fun isFrameBudgetBreached(): Boolean =
        overBudgetFrameRatio >= DegradationPolicy.OVER_BUDGET_RATIO_THRESHOLD ||
            gpuFrameTimeP95OverBudget ||
            consecutiveOverBudgetFrames >= DegradationPolicy.CONSECUTIVE_OVER_BUDGET_THRESHOLD
}

/**
 * Abstraction supplying [MotionSignalSnapshot] updates to the degradation controller.
 *
 * Real frame-metric collection is deferred to E6; E5 injects manual/fake implementations.
 */
interface FrameBudgetSource {
    val signals: StateFlow<MotionSignalSnapshot>
}

/**
 * Manual / test implementation of [FrameBudgetSource] for E5 verification and JVM unit tests.
 */
class ManualFrameBudgetSource(
    initial: MotionSignalSnapshot = MotionSignalSnapshot(),
) : FrameBudgetSource {
    private val _signals = MutableStateFlow(initial)
    override val signals: StateFlow<MotionSignalSnapshot> = _signals.asStateFlow()

    fun emit(snapshot: MotionSignalSnapshot) {
        _signals.value = snapshot
    }

    fun update(transform: (MotionSignalSnapshot) -> MotionSignalSnapshot) {
        _signals.update(transform)
    }
}

/**
 * Immutable state carried across [DegradationPolicy.evaluate] calls for hysteresis/debounce.
 */
data class DegradationState(
    val level: AnimationLevel = AnimationLevel.LEVEL_0,
    val pendingTarget: AnimationLevel? = null,
    val consecutiveConfirmations: Int = 0,
)

/**
 * Pure Kotlin four-tier degradation policy implementing SYNTHESIS §5 triggers and hysteresis.
 *
 * Rules:
 * 1. **Monotone degradation (no auto-upgrade)**: Per SYNTHESIS §5 ("降级后必须复测"), once the
 *    level degrades, recovering signals never automatically promote back to a higher tier.
 *    Returning to [AnimationLevel.LEVEL_0] requires an explicit retest reset outside this function.
 * 2. **Immediate hard gates (zero debounce)**:
 *    - `reduceMotionEnabled == true` -> immediate [AnimationLevel.LEVEL_3] from any level.
 *    - `level2RetestFailed == true` -> immediate [AnimationLevel.LEVEL_3] from any level.
 *    - `audioUnderrunDetected == true` -> immediate downgrade to at least [AnimationLevel.LEVEL_2]
 *      (§5 requires zero audio underruns).
 * 3. **Debounced performance signals (hysteresis)**:
 *    - Frame-budget breaches (`overBudgetFrameRatio >= 0.01f`, `gpuFrameTimeP95OverBudget`,
 *      `consecutiveOverBudgetFrames >= 3`) and `thermalRiseOverThreshold` require
 *      [debounceWindowCount] (default `2`) consecutive confirming samples before switching levels.
 *    - Any intervening clean sample resets `consecutiveConfirmations` to `0`, preventing
 *      single-frame or single-window jitter from causing false downgrades.
 *    - Frame-budget breaches degrade at most one tier per confirmed window (`L0 -> L1`, then
 *      reset confirmation counter before evaluating `L1 -> L2`), preventing a single burst from
 *      cascading straight from `L0` to `L2`.
 */
class DegradationPolicy(
    val debounceWindowCount: Int = DEFAULT_DEBOUNCE_WINDOWS,
) {
    init {
        require(debounceWindowCount >= 1) {
            "debounceWindowCount must be >= 1, was $debounceWindowCount"
        }
    }

    fun evaluate(
        state: DegradationState,
        signal: MotionSignalSnapshot,
    ): DegradationState {
        // Hard gate 1: system "reduce motion" or failed Level 2 retest -> immediate LEVEL_3.
        if (signal.reduceMotionEnabled || signal.level2RetestFailed) {
            return DegradationState(
                level = AnimationLevel.LEVEL_3,
                pendingTarget = null,
                consecutiveConfirmations = 0,
            )
        }

        // Already at the lowest tier; never auto-upgrade.
        if (state.level == AnimationLevel.LEVEL_3) {
            return state.copy(
                pendingTarget = null,
                consecutiveConfirmations = 0,
            )
        }

        // Hard gate 2: audio underrun -> immediate downgrade to LEVEL_2 (if currently above L2).
        if (signal.audioUnderrunDetected && state.level < AnimationLevel.LEVEL_2) {
            return DegradationState(
                level = AnimationLevel.LEVEL_2,
                pendingTarget = null,
                consecutiveConfirmations = 0,
            )
        }

        val candidateTarget = computeDebouncedTarget(state.level, signal)
        if (candidateTarget == null || candidateTarget <= state.level) {
            // Signal is clean (or does not warrant further degradation): clear pending hysteresis.
            return state.copy(
                pendingTarget = null,
                consecutiveConfirmations = 0,
            )
        }

        val nextConfirmations = if (state.pendingTarget == candidateTarget) {
            state.consecutiveConfirmations + 1
        } else {
            1
        }

        return if (nextConfirmations >= debounceWindowCount) {
            DegradationState(
                level = candidateTarget,
                pendingTarget = null,
                consecutiveConfirmations = 0,
            )
        } else {
            state.copy(
                pendingTarget = candidateTarget,
                consecutiveConfirmations = nextConfirmations,
            )
        }
    }

    private fun computeDebouncedTarget(
        current: AnimationLevel,
        signal: MotionSignalSnapshot,
    ): AnimationLevel? = when (current) {
        AnimationLevel.LEVEL_0 -> when {
            signal.thermalRiseOverThreshold -> AnimationLevel.LEVEL_2
            signal.isFrameBudgetBreached() -> AnimationLevel.LEVEL_1
            else -> null
        }

        AnimationLevel.LEVEL_1 -> when {
            signal.thermalRiseOverThreshold || signal.isFrameBudgetBreached() -> AnimationLevel.LEVEL_2
            else -> null
        }

        AnimationLevel.LEVEL_2,
        AnimationLevel.LEVEL_3,
        -> null
    }

    companion object {
        const val OVER_BUDGET_RATIO_THRESHOLD: Float = 0.01f
        const val CONSECUTIVE_OVER_BUDGET_THRESHOLD: Int = 3
        const val DEFAULT_DEBOUNCE_WINDOWS: Int = 2
    }
}

/**
 * Stateful convenience holder pairing [DegradationPolicy] with a [StateFlow] of [DegradationState].
 *
 * Pure Kotlin; safe to drive from JVM tests or Compose without touching Android runtime APIs.
 */
class DegradationTracker(
    private val policy: DegradationPolicy = DegradationPolicy(),
    initialLevel: AnimationLevel = AnimationLevel.LEVEL_0,
) {
    private val _state = MutableStateFlow(DegradationState(level = initialLevel))
    val state: StateFlow<DegradationState> = _state.asStateFlow()

    val currentLevel: AnimationLevel
        get() = _state.value.level

    fun onSignal(signal: MotionSignalSnapshot): AnimationLevel {
        val next = policy.evaluate(_state.value, signal)
        _state.value = next
        return next.level
    }

    /**
     * Explicit reset for controlled retest sessions only; normal runtime never auto-upgrades.
     */
    fun resetForRetest(level: AnimationLevel = AnimationLevel.LEVEL_0) {
        _state.value = DegradationState(level = level)
    }
}
