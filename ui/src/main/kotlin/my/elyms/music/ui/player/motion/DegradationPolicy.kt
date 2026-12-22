package my.elyms.music.ui.player.motion

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Four-tier motion degradation levels aligned with SYNTHESIS §5.
 *
 * - [LEVEL_0]: Baseline tier (dynamic palette flow background, cover rotation while playing,
 *   340 ms expand / 260 ms collapse shared container transition with spring bounds feel; AGSL
 *   shader implementation itself is deferred to E6).
 * - [LEVEL_1]: Static two-color radial gradient (`drawWithCache`), shared transition kept without spring.
 * - [LEVEL_2]: Static cover image (`CoverSlot`) + semantic scrim, shared/container transition and
 *   size interpolation completely disabled (0 ms immediate switch).
 * - [LEVEL_3]: Solid semantic surface background + 120 ms opacity-only fade (no size/offset motion).
 */
enum class AnimationLevel {
    LEVEL_0,
    LEVEL_1,
    LEVEL_2,
    LEVEL_3,
}

/**
 * Immutable snapshot of runtime performance, power, and accessibility signals fed into
 * [DegradationPolicy].
 *
 * Pure Kotlin value object with no Android runtime dependency.
 *
 * Power-save mapping (coordinator decision):
 * - [powerSave] alone -> target [AnimationLevel.LEVEL_1] (does not push L1 further to L2).
 * - [powerSave] combined with any frame-budget breach ([isFrameBudgetBreached]) or
 *   [thermalRiseOverThreshold] -> target [AnimationLevel.LEVEL_2].
 * - Priority is strictly below [reduceMotionEnabled] and [level2RetestFailed], which still force
 *   or hold [AnimationLevel.LEVEL_3] immediately.
 */
