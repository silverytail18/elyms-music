package my.elyms.music.ui.queue

import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import my.elyms.music.domain.Availability
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.QueueEntryView
import my.elyms.music.domain.QueuePort
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.Snapshot
import my.elyms.music.ui.player.nextRepeatMode
import my.elyms.music.ui.player.UNKNOWN_ARTIST_NAME
import my.elyms.music.ui.player.UNKNOWN_TRACK_TITLE

/**
 * Pure Kotlin presentation controller bridging [QueuePort] and [PlayerPort] to [QueueUiState].
 *
 * Design and contract invariants:
 * - Single source of truth for playback mode: repeat/shuffle state is read solely from [PlayerPort]
 *   and mode mutations are dispatched solely to [PlayerPort] (never to [QueuePort]).
 * - Clicking a non-current item dispatches `QueuePort.jumpTo(entryId)`. Clicking the current item
 *   toggles play/pause via [PlayerPort] instead of issuing a redundant `jumpTo`.
 * - Swipe-to-remove uses UI-side delayed-commit undo (coordinator ruling A):
 *   1. `requestRemove(entryId)` hides the row locally and starts an undo window ([undoWindowMs],
 *      default 5s) without calling `QueuePort.remove(entryId)`.
 *   2. If the pending entry is the currently playing item, playback is unaffected during the undo
 *      window; once committed, `QueuePort.remove` runs standard engine follow semantics.
 *   3. Calling `jumpTo(entryId)` on the pending entry cancels the pending removal first, then
 *      dispatches `QueuePort.jumpTo(entryId)`.
 *   4. Incoming queue snapshots during the undo window preserve the pending state as long as the
 *      entry still exists in the snapshot.
 *   5. Timeout (`checkPendingRemovalTimeout`), explicit dismiss, starting another structural edit
 *      (drag reorder or removing another item), or leaving the page (`stop`/`close`) immediately
 *      commits `QueuePort.remove(entryId)`.
 *   6. If the OS kills the process before commit, the entry remains unremoved (accepted).
 * - Drag reordering previews locally without mutating the underlying queue; on release, it
 *   verifies against live `QueuePort.snapshot()` and cancels if the list changed mid-drag, or
 *   commits `QueuePort.move(from, to)` and rolls back to live snapshot if rejected.
 * - Auto-scroll follows the user-scroll-first principle: locates current item on entry and on
 *   track changes unless the user is actively scrolling or within the post-scroll cooldown window.
 */
