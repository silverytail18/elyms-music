package my.elyms.music.ui.history

import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryPort
import my.elyms.music.domain.HistorySnapshot

/**
 * Pure Kotlin presentation controller for the local playback history page.
 *
 * Guarantees aligned with `docs/t18-history-contract.md`:
 * - Blocking [HistoryPort] calls ([HistoryPort.observe], [HistoryPort.clear], [HistoryPort.snapshot])
 *   run on [ioDispatcher].
 * - Observer callbacks stay non-blocking and re-verify [AccountScope] before committing UI state.
 * - Switching [AccountScope] or closing the controller immediately releases the prior subscription
 *   and discards stale frames, including cancellation during subscription establishment.
 * - Clearing history requires explicit two-step confirmation ([requestClear] -> [confirmClear]);
 *   unconfirmed or cancelled flows never invoke [HistoryPort.clear].
 * - Clear completion and failure reload never overwrite newer ordered observer frames.
 * - Clear failure preserves/re-reads the real snapshot and shows fixed safe user copy.
 */
class HistoryUiController(
    private val historyPort: HistoryPort,
    initialScope: AccountScope,
    private val replayCommand: HistoryReplayCommand? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : AutoCloseable {

    private val stateLock = Any()
    private val subscriptionLock = Any()
    private var subscription: AutoCloseable? = null
    private var subscribedScope: AccountScope? = null
    private var lifecycleEpoch: Long = 0L
    private var observedFrameVersion: Long = 0L

    private val _state = MutableStateFlow(HistoryUiState(activeScope = initialScope))
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    /**
     * Subscribes to [HistoryPort.observe] for the current [AccountScope] on [ioDispatcher].
     * Idempotent while already subscribed to the active scope.
     */
    suspend fun start() {
        val targetScope = _state.value.activeScope
        val epoch: Long
        val previousSubscription: AutoCloseable?
        synchronized(subscriptionLock) {
            if (subscription != null && subscribedScope == targetScope) return
            previousSubscription = subscription
            subscription = null
            subscribedScope = null
            epoch = ++lifecycleEpoch
        }
        previousSubscription?.close()

        try {
            withContext(ioDispatcher) {
                val stillValid = isActive && synchronized(subscriptionLock) {
                    lifecycleEpoch == epoch && _state.value.activeScope == targetScope
                }
                if (!stillValid) return@withContext

                val handle = historyPort.observe(targetScope) { snapshot ->
                    onSnapshot(expectedScope = targetScope, expectedEpoch = epoch, snapshot = snapshot)
                }

                // Take ownership or immediately release inside the IO block so cancellation
                // before returning to the caller dispatcher can never leak the handle.
                var staleHandle: AutoCloseable? = null
                synchronized(subscriptionLock) {
                    if (!isActive || lifecycleEpoch != epoch || _state.value.activeScope != targetScope) {
                        staleHandle = handle
                    } else {
                        subscription = handle
                        subscribedScope = targetScope
                    }
                }
                staleHandle?.close()
            }
        } catch (ce: CancellationException) {
            var handleToClose: AutoCloseable? = null
            synchronized(subscriptionLock) {
                if (lifecycleEpoch == epoch) {
                    lifecycleEpoch++
                    handleToClose = subscription
                    subscription = null
                    subscribedScope = null
                }
            }
            handleToClose?.close()
            throw ce
        } catch (_: Throwable) {
            synchronized(stateLock) {
                val isEpochValid = synchronized(subscriptionLock) { lifecycleEpoch == epoch }
                val current = _state.value
                if (isEpochValid && current.activeScope == targetScope) {
                    _state.value = current.copy(
                        content = HistoryContentState.Empty(scope = targetScope),
                        feedbackMessage = SAFE_LOAD_ERROR_MESSAGE,
                    )
                }
            }
        }
    }

    /**
     * Releases any active [HistoryPort] subscription. Safe to call multiple times.
     */
    fun stop() {
        val toClose: AutoCloseable?
        synchronized(subscriptionLock) {
            lifecycleEpoch++
            toClose = subscription
            subscription = null
            subscribedScope = null
        }
        toClose?.close()
    }

    override fun close() {
        stop()
    }

    /**
     * Immediately drops previous-generation state and closes the old subscription.
     * Caller should invoke [start] to observe the new [AccountScope].
     */
    fun onScopeChanged(newScope: AccountScope) {
        synchronized(stateLock) {
            if (_state.value.activeScope == newScope) return
        }
        stop()
        synchronized(stateLock) {
            if (_state.value.activeScope == newScope) return
            observedFrameVersion++
            _state.value = HistoryUiState(activeScope = newScope)
        }
    }

    /**
     * Requests the confirmation dialog before clearing all local playback history.
     * Does not call [HistoryPort.clear].
     */
    fun requestClear(): Boolean = synchronized(stateLock) {
        val current = _state.value
        if (current.canRequestClear) {
            _state.value = current.copy(
                clearConfirmState = ClearHistoryConfirmState.AwaitingConfirmation,
                feedbackMessage = null,
            )
            true
        } else {
            false
        }
    }

    /**
     * Dismisses the confirmation dialog without calling [HistoryPort.clear].
     */
    fun cancelClear() {
        synchronized(stateLock) {
            val current = _state.value
            if (current.clearConfirmState == ClearHistoryConfirmState.AwaitingConfirmation) {
                _state.value = current.copy(clearConfirmState = ClearHistoryConfirmState.Hidden)
            }
        }
    }

    /**
     * Executes [HistoryPort.clear] on [ioDispatcher] only when currently awaiting confirmation.
     * On success, relies on ordered observer frames and only forces Empty if no observer frame
     * arrived during clear. On failure, re-reads [HistoryPort.snapshot] without overwriting newer
     * observer frames and surfaces fixed safe copy.
     */
    suspend fun confirmClear(): Boolean {
        var targetScope: AccountScope? = null
        var versionBeforeClear = 0L
        synchronized(stateLock) {
            val current = _state.value
            if (current.clearConfirmState == ClearHistoryConfirmState.AwaitingConfirmation) {
                targetScope = current.activeScope
                versionBeforeClear = observedFrameVersion
                _state.value = current.copy(
                    clearConfirmState = ClearHistoryConfirmState.Clearing,
                    feedbackMessage = null,
                )
            }
        }
        val scope = targetScope ?: return false

        val cleared = try {
            withContext(ioDispatcher) {
                historyPort.clear(scope)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }

        if (cleared) {
            synchronized(stateLock) {
                val current = _state.value
                if (current.activeScope == scope) {
                    val nextContent = if (observedFrameVersion == versionBeforeClear) {
                        HistoryContentState.Empty(scope = scope)
                    } else {
                        current.content
                    }
                    _state.value = current.copy(
                        content = nextContent,
                        clearConfirmState = ClearHistoryConfirmState.Hidden,
                        feedbackMessage = null,
                    )
                }
            }
            return true
        }

        val versionBeforeReload = synchronized(stateLock) { observedFrameVersion }
        val reloadedSnapshot = try {
            withContext(ioDispatcher) {
                historyPort.snapshot(scope)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }

        val mappedContent = reloadedSnapshot?.let { snapshot ->
            mapHistorySnapshot(
                expectedScope = scope,
                snapshot = snapshot,
                nowMs = nowMsProvider(),
                zoneId = zoneId,
            )
        }

        synchronized(stateLock) {
            val current = _state.value
            if (current.activeScope == scope) {
                val nextContent = if (observedFrameVersion == versionBeforeReload) {
                    mappedContent ?: current.content
                } else {
                    current.content
                }
                _state.value = current.copy(
                    content = nextContent,
                    clearConfirmState = ClearHistoryConfirmState.Hidden,
                    feedbackMessage = SAFE_CLEAR_ERROR_MESSAGE,
                )
            }
        }
        return false
    }

    /**
     * Replays an aggregated history song by [trackId] through [replayCommand].
     */
    fun replayTrack(trackId: Long): Boolean {
        val currentState = _state.value
        val content = currentState.content as? HistoryContentState.Content ?: return false
        val target = content.items.firstOrNull { it.trackId == trackId } ?: return false
        val command = replayCommand
        if (command == null) {
            synchronized(stateLock) {
                val current = _state.value
                if (current.activeScope == currentState.activeScope) {
                    _state.value = current.copy(feedbackMessage = SAFE_REPLAY_UNAVAILABLE_MESSAGE)
                }
            }
            return false
        }
        val accepted = try {
            command.replay(target.trackId, target.mediaId)
        } catch (_: Exception) {
            false
        }
        synchronized(stateLock) {
            val state = _state.value
            if (state.activeScope == currentState.activeScope) {
                _state.value = if (accepted) {
                    state.copy(feedbackMessage = null)
                } else {
                    state.copy(feedbackMessage = SAFE_REPLAY_ERROR_MESSAGE)
                }
            }
        }
        return accepted
    }

    fun dismissFeedback() {
        synchronized(stateLock) {
            _state.value = _state.value.copy(feedbackMessage = null)
        }
    }

    private fun onSnapshot(
        expectedScope: AccountScope,
        expectedEpoch: Long,
        snapshot: HistorySnapshot,
    ) {
        val isEpochValid = synchronized(subscriptionLock) { lifecycleEpoch == expectedEpoch }
        if (!isEpochValid) return
        if (_state.value.activeScope != expectedScope) return
        val mapped = mapHistorySnapshot(
            expectedScope = expectedScope,
            snapshot = snapshot,
            nowMs = nowMsProvider(),
            zoneId = zoneId,
        ) ?: return
        synchronized(stateLock) {
            val current = _state.value
            val stillCurrentEpoch = synchronized(subscriptionLock) { lifecycleEpoch == expectedEpoch }
            if (!stillCurrentEpoch || current.activeScope != expectedScope) return
            observedFrameVersion++
            _state.value = current.copy(
                content = mapped,
                clearConfirmState = if (mapped is HistoryContentState.Empty &&
                    current.clearConfirmState == ClearHistoryConfirmState.AwaitingConfirmation
                ) {
                    ClearHistoryConfirmState.Hidden
                } else {
                    current.clearConfirmState
                },
            )
        }
    }

    companion object {
        const val SAFE_LOAD_ERROR_MESSAGE = "播放历史加载失败，请稍后重试"
        const val SAFE_CLEAR_ERROR_MESSAGE = "清空播放历史失败，请重试"
        const val SAFE_REPLAY_ERROR_MESSAGE = "重播失败，请稍后重试"
        const val SAFE_REPLAY_UNAVAILABLE_MESSAGE = "当前暂未连接播放控制"
    }
}