data class MotionSignalSnapshot(
    val overBudgetFrameRatio: Float = 0f,
    val gpuFrameTimeP95OverBudget: Boolean = false,
    val consecutiveOverBudgetFrames: Int = 0,
    val thermalRiseOverThreshold: Boolean = false,
    val audioUnderrunDetected: Boolean = false,
    val reduceMotionEnabled: Boolean = false,
    val level2RetestFailed: Boolean = false,
    val powerSave: Boolean = false,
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
 * Discrete sampling window event emitted by a [FrameBudgetSource].
 *
 * Each independent sampling window receives a monotonically increasing [windowId] assigned by the
 * source, ensuring two consecutive windows with equal [MotionSignalSnapshot] payloads are never
 * conflated while repeated reads or re-deliveries of the same [windowId] are counted at most once.
 */
data class MotionSampleWindow(
    val windowId: Long,
    val snapshot: MotionSignalSnapshot,
)

/**
 * Callback-based window event source supplying discrete [MotionSampleWindow] samples to the UI
 * degradation connector.
 *
 * Serial delivery contract:
 * 1. **Delivery ordering**: Sampling windows are enqueued in strictly increasing
 *    [MotionSampleWindow.windowId] order. The currently dispatching window finishes notifying all
 *    of its active listeners before the next queued window starts dispatching, so no listener
 *    observes a smaller `windowId` after a larger one.
 * 2. **Reentrancy semantics**: Emitting a new window (or subscribing) reentrantly from inside a
 *    listener callback only appends the new delivery to the FIFO queue without nested dispatch;
 *    the outer dispatch loop drains queued deliveries sequentially once the current window
 *    completes.
 * 3. **Replay interleaving semantics**: Initial replay of [latestWindow] during [observeWindows]
 *    is enqueued into the same serial FIFO queue at the point of subscription, ordered by
 *    `windowId` alongside live emissions so interleaved replay and new windows never arrive out
 *    of order or get dropped.
 * 4. **Exception isolation & observability**: When a listener callback throws a recoverable
 *    [Exception] (on either live delivery or initial replay), implementations must isolate that
 *    failure per listener so it neither blocks delivery of the current window to remaining active
 *    listeners nor stalls subsequent queued windows, nor alters `windowId` ordering/monotonicity.
 *    Failures must not be silently swallowed without an observable exit, and default behavior must
 *    not throw into the UI lifecycle. See `docs/t14-motion-window-exception.md`.
 *
 * Real platform frame-metric collection (GPU P95 / thermal rise / audio underrun sampling) is
 * deferred to E6; E5 delivers this injectable UI-layer connection point and
 * [ManualFrameBudgetSource].
 */
interface FrameBudgetSource {
    /**
     * Most recently emitted sampling window, or `null` before any window has been emitted.
     * Re-reading this property never creates a new window because [MotionSampleWindow.windowId]
     * remains unchanged.
     */
    val latestWindow: MotionSampleWindow?

    /**
     * Registers [listener] to receive every discrete sampling window event in serial `windowId`
     * order. If a window has already been emitted ([latestWindow] != null), implementations replay
     * that latest window once through the same serial queue before any window emitted after
     * subscription; downstream consumers deduplicate by [MotionSampleWindow.windowId] so no window
     * is counted twice.
     */
    fun observeWindows(listener: (MotionSampleWindow) -> Unit): AutoCloseable
}

/**
 * Manual / test implementation of [FrameBudgetSource] for E5 UI wiring and JVM unit tests.
 *
 * Implements the [FrameBudgetSource] serial delivery contract via an internal FIFO queue drained
 * by a single non-reentrant dispatcher (callbacks are never invoked while holding the internal
 * state lock):
 * - **Delivery ordering**: Every [emitWindow] assigns a fresh monotonically increasing
 *   [MotionSampleWindow.windowId], enqueues one broadcast delivery, and finishes notifying all
 *   listeners captured for that window before the next queued window begins dispatching.
 * - **Reentrancy semantics**: Calling [emitWindow] or [observeWindows] from inside a listener
 *   callback only enqueues the delivery and returns immediately without nested dispatch; the outer
 *   drain loop dispatches it after the current window completes.
 * - **Replay interleaving semantics**: [observeWindows] enqueues initial replay of [latestWindow]
 *   into the same FIFO queue under the state lock, guaranteeing strictly monotonic `windowId`
 *   delivery when replay interleaves with reentrant or concurrent emissions.
 * - **Exception isolation & observability** (see `docs/t14-motion-window-exception.md`):
 *   - Every listener invocation (both live and replay) is isolated in its own `try/catch(Exception)`:
 *     a failing listener never prevents the current window from reaching remaining active listeners,
 *     never stalls the serial FIFO queue, never alters `windowId` ordering, and is not
 *     automatically unsubscribed (it continues receiving subsequent windows unless explicitly
 *     closed). Default [onListenerError] is a no-op so listener exceptions never propagate into
 *     the UI lifecycle.
 *   - Exceptions are never silently swallowed: each isolated listener [Exception] atomically
 *     increments [listenerErrorCount] by 1 (before notifying [onListenerError]) and invokes
 *     [onListenerError] outside the internal state lock with the failing [MotionSampleWindow] and
 *     [Throwable].
 *   - If [onListenerError] itself throws an [Exception], that secondary exception is isolated,
 *     increments [errorCallbackFailureCount] by 1 (without incrementing [listenerErrorCount] again
 *     and without recursively re-invoking [onListenerError]), and queue dispatch continues.
 *   - Self/peer unsubscription combined with an exception: any `AutoCloseable.close()` executed
 *     before the exception takes effect immediately (closing self stops future deliveries to self;
 *     closing a peer skips that peer for the current and future windows); remaining active
 *     listeners and queued deliveries still complete.
 *   - Reentrant [emitWindow] / [observeWindows] combined with an exception: any delivery enqueued
 *     before the exception remains in the FIFO queue and is drained immediately after the current
 *     window finishes notifying its remaining active listeners.
 *   - Non-[Exception] JVM [Error]s (e.g., `OutOfMemoryError`, `AssertionError`) are not swallowed;
 *     the dispatcher releases its `isDispatching` flag in `finally` before propagating the [Error].
 */
class ManualFrameBudgetSource(
    initial: MotionSignalSnapshot? = null,
    private val onListenerError: (window: MotionSampleWindow, error: Throwable) -> Unit = { _, _ -> },
) : FrameBudgetSource {
    private class Subscription(
        val listener: (MotionSampleWindow) -> Unit,
        var active: Boolean = true,
    )

    private data class PendingDelivery(
        val window: MotionSampleWindow,
        val recipients: List<Subscription>,
    )

    private val lock = Any()
    private var nextWindowId: Long = 0L
    private var _latestWindow: MotionSampleWindow? = null
    private val subscriptions = LinkedHashSet<Subscription>()
    private val pendingDeliveries = ArrayDeque<PendingDelivery>()
    private var isDispatching: Boolean = false
    private val _listenerErrorCount = AtomicLong(0L)
    private val _errorCallbackFailureCount = AtomicLong(0L)

    /**
     * Total number of isolated [Exception]s thrown by listener callbacks across both live
     * emissions and initial replays. Incremented once per failing listener invocation before
     * [onListenerError] is called.
     */
    val listenerErrorCount: Long
        get() = _listenerErrorCount.get()

    /**
     * Total number of isolated [Exception]s thrown by [onListenerError] itself. Never triggers
     * recursive [onListenerError] invocation and never increments [listenerErrorCount].
     */
    val errorCallbackFailureCount: Long
        get() = _errorCallbackFailureCount.get()

    init {
        if (initial != null) {
            nextWindowId = 1L
            _latestWindow = MotionSampleWindow(windowId = 1L, snapshot = initial)
        }
    }

    override val latestWindow: MotionSampleWindow?
        get() = synchronized(lock) { _latestWindow }

    override fun observeWindows(listener: (MotionSampleWindow) -> Unit): AutoCloseable {
        val subscription = Subscription(listener)
        val shouldDrain: Boolean
        synchronized(lock) {
            subscriptions.add(subscription)
            val currentLatest = _latestWindow
            if (currentLatest != null) {
                pendingDeliveries.addLast(
                    PendingDelivery(
                        window = currentLatest,
                        recipients = listOf(subscription),
                    ),
                )
                shouldDrain = !isDispatching
                if (shouldDrain) {
                    isDispatching = true
                }
            } else {
                shouldDrain = false
            }
        }
        if (shouldDrain) {
            drainQueue()
        }
        return AutoCloseable {
            synchronized(lock) {
                subscription.active = false
                subscriptions.remove(subscription)
            }
        }
    }

    /**
     * Emits one new discrete sampling window. Consecutive calls with identical [snapshot] values
     * still produce distinct [MotionSampleWindow.windowId] events.
     *
     * When called reentrantly from a listener callback (or concurrently while another window is
     * dispatching), the new window is enqueued in `windowId` order and returned immediately; it is
     * dispatched after the current window finishes notifying all of its listeners.
     */
    fun emitWindow(snapshot: MotionSignalSnapshot): MotionSampleWindow {
        val window: MotionSampleWindow
        val shouldDrain: Boolean
        synchronized(lock) {
            nextWindowId += 1L
            window = MotionSampleWindow(windowId = nextWindowId, snapshot = snapshot)
            _latestWindow = window
            val recipients = subscriptions.toList()
            if (recipients.isNotEmpty()) {
                pendingDeliveries.addLast(
                    PendingDelivery(
                        window = window,
                        recipients = recipients,
                    ),
                )
                shouldDrain = !isDispatching
                if (shouldDrain) {
                    isDispatching = true
                }
            } else {
                shouldDrain = false
            }
        }
        if (shouldDrain) {
            drainQueue()
        }
        return window
    }

    private fun drainQueue() {
        var completedNormally = false
        try {
            while (true) {
                val delivery = synchronized(lock) {
                    val next = pendingDeliveries.removeFirstOrNull()
                    if (next == null) {
                        isDispatching = false
                        completedNormally = true
                        return
                    }
                    next
                }
                for (subscription in delivery.recipients) {
                    val isActive = synchronized(lock) { subscription.active }
                    if (isActive) {
                        try {
                            subscription.listener(delivery.window)
                        } catch (e: Exception) {
                            handleListenerException(delivery.window, e)
                        }
                    }
                }
            }
        } finally {
            if (!completedNormally) {
                synchronized(lock) {
                    isDispatching = false
                }
            }
        }
    }

    private fun handleListenerException(
        window: MotionSampleWindow,
        exception: Exception,
    ) {
        _listenerErrorCount.incrementAndGet()
        try {
            onListenerError(window, exception)
        } catch (_: Exception) {
            _errorCallbackFailureCount.incrementAndGet()
        }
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
 * 3. **Debounced performance & power signals (hysteresis)**:
 *    - Frame-budget breaches (`overBudgetFrameRatio >= 0.01f`, `gpuFrameTimeP95OverBudget`,
 *      `consecutiveOverBudgetFrames >= 3`), `thermalRiseOverThreshold`, and `powerSave` require
 *      [debounceWindowCount] (default `2`) consecutive confirming windows before switching levels.
 *    - Power-save mapping:
 *      - `powerSave` alone -> target [AnimationLevel.LEVEL_1] (at L1 it does not degrade further).
 *      - `powerSave` combined with any frame-budget breach or `thermalRiseOverThreshold` ->
 *        target [AnimationLevel.LEVEL_2].
 *      - Strictly lower priority than `reduceMotionEnabled` / `level2RetestFailed` (L3 hard gates).
 *    - Any intervening clean window resets `consecutiveConfirmations` to `0`, preventing
 *      single-frame or single-window jitter from causing false downgrades.
 *    - Frame-budget breaches alone degrade at most one tier per confirmed window (`L0 -> L1`, then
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
        // Takes priority over audio underrun, thermal rise, frame breaches, and powerSave.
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
    ): AnimationLevel? {
        val frameBreached = signal.isFrameBudgetBreached()
        return when (current) {
            AnimationLevel.LEVEL_0 -> when {
                // Thermal rise, or powerSave paired with frame-budget breach/thermal rise -> L2.
                signal.thermalRiseOverThreshold -> AnimationLevel.LEVEL_2
                signal.powerSave && frameBreached -> AnimationLevel.LEVEL_2
                // powerSave alone or frame-budget breach alone -> L1.
                signal.powerSave || frameBreached -> AnimationLevel.LEVEL_1
                else -> null
            }

            AnimationLevel.LEVEL_1 -> when {
                // Frame-budget breach or thermal rise (with or without powerSave) -> L2.
                // powerSave alone targets L1, which is already met at L1.
                signal.thermalRiseOverThreshold || frameBreached -> AnimationLevel.LEVEL_2
                else -> null
            }

            AnimationLevel.LEVEL_2,
            AnimationLevel.LEVEL_3,
            -> null
        }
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
    private val lock = Any()
    private val _state = MutableStateFlow(DegradationState(level = initialLevel))
    val state: StateFlow<DegradationState> = _state.asStateFlow()

    private var lastProcessedWindowId: Long? = null

    val currentLevel: AnimationLevel
        get() = _state.value.level

    fun onSignal(signal: MotionSignalSnapshot): AnimationLevel = synchronized(lock) {
        val next = policy.evaluate(_state.value, signal)
        _state.value = next
        next.level
    }

    /**
     * Evaluates one discrete [MotionSampleWindow] at most once.
     *
     * Any duplicate delivery or re-read carrying a [MotionSampleWindow.windowId] less than or
     * equal to the last processed window id is ignored without altering pending confirmations.
     */
    fun onWindow(window: MotionSampleWindow): AnimationLevel = synchronized(lock) {
        val lastId = lastProcessedWindowId
        if (lastId != null && window.windowId <= lastId) {
            return _state.value.level
        }
        lastProcessedWindowId = window.windowId
        val next = policy.evaluate(_state.value, window.snapshot)
        _state.value = next
        next.level
    }

    /**
     * Explicit reset for controlled retest sessions only; normal runtime never auto-upgrades.
     *
     * Preserves [lastProcessedWindowId] so stale windows emitted prior to the reset are not
     * re-counted if the source replays [FrameBudgetSource.latestWindow] on resubscription.
     */
    fun resetForRetest(level: AnimationLevel = AnimationLevel.LEVEL_0) {
        synchronized(lock) {
            _state.value = DegradationState(level = level)
        }
    }
}

/**
 * Injectable UI-layer connector bridging a [FrameBudgetSource] to a [DegradationTracker] and
 * exposing [state] / [currentLevel] to Compose containers and screens.
 *
 * Guarantees:
 * - Each independent sampling window from [FrameBudgetSource.observeWindows] is evaluated exactly
 *   once (equal consecutive windows count twice; repeated reads or resubscriptions of the same
 *   window count once; clean windows interrupt pending confirmations).
 * - Never invokes playback commands or auto-upgrades after degradation.
 */
class MotionDegradationController(
    private val source: FrameBudgetSource,
    private val tracker: DegradationTracker = DegradationTracker(),
) : AutoCloseable {
    constructor(
        source: FrameBudgetSource,
        policy: DegradationPolicy,
        initialLevel: AnimationLevel = AnimationLevel.LEVEL_0,
    ) : this(
        source = source,
        tracker = DegradationTracker(policy = policy, initialLevel = initialLevel),
    )

    private val lock = Any()
    private var subscription: AutoCloseable? = null

    val state: StateFlow<DegradationState>
        get() = tracker.state

    val currentLevel: AnimationLevel
        get() = tracker.currentLevel

    /**
     * Subscribes to [FrameBudgetSource.observeWindows] and feeds each window into [tracker].
     * Idempotent when already started.
     */
    fun start() {
        synchronized(lock) {
            if (subscription != null) return
            subscription = source.observeWindows { window ->
                tracker.onWindow(window)
            }
        }
    }

    /**
     * Unsubscribes from [FrameBudgetSource]. Safe to call multiple times.
     */
    fun stop() {
        val handle = synchronized(lock) {
            val existing = subscription
            subscription = null
            existing
        }
        handle?.close()
    }

    /**
     * Explicit retest reset delegating to [DegradationTracker.resetForRetest].
     */
    fun resetForRetest(level: AnimationLevel = AnimationLevel.LEVEL_0) {
        tracker.resetForRetest(level)
    }

    override fun close() {
        stop()
    }
}