class QueueUiController(
    private val queuePort: QueuePort,
    private val playerPort: PlayerPort,
    val undoWindowMs: Long = DEFAULT_UNDO_WINDOW_MS,
    val userScrollHoldMs: Long = DEFAULT_USER_SCROLL_HOLD_MS,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : AutoCloseable {

    private data class ActiveDrag(
        val entryId: UUID,
        val startIndex: Int,
        val currentTargetIndex: Int,
        val baselineIds: List<UUID>,
    )

    private var started: Boolean = false
    private var latestQueueSnapshot: Snapshot<QueueEntryView> = Snapshot(emptyList())
    private var latestPlayerSnapshot: PlayerSnapshot = playerPort.snapshot()
    private var pendingRemoval: PendingRemovalUiState? = null
    private var activeDrag: ActiveDrag? = null

    private var userScrolling: Boolean = false
    private var autoFollowSuspendedUntilMs: Long? = null
    private var scrollRequestToken: Long = 0L
    private var lastScrollRequest: QueueScrollRequest? = null
    private var lastObservedCurrentEntryId: UUID? = null
    private var currentItemOutOfView: Boolean = false

    private var queueSubscription: AutoCloseable? = null
    private var playerSubscription: AutoCloseable? = null

    private val _state = MutableStateFlow(buildUiState())
    val state: StateFlow<QueueUiState> = _state.asStateFlow()

    /**
     * Subscribes to [QueuePort.observe] and [PlayerPort.observe]. Idempotent.
     * Both ports synchronously deliver their initial frame on subscribe.
     */
    fun start() {
        if (started) return
        started = true
        playerSubscription = playerPort.observe { snapshot ->
            onPlayerSnapshot(snapshot)
        }
        var deliveredInitial = false
        queueSubscription = queuePort.observe { snapshot ->
            val isInitial = !deliveredInitial
            deliveredInitial = true
            onQueueSnapshot(snapshot, isInitialFrame = isInitial)
        }
    }

    /**
     * Commits any pending delayed removal and unsubscribes from both ports. Safe to call repeatedly.
     */
    fun stop() {
        if (!started && queueSubscription == null && playerSubscription == null) return
        activeDrag = null
        if (pendingRemoval != null) {
            commitPendingRemoval()
        }
        queueSubscription?.close()
        queueSubscription = null
        playerSubscription?.close()
        playerSubscription = null
        started = false
    }

    override fun close() {
        stop()
    }

    /**
     * Cycles repeat mode strictly through [PlayerPort]. Never touches [QueuePort].
     */
    fun cycleRepeatMode() {
        val nextMode = nextRepeatMode(latestPlayerSnapshot.repeatMode)
        playerPort.setRepeatMode(nextMode)
        syncPlayerSnapshotAfterCommand()
    }

    /**
     * Toggles shuffle strictly through [PlayerPort]. Never touches [QueuePort].
     */
    fun toggleShuffle() {
        playerPort.setShuffle(!latestPlayerSnapshot.shuffle)
        syncPlayerSnapshotAfterCommand()
    }

    /**
     * Retries the current entry when its error is retryable, strictly via [PlayerPort.play].
     * Re-verifies live snapshots and current entry ID before dispatching, sharing conflict and
     * eligibility rules with presentation mapping and tapping the current error row.
     */
    fun retryCurrent(): Boolean = retryCurrentInternal(expectedEntryId = null)

    private fun retryCurrentInternal(expectedEntryId: UUID?): Boolean {
        val (liveQueue, livePlayer) = syncLiveSnapshots()
        val currentEntry = liveQueue.firstOrNull { it.isCurrent } ?: return false
        if (expectedEntryId != null && currentEntry.entryId != expectedEntryId) return false
        if (!canRetryCurrentEntry(currentEntry, livePlayer)) return false
        playerPort.play()
        syncPlayerSnapshotAfterCommand()
        return true
    }

    /**
     * Handles tapping a row in the queue list:
     * - Re-verifies live snapshots from both ports before deciding whether to retry, play/pause,
     *   or jumpTo.
     * - Tapping the currently selected row when it is blocked or in an error state shares the same
     *   conflict and eligibility check as [retryCurrent]: non-retryable errors issue zero commands,
     *   while retryable network errors retry via [PlayerPort.play].
     * - Tapping a healthy currently selected row toggles play/pause via [PlayerPort] (cancelling
     *   pending removal first if active).
     * - Tapping any non-current row (including unconfirmed entries) jumps to it via [jumpTo].
     */
    fun onItemClick(entryId: UUID): Boolean {
        val (liveQueue, livePlayer) = syncLiveSnapshots()
        val entry = liveQueue.firstOrNull { it.entryId == entryId } ?: return false
        if (entry.isCurrent) {
            if (isCurrentEntryBlockedOrErrored(entry, livePlayer)) {
                if (!canRetryCurrentEntry(entry, livePlayer)) return false
                if (pendingRemoval?.entryId == entryId) {
                    pendingRemoval = null
                    publishState()
                }
                return retryCurrentInternal(expectedEntryId = entryId)
            }
            if (pendingRemoval?.entryId == entryId) {
                pendingRemoval = null
                publishState()
            }
            val playerPhase = livePlayer.phase
            val isPlayingOrBusy = livePlayer.entryId == entryId && (
                playerPhase == PlayerPhase.Playing ||
                    playerPhase == PlayerPhase.Preparing ||
                    playerPhase == PlayerPhase.Buffering
                )
            if (isPlayingOrBusy) {
                playerPort.pause()
            } else {
                playerPort.play()
            }
            syncPlayerSnapshotAfterCommand()
            return true
        }
        return jumpTo(entryId)
    }

    /**
     * Explicitly jumps to [entryId] via [QueuePort.jumpTo].
     * Per coordinator ruling (2), targeting an entry currently pending removal cancels the pending
     * removal before dispatching `QueuePort.jumpTo(entryId)`.
     */
    fun jumpTo(entryId: UUID): Boolean {
        if (pendingRemoval?.entryId == entryId) {
            pendingRemoval = null
            publishState()
        }
        val accepted = queuePort.jumpTo(entryId)
        if (!accepted) {
            syncQueueSnapshotFromLive()
        }
        return accepted
    }

    /**
     * Initiates a UI-side delayed-commit removal for [entryId].
     * Does NOT invoke `QueuePort.remove` until the undo window expires, is dismissed, or superseded.
     */
    fun requestRemove(entryId: UUID): Boolean {
        if (activeDrag != null) {
            activeDrag = null
        }
        val existingPending = pendingRemoval
        if (existingPending != null && existingPending.entryId != entryId) {
            commitPendingRemoval()
        } else if (existingPending != null && existingPending.entryId == entryId) {
            return false
        }

        val index = latestQueueSnapshot.indexOfFirst { it.entryId == entryId }
        if (index < 0) {
            syncQueueSnapshotFromLive()
            return false
        }

        val entry = latestQueueSnapshot[index]
        val title = entry.trackInfo?.title?.takeIf { it.isNotBlank() } ?: UNKNOWN_TRACK_TITLE
        val artist = entry.trackInfo?.artist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST_NAME
        pendingRemoval = PendingRemovalUiState(
            entryId = entryId,
            title = title,
            artist = artist,
            originalIndex = index,
            deadlineMs = clockMs() + undoWindowMs.coerceAtLeast(0L),
        )
        publishState()
        return true
    }

    /**
     * Cancels the active pending removal, restoring the entry at its original position with zero
     * calls to `QueuePort.remove`.
     */
    fun undoPendingRemove(): Boolean {
        if (pendingRemoval == null) return false
        pendingRemoval = null
        publishState()
        return true
    }

    /**
     * Checks whether the undo window has expired according to [clockMs] and commits `QueuePort.remove`
     * if so. Returns true when a pending removal was committed.
     */
    fun checkPendingRemovalTimeout(): Boolean {
        val pending = pendingRemoval ?: return false
        if (clockMs() < pending.deadlineMs) return false
        return commitPendingRemoval()
    }

    /**
     * Immediately commits the pending removal via `QueuePort.remove(entryId)` and reconciles
     * against the immediate live snapshot so the removed row does not briefly reappear before
     * asynchronous observer notifications arrive.
     * Returns true if `QueuePort.remove` accepted the command.
     */
    fun commitPendingRemoval(): Boolean {
        val pending = pendingRemoval ?: return false
        pendingRemoval = null
        val accepted = queuePort.remove(pending.entryId)
        syncQueueSnapshotFromLive()
        return accepted
    }

    /**
     * 通过既有 `QueuePort.remove` 语义清空队列（不修改 Port 契约）：
     * 先移除所有非当前项，最后移除当前项，避免逐条删除触发多余的中间切曲装载。
     */
    fun clearQueue(): Boolean {
        if (activeDrag != null) {
            activeDrag = null
        }
        if (pendingRemoval != null) {
            commitPendingRemoval()
        }
        val live = queuePort.snapshot()
        if (live.isEmpty()) {
            syncQueueSnapshotFromLive()
            return false
        }
        var removedAny = false
        val ordered = live.filterNot { it.isCurrent } + live.filter { it.isCurrent }
        for (entry in ordered) {
            if (queuePort.remove(entry.entryId)) {
                removedAny = true
            }
        }
        syncQueueSnapshotFromLive()
        return removedAny
    }

    /**
     * Starts a local drag reorder preview for [entryId].
     * Commits any pending delayed removal first so visible indices align with contract indices.
     */
    fun beginDrag(entryId: UUID): Boolean {
        if (pendingRemoval != null) {
            commitPendingRemoval()
        }
        val live = queuePort.snapshot()
        if (live != latestQueueSnapshot) {
            onQueueSnapshot(live, isInitialFrame = false)
        }
        if (latestQueueSnapshot.size <= 1) return false
        val startIndex = latestQueueSnapshot.indexOfFirst { it.entryId == entryId }
        if (startIndex < 0) return false

        activeDrag = ActiveDrag(
            entryId = entryId,
            startIndex = startIndex,
            currentTargetIndex = startIndex,
            baselineIds = latestQueueSnapshot.map { it.entryId },
        )
        publishState()
        return true
    }

    /**
     * Updates the local visual drop index during an active drag without calling `QueuePort.move`.
     */
    fun updateDragTarget(toIndex: Int): Boolean {
        val drag = activeDrag ?: return false
        if (latestQueueSnapshot.isEmpty()) {
            activeDrag = null
            publishState()
            return false
        }
        val clamped = toIndex.coerceIn(0, latestQueueSnapshot.lastIndex)
        if (clamped == drag.currentTargetIndex) return true
        activeDrag = drag.copy(currentTargetIndex = clamped)
        publishState()
        return true
    }

    /**
     * Releases the active drag. Verifies live `QueuePort.snapshot()` before dispatching
     * `QueuePort.move(from, to)`; cancels if the list changed mid-drag, and rolls back to live
     * snapshot if `QueuePort.move` returns false.
     */
    fun finishDrag(): Boolean {
        val drag = activeDrag ?: return false
        activeDrag = null

        val live = queuePort.snapshot()
        val liveIds = live.map { it.entryId }
        if (liveIds != drag.baselineIds) {
            latestQueueSnapshot = live
            publishState()
            return false
        }

        if (drag.startIndex == drag.currentTargetIndex) {
            publishState()
            return false
        }

        val accepted = queuePort.move(drag.startIndex, drag.currentTargetIndex)
        if (!accepted) {
            latestQueueSnapshot = queuePort.snapshot()
            publishState()
            return false
        }

        val postMoveSnapshot = queuePort.snapshot()
        if (postMoveSnapshot != latestQueueSnapshot) {
            latestQueueSnapshot = postMoveSnapshot
        }
        publishState()
        return true
    }

    /**
     * Cancels an active drag and immediately reverts to the latest contract snapshot order.
     */
    fun cancelDrag(): Boolean {
        if (activeDrag == null) return false
        activeDrag = null
        publishState()
        return true
    }

    /**
     * Called when the user begins manually scrolling the list. Pauses auto-scroll follow.
     */
    fun onUserScrollStarted() {
        if (userScrolling) return
        userScrolling = true
        publishState()
    }

    /**
     * Called when the user stops manually scrolling the list. Starts the cooldown hold window.
     */
    fun onUserScrollEnded() {
        if (!userScrolling) return
        userScrolling = false
        autoFollowSuspendedUntilMs = clockMs() + userScrollHoldMs.coerceAtLeast(0L)
        publishState()
    }

    /**
     * Reports whether the current track row is currently visible in the viewport, driving the
     * optional "locate current" quick-jump button.
     */
    fun onCurrentItemVisibilityChanged(isVisible: Boolean) {
        val outOfView = !isVisible
        if (currentItemOutOfView == outOfView) return
        currentItemOutOfView = outOfView
        publishState()
    }

    /**
     * Explicitly locates and scrolls to the current entry, overriding any user-scroll pause.
     */
    fun requestLocateCurrent(): Boolean {
        val currentIndex = computeCurrentVisibleIndex() ?: return false
        userScrolling = false
        autoFollowSuspendedUntilMs = null
        currentItemOutOfView = false
        emitScrollRequest(currentIndex)
        publishState()
        return true
    }

    private fun onQueueSnapshot(
        next: Snapshot<QueueEntryView>,
        isInitialFrame: Boolean,
    ) {
        val previousCurrentId = lastObservedCurrentEntryId
        latestQueueSnapshot = next

        // Cancel in-flight drag if the underlying list identity/order changed externally.
        val drag = activeDrag
        if (drag != null && next.map { it.entryId } != drag.baselineIds) {
            activeDrag = null
        }

        // Preserve pending removal across incoming snapshots if the entry still exists.
        val pending = pendingRemoval
        if (pending != null) {
            val updatedIndex = next.indexOfFirst { it.entryId == pending.entryId }
            pendingRemoval = if (updatedIndex >= 0) {
                pending.copy(originalIndex = updatedIndex)
            } else {
                null
            }
        }

        val nextCurrentId = next.firstOrNull { it.isCurrent }?.entryId
        lastObservedCurrentEntryId = nextCurrentId

        if (nextCurrentId != null) {
            val targetIndex = computeCurrentVisibleIndex()
            if (targetIndex != null) {
                if (isInitialFrame) {
                    // Locate current item when entering the queue page.
                    emitScrollRequest(targetIndex)
                } else if (nextCurrentId != previousCurrentId && activeDrag == null && canAutoFollowNow()) {
                    // Follow track switches only when user is not scrolling, dragging, or within hold window.
                    emitScrollRequest(targetIndex)
                }
            }
        }

        publishState()
    }

    private fun onPlayerSnapshot(next: PlayerSnapshot) {
        if (next == latestPlayerSnapshot && started) return
        latestPlayerSnapshot = next
        publishState()
    }

    private fun isCurrentEntryBlockedOrErrored(
        entry: QueueEntryView,
        playerSnapshot: PlayerSnapshot,
    ): Boolean {
        if (resolveEffectiveError(entry = entry, playerSnapshot = playerSnapshot) != null) {
            return true
        }
        if (playerSnapshot.entryId == entry.entryId &&
            playerSnapshot.phase == PlayerPhase.Error
        ) {
            return true
        }
        val blocked = entry.availability as? Availability.Blocked
        return blocked != null && blocked.reason != Refusal.UNCONFIRMED
    }

    private fun canRetryCurrentEntry(
        entry: QueueEntryView,
        playerSnapshot: PlayerSnapshot,
    ): Boolean = isEntryRetryable(entry = entry, playerSnapshot = playerSnapshot)

    private fun syncLiveSnapshots(): Pair<Snapshot<QueueEntryView>, PlayerSnapshot> {
        val livePlayer = playerPort.snapshot()
        val playerChanged = livePlayer != latestPlayerSnapshot
        if (playerChanged) {
            latestPlayerSnapshot = livePlayer
        }
        val liveQueue = queuePort.snapshot()
        if (liveQueue != latestQueueSnapshot) {
            onQueueSnapshot(liveQueue, isInitialFrame = false)
        } else if (playerChanged) {
            publishState()
        }
        return latestQueueSnapshot to latestPlayerSnapshot
    }

    private fun computeCurrentVisibleIndex(): Int? {
        val dragState = activeDrag?.let {
            QueueDragUiState(
                entryId = it.entryId,
                fromIndex = it.startIndex,
                toIndex = it.currentTargetIndex,
            )
        }
        val previewEntries = applyDragPreview(latestQueueSnapshot, dragState)
        val visibleEntries = if (pendingRemoval != null) {
            previewEntries.filterNot { it.entryId == pendingRemoval!!.entryId }
        } else {
            previewEntries
        }
        return visibleEntries.indexOfFirst { it.isCurrent }.takeIf { it >= 0 }
    }

    private fun emitScrollRequest(targetIndex: Int) {
        scrollRequestToken += 1L
        lastScrollRequest = QueueScrollRequest(
            token = scrollRequestToken,
            targetIndex = targetIndex,
        )
    }

    private fun canAutoFollowNow(): Boolean {
        if (userScrolling) return false
        val holdUntil = autoFollowSuspendedUntilMs ?: return true
        return clockMs() >= holdUntil
    }

    private fun syncQueueSnapshotFromLive() {
        val live = queuePort.snapshot()
        if (live != latestQueueSnapshot) {
            onQueueSnapshot(live, isInitialFrame = false)
        } else {
            publishState()
        }
    }

    private fun syncPlayerSnapshotAfterCommand() {
        val live = playerPort.snapshot()
        if (live != latestPlayerSnapshot) {
            onPlayerSnapshot(live)
        }
    }

    private fun publishState() {
        _state.value = buildUiState()
    }

    private fun buildUiState(): QueueUiState {
        val dragState = activeDrag?.let {
            QueueDragUiState(
                entryId = it.entryId,
                fromIndex = it.startIndex,
                toIndex = it.currentTargetIndex,
            )
        }
        val scrollSuspended = userScrolling || (
            autoFollowSuspendedUntilMs != null && clockMs() < autoFollowSuspendedUntilMs!!
            )
        val scrollFollow = QueueScrollFollowUiState(
            currentEntryId = lastObservedCurrentEntryId,
            currentVisibleIndex = null,
            userScrolling = userScrolling,
            autoFollowSuspendedUntilMs = autoFollowSuspendedUntilMs,
            scrollRequestToken = scrollRequestToken,
            scrollRequest = lastScrollRequest,
            showLocateCurrentButton = currentItemOutOfView || scrollSuspended,
        )
        return mapQueueUiState(
            queueEntries = latestQueueSnapshot,
            playerSnapshot = latestPlayerSnapshot,
            isStarted = started,
            pendingRemoval = pendingRemoval,
            activeDrag = dragState,
            scrollFollow = scrollFollow,
        )
    }

    companion object {
        const val DEFAULT_UNDO_WINDOW_MS = 5_000L
        const val DEFAULT_USER_SCROLL_HOLD_MS = 4_000L
    }
}
