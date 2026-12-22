package my.elyms.music.ui.queue

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.QueueEntryView
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot
import my.elyms.music.ui.player.FakePlayerPort
import my.elyms.music.ui.player.PlayerPortCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueUiControllerTest {

    private val id1: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val id2: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val id3: UUID = UUID.fromString("33333333-3333-3333-3333-333333333333")

    private val track1 = PlayerTrackInfo(1L, "m1", "曲目一", "歌手一", coverKey = "c1")
    private val track2 = PlayerTrackInfo(2L, "m2", "曲目二", "歌手二", coverKey = "c2")
    private val track3 = PlayerTrackInfo(3L, "m3", "曲目三", "歌手三", coverKey = "c3")

    private fun threeItemSnapshot(currentId: UUID = id1): Snapshot<QueueEntryView> = Snapshot(
        listOf(
            QueueEntryView(id1, track1, isCurrent = currentId == id1),
            QueueEntryView(id2, track2, isCurrent = currentId == id2),
            QueueEntryView(id3, track3, isCurrent = currentId == id3),
        ),
    )

    @Test
    fun fakeQueuePortDeliversInitialFrameDeduplicatesAndStopsAfterClose() {
        val initial = threeItemSnapshot()
        val port = FakeQueuePort(initial)
        val received = mutableListOf<Snapshot<QueueEntryView>>()

        val sub = port.observe { received += it }
        assertEquals(1, port.activeObserverCount)
        assertEquals(listOf(initial), received)

        // Identical value is suppressed.
        assertFalse(port.emit(threeItemSnapshot()))
        assertEquals(1, received.size)

        // Distinct snapshot notifies observer.
        val next = threeItemSnapshot(currentId = id2)
        assertTrue(port.emit(next))
        assertEquals(listOf(initial, next), received)

        // Close unregisters observer and blocks further notifications.
        sub.close()
        assertEquals(0, port.activeObserverCount)
        assertTrue(port.emit(threeItemSnapshot(currentId = id3)))
        assertEquals(2, received.size)
    }

    @Test
    fun modeCommandsDispatchOnlyToPlayerPortAndNeverCallQueuePort() {
        val queuePort = FakeQueuePort(threeItemSnapshot())
        val playerPort = FakePlayerPort(
            PlayerSnapshot(
                entryId = id1,
                trackInfo = track1,
                phase = PlayerPhase.Playing,
                repeatMode = RepeatMode.OFF,
                shuffle = false,
            ),
        )
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        controller.cycleRepeatMode()
        assertEquals(listOf(PlayerPortCommand.SetRepeatMode(RepeatMode.ALL)), playerPort.recordedCommands)
        assertTrue(queuePort.recordedCommands.isEmpty())

        playerPort.update { it.copy(repeatMode = RepeatMode.ALL) }
        assertEquals(RepeatMode.ALL, controller.state.value.mode.repeatMode)

        controller.toggleShuffle()
        assertEquals(
            listOf(
                PlayerPortCommand.SetRepeatMode(RepeatMode.ALL),
                PlayerPortCommand.SetShuffle(true),
            ),
            playerPort.recordedCommands,
        )
        assertTrue(queuePort.recordedCommands.isEmpty())

        playerPort.update { it.copy(shuffle = true) }
        assertTrue(controller.state.value.mode.shuffle)
        assertNotNull(controller.state.value.mode.reorderHint)

        controller.close()
    }

    @Test
    fun clickingNonCurrentDispatchesJumpToAndClickingCurrentTogglesPlayerPort() {
        val queuePort = FakeQueuePort(threeItemSnapshot(currentId = id1))
        val playerPort = FakePlayerPort(
            PlayerSnapshot(entryId = id1, trackInfo = track1, phase = PlayerPhase.Playing),
        )
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        // Tap non-current -> QueuePort.jumpTo(id2)
        assertTrue(controller.onItemClick(id2))
        assertEquals(listOf(QueuePortCommand.JumpTo(id2)), queuePort.recordedCommands)
        assertTrue(playerPort.recordedCommands.isEmpty())

        // Tap current while Playing -> PlayerPort.pause(), no extra QueuePort.jumpTo
        assertTrue(controller.onItemClick(id1))
        assertEquals(listOf(PlayerPortCommand.Pause), playerPort.recordedCommands)
        assertEquals(1, queuePort.recordedCommands.size)

        // Tap current while Paused -> PlayerPort.play()
        playerPort.advancePhase(PlayerPhase.Paused)
        assertTrue(controller.onItemClick(id1))
        assertEquals(
            listOf(PlayerPortCommand.Pause, PlayerPortCommand.Play),
            playerPort.recordedCommands,
        )
        assertEquals(1, queuePort.recordedCommands.size)

        controller.close()
    }

    @Test
    fun dragReorderPreviewsLocallyCommitsMoveOnReleaseAndRollsBackOnRejectionOrStaleList() {
        val queuePort = FakeQueuePort(threeItemSnapshot())
        val playerPort = FakePlayerPort(
            PlayerSnapshot(entryId = id1, phase = PlayerPhase.Playing, shuffle = true),
        )
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        // Drag id3 (index 2) to index 0 while shuffle is enabled (still allowed per contract).
        assertTrue(controller.beginDrag(id3))
        assertTrue(controller.updateDragTarget(0))
        assertTrue(queuePort.recordedCommands.isEmpty())

        val previewIds = (controller.state.value.contentState as QueueContentState.Content)
            .items.map { it.entryId }
        assertEquals(listOf(id3, id1, id2), previewIds)

        // Release commits QueuePort.move(2, 0).
        assertTrue(controller.finishDrag())
        assertEquals(listOf(QueuePortCommand.Move(2, 0)), queuePort.recordedCommands)

        // Simulate contract rejection -> rolls back to live snapshot order.
        queuePort.clearRecordedCommands()
        queuePort.moveHandler = { _, _ -> false }
        assertTrue(controller.beginDrag(id1))
        assertTrue(controller.updateDragTarget(2))
        assertFalse(controller.finishDrag())
        assertEquals(listOf(QueuePortCommand.Move(0, 2)), queuePort.recordedCommands)
        val rolledBackIds = (controller.state.value.contentState as QueueContentState.Content)
            .items.map { it.entryId }
        assertEquals(listOf(id1, id2, id3), rolledBackIds)

        // External list mutation mid-drag cancels the drag without dispatching move.
        queuePort.clearRecordedCommands()
        queuePort.moveHandler = { _, _ -> true }
        assertTrue(controller.beginDrag(id1))
        assertTrue(controller.updateDragTarget(1))
        queuePort.emit(
            Snapshot(
                listOf(
                    QueueEntryView(id1, track1, isCurrent = true),
                    QueueEntryView(id2, track2, isCurrent = false),
                ),
            ),
        )
        assertNull(controller.state.value.activeDrag)
        assertFalse(controller.finishDrag())
        assertTrue(queuePort.recordedCommands.isEmpty())

        controller.close()
    }

    @Test
    fun delayedCommitUndoDelaysRemoveRestoresExactOrderCommitsOnTimeoutAndSurvivesSnapshots() {
        var nowMs = 1_000L
        val queuePort = FakeQueuePort(threeItemSnapshot(currentId = id1))
        val playerPort = FakePlayerPort(
            PlayerSnapshot(entryId = id1, trackInfo = track1, phase = PlayerPhase.Playing),
        )
        val controller = QueueUiController(
            queuePort = queuePort,
            playerPort = playerPort,
            undoWindowMs = 5_000L,
            clockMs = { nowMs },
        )
        controller.start()

        val initialCurrentBeforeRemove = (controller.state.value.contentState as QueueContentState.Content)
            .items.single { it.isCurrent }
        assertEquals(id1, initialCurrentBeforeRemove.entryId)
        assertTrue(initialCurrentBeforeRemove.isActivelyPlaying)

        // 1. Request remove on id2 -> hidden visually, QueuePort.remove NOT called during window.
        assertTrue(controller.requestRemove(id2))
        assertTrue(queuePort.recordedCommands.isEmpty())
        assertNotNull(controller.state.value.pendingRemoval)
        assertEquals(
            listOf(id1, id3),
            (controller.state.value.contentState as QueueContentState.Content).items.map { it.entryId },
        )

        // 2. Incoming snapshot during undo window must NOT wipe out pending removal state.
        queuePort.emit(
            Snapshot(
                listOf(
                    QueueEntryView(id1, track1, isCurrent = true, availability = Availability.Full(Quality.SQ, null)),
                    QueueEntryView(id2, track2, isCurrent = false),
                    QueueEntryView(id3, track3, isCurrent = false),
                ),
            ),
        )
        assertEquals(id2, controller.state.value.pendingRemoval?.entryId)
        assertEquals(
            listOf(id1, id3),
            (controller.state.value.contentState as QueueContentState.Content).items.map { it.entryId },
        )
        assertTrue(queuePort.recordedCommands.isEmpty())

        // 3. Before deadline, timeout check does nothing.
        nowMs = 5_999L
        assertFalse(controller.checkPendingRemovalTimeout())
        assertTrue(queuePort.recordedCommands.isEmpty())

        // 4. Undo restores exact entry and original order with zero QueuePort.remove calls,
        //    preserving current entry ID and active playing flag.
        assertTrue(controller.undoPendingRemove())
        assertNull(controller.state.value.pendingRemoval)
        val itemsAfterUndo = (controller.state.value.contentState as QueueContentState.Content).items
        assertEquals(listOf(id1, id2, id3), itemsAfterUndo.map { it.entryId })
        val currentAfterUndo = itemsAfterUndo.single { it.isCurrent }
        assertEquals(initialCurrentBeforeRemove.entryId, currentAfterUndo.entryId)
        assertEquals(initialCurrentBeforeRemove.isActivelyPlaying, currentAfterUndo.isActivelyPlaying)
        assertTrue(queuePort.recordedCommands.isEmpty())

        // 5. Request remove on current playing item id1 -> undo restores current ID & playing flag
        //    with zero playback commands.
        nowMs = 8_000L
        assertTrue(controller.requestRemove(id1))
        assertTrue(queuePort.recordedCommands.isEmpty())
        assertTrue(playerPort.recordedCommands.isEmpty())
        assertTrue(controller.undoPendingRemove())
        val currentAfterCurrentUndo = (controller.state.value.contentState as QueueContentState.Content)
            .items.single { it.isCurrent }
        assertEquals(id1, currentAfterCurrentUndo.entryId)
        assertTrue(currentAfterCurrentUndo.isActivelyPlaying)
        assertTrue(playerPort.recordedCommands.isEmpty())

        // 6. Request remove on current playing item id1 -> playback untouched before timeout,
        //    commits QueuePort.remove(id1) exactly once after timeout.
        nowMs = 10_000L
        assertTrue(controller.requestRemove(id1))
        assertTrue(queuePort.recordedCommands.isEmpty())
        assertTrue(playerPort.recordedCommands.isEmpty())

        nowMs = 15_000L
        assertTrue(controller.checkPendingRemovalTimeout())
        assertNull(controller.state.value.pendingRemoval)
        assertEquals(listOf(QueuePortCommand.Remove(id1)), queuePort.recordedCommands)

        // Calling timeout again is a no-op.
        assertFalse(controller.checkPendingRemovalTimeout())
        assertEquals(1, queuePort.recordedCommands.size)

        controller.close()
    }

    @Test
    fun jumpToOnPendingEntryCancelsPendingRemovalBeforeDispatchingJumpTo() {
        var nowMs = 1_000L
        val queuePort = FakeQueuePort(threeItemSnapshot(currentId = id1))
        val playerPort = FakePlayerPort(PlayerSnapshot(entryId = id1, phase = PlayerPhase.Playing))
        val controller = QueueUiController(
            queuePort = queuePort,
            playerPort = playerPort,
            undoWindowMs = 5_000L,
            clockMs = { nowMs },
        )
        controller.start()

        assertTrue(controller.requestRemove(id2))
        assertEquals(id2, controller.state.value.pendingRemoval?.entryId)

        var pendingDuringJumpToHandler: PendingRemovalUiState? = controller.state.value.pendingRemoval
        queuePort.jumpToHandler = { targetId ->
            assertEquals(id2, targetId)
            pendingDuringJumpToHandler = controller.state.value.pendingRemoval
            true
        }

        // Per coordinator ruling (2): jumpTo(pendingId) cancels pending first, then calls jumpTo.
        assertTrue(controller.jumpTo(id2))
        assertNull(pendingDuringJumpToHandler)
        assertNull(controller.state.value.pendingRemoval)
        assertEquals(
            listOf(id1, id2, id3),
            (controller.state.value.contentState as QueueContentState.Content).items.map { it.entryId },
        )
        assertEquals(listOf(QueuePortCommand.JumpTo(id2)), queuePort.recordedCommands)

        controller.close()
    }

    @Test
    fun stopCommitsPendingRemovalAndSupersedingRemoveCommitsPrevious() {
        val queuePort = FakeQueuePort(threeItemSnapshot(currentId = id1))
        val playerPort = FakePlayerPort(PlayerSnapshot(entryId = id1, phase = PlayerPhase.Playing))
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        assertTrue(controller.requestRemove(id2))
        assertTrue(queuePort.recordedCommands.isEmpty())

        // Removing another entry commits id2 immediately and stages id3.
        assertTrue(controller.requestRemove(id3))
        assertEquals(listOf(QueuePortCommand.Remove(id2)), queuePort.recordedCommands)
        assertEquals(id3, controller.state.value.pendingRemoval?.entryId)

        // Leaving page (stop/close) commits id3.
        controller.stop()
        assertEquals(
            listOf(QueuePortCommand.Remove(id2), QueuePortCommand.Remove(id3)),
            queuePort.recordedCommands,
        )
    }

    @Test
    fun commitPendingRemovalReconcilesImmediateSnapshotWithoutReappearingRow() {
        var liveSnapshot = threeItemSnapshot(currentId = id1)
        val queuePort = object : my.elyms.music.domain.QueuePort {
            override fun snapshot(): Snapshot<QueueEntryView> = liveSnapshot
            override fun observe(listener: (Snapshot<QueueEntryView>) -> Unit): AutoCloseable {
                listener(liveSnapshot)
                return AutoCloseable {}
            }

            override fun jumpTo(entryId: UUID): Boolean = true
            override fun move(fromIndex: Int, toIndex: Int): Boolean = true
            override fun remove(entryId: UUID): Boolean {
                // Simulate synchronous EngineQueuePort removal before async observer notification.
                liveSnapshot = Snapshot(liveSnapshot.filterNot { it.entryId == entryId })
                return true
            }
        }
        val playerPort = FakePlayerPort(PlayerSnapshot(entryId = id1, phase = PlayerPhase.Playing))
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        assertTrue(controller.requestRemove(id2))
        assertEquals(
            listOf(id1, id3),
            (controller.state.value.contentState as QueueContentState.Content).items.map { it.entryId },
        )

        // Even without an async observe callback, committing reconciles immediate snapshot so id2
        // never briefly reappears.
        assertTrue(controller.commitPendingRemoval())
        assertNull(controller.state.value.pendingRemoval)
        assertEquals(
            listOf(id1, id3),
            (controller.state.value.contentState as QueueContentState.Content).items.map { it.entryId },
        )

        controller.close()
    }

    @Test
    fun emptyAndSingleItemBoundaryStatesDisableReorderAndAllowUndo() {
        val emptyQueue = FakeQueuePort.sampleEmpty()
        val emptyController = QueueUiController(emptyQueue, FakePlayerPort.sampleEmpty())
        emptyController.start()
        assertTrue(emptyController.state.value.contentState is QueueContentState.Empty)
        assertFalse(emptyController.beginDrag(id1))
        emptyController.close()

        val singleQueue = FakeQueuePort.sampleSingle()
        val singleController = QueueUiController(singleQueue, FakePlayerPort.samplePlaying())
        singleController.start()
        val body = singleController.state.value.contentState as QueueContentState.Content
        assertTrue(body.isSingleItem)
        assertFalse(body.canReorder)
        assertFalse(singleController.beginDrag(FakeQueuePort.SAMPLE_ENTRY_ID_1))

        assertTrue(singleController.requestRemove(FakeQueuePort.SAMPLE_ENTRY_ID_1))
        val pendingEmpty = singleController.state.value.contentState as QueueContentState.Empty
        assertTrue(pendingEmpty.hasPendingRemoval)
        assertTrue(singleController.undoPendingRemove())
        assertEquals(1, singleController.state.value.totalCount)
        assertTrue(singleQueue.recordedCommands.isEmpty())
        singleController.close()
    }

    @Test
    fun trackChangeFollowsCurrentHighlightAndRespectsUserScrollPriority() {
        var nowMs = 1_000L
        val queuePort = FakeQueuePort(threeItemSnapshot(currentId = id1))
        val playerPort = FakePlayerPort(PlayerSnapshot(entryId = id1, phase = PlayerPhase.Playing))
        val controller = QueueUiController(
            queuePort = queuePort,
            playerPort = playerPort,
            userScrollHoldMs = 4_000L,
            clockMs = { nowMs },
        )
        controller.start()

        var lastHandledScrollToken = 0L
        fun consumeScrollTarget(): Int? {
            val request = resolveNextScrollTarget(
                scrollFollow = controller.state.value.scrollFollow,
                lastHandledToken = lastHandledScrollToken,
            ) ?: return null
            lastHandledScrollToken = request.token
            return request.targetIndex
        }

        // Entry locates initial current item exactly once (token == 1, targetIndex == 0).
        assertEquals(1L, controller.state.value.scrollFollow.scrollRequestToken)
        assertEquals(0, controller.state.value.scrollFollow.currentVisibleIndex)
        assertEquals(0, consumeScrollTarget())
        assertNull(consumeScrollTarget())

        // Track switch while idle -> highlight migrates and auto-follows once (token == 2, targetIndex == 1).
        queuePort.emit(threeItemSnapshot(currentId = id2))
        assertEquals(id2, controller.state.value.scrollFollow.currentEntryId)
        assertEquals(1, controller.state.value.scrollFollow.currentVisibleIndex)
        assertEquals(2L, controller.state.value.scrollFollow.scrollRequestToken)
        assertEquals(1, consumeScrollTarget())
        assertNull(consumeScrollTarget())

        // Drag preview crossing the current row shifts currentVisibleIndex but must NOT trigger scroll.
        assertTrue(controller.beginDrag(id3))
        assertTrue(controller.updateDragTarget(0))
        assertEquals(2, controller.state.value.scrollFollow.currentVisibleIndex)
        assertEquals(2L, controller.state.value.scrollFollow.scrollRequestToken)
        assertNull(consumeScrollTarget())
        assertTrue(controller.cancelDrag())
        assertEquals(1, controller.state.value.scrollFollow.currentVisibleIndex)
        assertNull(consumeScrollTarget())

        // User scrolls manually -> auto-follow paused during scroll & hold window; highlight still migrates.
        controller.onUserScrollStarted()
        queuePort.emit(threeItemSnapshot(currentId = id3))
        assertEquals(id3, controller.state.value.scrollFollow.currentEntryId)
        assertEquals(2, controller.state.value.scrollFollow.currentVisibleIndex)
        assertEquals(2L, controller.state.value.scrollFollow.scrollRequestToken)
        assertTrue(controller.state.value.scrollFollow.showLocateCurrentButton)
        assertNull(consumeScrollTarget())

        controller.onUserScrollEnded()
        nowMs = 3_000L // Still inside 4_000ms hold window (until 5_000L).
        queuePort.emit(threeItemSnapshot(currentId = id1))
        assertEquals(id1, controller.state.value.scrollFollow.currentEntryId)
        assertEquals(0, controller.state.value.scrollFollow.currentVisibleIndex)
        assertTrue(
            (controller.state.value.contentState as QueueContentState.Content)
                .items[0].isCurrent,
        )
        assertEquals(2L, controller.state.value.scrollFollow.scrollRequestToken)
        assertNull(consumeScrollTarget())

        // After hold window expires, next track change resumes auto-follow and scrolls exactly once.
        nowMs = 5_000L
        queuePort.emit(threeItemSnapshot(currentId = id2))
        assertEquals(3L, controller.state.value.scrollFollow.scrollRequestToken)
        assertEquals(1, consumeScrollTarget())
        assertNull(consumeScrollTarget())

        // Explicit locate always increments token, clears suspension, and scrolls exactly once.
        controller.onUserScrollStarted()
        assertTrue(controller.requestLocateCurrent())
        assertEquals(4L, controller.state.value.scrollFollow.scrollRequestToken)
        assertFalse(controller.state.value.scrollFollow.userScrolling)
        assertEquals(1, consumeScrollTarget())
        assertNull(consumeScrollTarget())

        controller.close()
    }

    @Test
    fun retryCurrentAndRowClickShareRetryEligibilityAndPreserveNonCurrentJumpTo() {
        val queuePort = FakeQueuePort(
            Snapshot(
                listOf(
                    QueueEntryView(
                        entryId = id1,
                        trackInfo = track1,
                        isCurrent = true,
                        availability = Availability.Blocked(Refusal.REGION),
                        error = PlayerError.REFUSED,
                    ),
                    QueueEntryView(
                        entryId = id2,
                        trackInfo = track2,
                        isCurrent = false,
                        availability = Availability.Blocked(Refusal.UNCONFIRMED),
                        error = null,
                    ),
                ),
            ),
        )
        val playerPort = FakePlayerPort(
            PlayerSnapshot(entryId = id1, phase = PlayerPhase.Error, error = PlayerError.REFUSED),
        )
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        val refusedItems = (controller.state.value.contentState as QueueContentState.Content).items
        assertFalse(refusedItems[0].canRetry)
        assertFalse(refusedItems[0].isRowClickable)
        assertTrue(refusedItems[1].isRowClickable)

        // Both retryCurrent() and tapping the current non-retryable error row must issue zero commands.
        assertFalse(controller.retryCurrent())
        assertFalse(controller.onItemClick(id1))
        assertTrue(playerPort.recordedCommands.isEmpty())
        assertTrue(queuePort.recordedCommands.isEmpty())

        // Tapping an unconfirmed non-current item still dispatches QueuePort.jumpTo.
        assertTrue(controller.onItemClick(id2))
        assertEquals(listOf(QueuePortCommand.JumpTo(id2)), queuePort.recordedCommands)
        assertTrue(playerPort.recordedCommands.isEmpty())
        queuePort.clearRecordedCommands()

        // Even when PlayerSnapshot reports non-retryable Error before queue entry error catches up,
        // tapping the current row must still be rejected with zero commands.
        queuePort.emit(
            Snapshot(
                listOf(
                    QueueEntryView(
                        entryId = id1,
                        trackInfo = track1,
                        isCurrent = true,
                        availability = Availability.Blocked(Refusal.UNCONFIRMED),
                        error = null,
                    ),
                ),
            ),
        )
        playerPort.emit(
            PlayerSnapshot(entryId = id1, phase = PlayerPhase.Error, error = PlayerError.DECODE),
        )
        assertFalse(controller.onItemClick(id1))
        assertTrue(playerPort.recordedCommands.isEmpty())
        assertTrue(queuePort.recordedCommands.isEmpty())

        // Retryable network error allows both retryCurrent() and tapping the current row to call play().
        queuePort.emit(
            Snapshot(
                listOf(
                    QueueEntryView(
                        entryId = id1,
                        trackInfo = track1,
                        isCurrent = true,
                        availability = Availability.Blocked(Refusal.NETWORK),
                        error = PlayerError.NETWORK,
                    ),
                ),
            ),
        )
        playerPort.emit(
            PlayerSnapshot(entryId = id1, phase = PlayerPhase.Error, error = PlayerError.NETWORK),
        )
        val networkRow = (controller.state.value.contentState as QueueContentState.Content).items.single()
        assertTrue(networkRow.canRetry)
        assertTrue(networkRow.isRowClickable)

        assertTrue(controller.onItemClick(id1))
        assertEquals(listOf(PlayerPortCommand.Play), playerPort.recordedCommands)
        assertTrue(queuePort.recordedCommands.isEmpty())

        playerPort.clearRecordedCommands()
        assertTrue(controller.retryCurrent())
        assertEquals(listOf(PlayerPortCommand.Play), playerPort.recordedCommands)
        assertTrue(queuePort.recordedCommands.isEmpty())

        controller.close()
    }

    @Test
    fun playerSideRefusedOverridesStaleQueueNetworkErrorAndBlocksRetryAndRowClick() {
        val staleNetworkQueueFrame = Snapshot(
            listOf(
                QueueEntryView(
                    entryId = id1,
                    trackInfo = track1,
                    isCurrent = true,
                    availability = Availability.Blocked(Refusal.NETWORK),
                    error = PlayerError.NETWORK,
                ),
                QueueEntryView(
                    entryId = id2,
                    trackInfo = track2,
                    isCurrent = false,
                    availability = Availability.Blocked(Refusal.UNCONFIRMED),
                    error = null,
                ),
            ),
        )
        val queuePort = FakeQueuePort(staleNetworkQueueFrame)
        val playerPort = FakePlayerPort(
            PlayerSnapshot(
                entryId = id1,
                trackInfo = track1,
                phase = PlayerPhase.Error,
                error = PlayerError.NETWORK,
            ),
        )
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        // Positive case: when both ports agree on NETWORK, row is clickable and retryable.
        val networkRow = (controller.state.value.contentState as QueueContentState.Content).items[0]
        assertTrue(networkRow.canRetry)
        assertTrue(networkRow.isRowClickable)
        assertTrue(controller.onItemClick(id1))
        assertEquals(listOf(PlayerPortCommand.Play), playerPort.recordedCommands)
        assertTrue(queuePort.recordedCommands.isEmpty())

        playerPort.clearRecordedCommands()
        assertTrue(controller.retryCurrent())
        assertEquals(listOf(PlayerPortCommand.Play), playerPort.recordedCommands)
        assertTrue(queuePort.recordedCommands.isEmpty())
        playerPort.clearRecordedCommands()

        // Push ONLY player-side REFUSED for the same ID while keeping the queue snapshot at NETWORK.
        playerPort.emit(
            PlayerSnapshot(
                entryId = id1,
                trackInfo = track1,
                phase = PlayerPhase.Error,
                error = PlayerError.REFUSED,
            ),
        )

        val conflictedRow = (controller.state.value.contentState as QueueContentState.Content).items[0]
        assertTrue(conflictedRow.isUnavailable)
        assertTrue(conflictedRow.isDimmed)
        assertFalse(conflictedRow.canRetry)
        assertFalse(conflictedRow.isRowClickable)
        assertEquals("暂无播放权益", availabilityBadgeText(conflictedRow.availability))

        // Both tapping the row and clicking retry must return false and emit zero commands.
        assertFalse(controller.onItemClick(id1))
        assertFalse(controller.retryCurrent())
        assertTrue(playerPort.recordedCommands.isEmpty())
        assertTrue(queuePort.recordedCommands.isEmpty())

        controller.close()
    }

    @Test
    fun retryAndRowClickReverifyLiveSnapshotsAndCurrentIdBeforeDispatchingPlay() {
        var liveQueueSnapshot = Snapshot(
            listOf(
                QueueEntryView(
                    entryId = id1,
                    trackInfo = track1,
                    isCurrent = true,
                    availability = Availability.Blocked(Refusal.NETWORK),
                    error = PlayerError.NETWORK,
                ),
                QueueEntryView(
                    entryId = id2,
                    trackInfo = track2,
                    isCurrent = false,
                ),
            ),
        )
        var livePlayerSnapshot = PlayerSnapshot(
            entryId = id1,
            trackInfo = track1,
            phase = PlayerPhase.Error,
            error = PlayerError.NETWORK,
        )
        val queueCommands = mutableListOf<QueuePortCommand>()
        val playerCommands = mutableListOf<PlayerPortCommand>()

        val queuePort = object : my.elyms.music.domain.QueuePort {
            override fun snapshot(): Snapshot<QueueEntryView> = liveQueueSnapshot
            override fun observe(listener: (Snapshot<QueueEntryView>) -> Unit): AutoCloseable {
                listener(liveQueueSnapshot)
                return AutoCloseable {}
            }

            override fun jumpTo(entryId: UUID): Boolean {
                queueCommands += QueuePortCommand.JumpTo(entryId)
                return true
            }

            override fun move(fromIndex: Int, toIndex: Int): Boolean {
                queueCommands += QueuePortCommand.Move(fromIndex, toIndex)
                return true
            }

            override fun remove(entryId: UUID): Boolean {
                queueCommands += QueuePortCommand.Remove(entryId)
                return true
            }
        }
        val playerPort = object : my.elyms.music.domain.PlayerPort {
            override fun snapshot(): PlayerSnapshot = livePlayerSnapshot
            override fun observe(listener: (PlayerSnapshot) -> Unit): AutoCloseable {
                listener(livePlayerSnapshot)
                return AutoCloseable {}
            }

            override fun play() {
                playerCommands += PlayerPortCommand.Play
            }

            override fun pause() {
                playerCommands += PlayerPortCommand.Pause
            }

            override fun next() {
                playerCommands += PlayerPortCommand.Next
            }

            override fun previous() {
                playerCommands += PlayerPortCommand.Previous
            }

            override fun seekTo(positionMs: Long) {
                playerCommands += PlayerPortCommand.SeekTo(positionMs)
            }

            override fun setRepeatMode(mode: RepeatMode) {
                playerCommands += PlayerPortCommand.SetRepeatMode(mode)
            }

            override fun setShuffle(enabled: Boolean) {
                playerCommands += PlayerPortCommand.SetShuffle(enabled)
            }
        }

        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        // Cached UI state initially shows NETWORK / retryable.
        val initialRow = (controller.state.value.contentState as QueueContentState.Content).items[0]
        assertTrue(initialRow.canRetry)
        assertTrue(initialRow.isRowClickable)

        // Live player snapshot transitions to REFUSED WITHOUT observer notification (200 ms gap).
        livePlayerSnapshot = PlayerSnapshot(
            entryId = id1,
            trackInfo = track1,
            phase = PlayerPhase.Error,
            error = PlayerError.REFUSED,
        )
        assertFalse(controller.retryCurrent())
        assertFalse(controller.onItemClick(id1))
        assertTrue(playerCommands.isEmpty())
        assertTrue(queueCommands.isEmpty())
        val syncedRow = (controller.state.value.contentState as QueueContentState.Content).items[0]
        assertFalse(syncedRow.canRetry)
        assertFalse(syncedRow.isRowClickable)

        // Live player snapshot shifts to a different entryId without observer notification ->
        // retry and row click on id1 must not dispatch play() onto id2.
        livePlayerSnapshot = PlayerSnapshot(
            entryId = id2,
            trackInfo = track2,
            phase = PlayerPhase.Error,
            error = PlayerError.NETWORK,
        )
        assertFalse(controller.retryCurrent())
        assertFalse(controller.onItemClick(id1))
        assertTrue(playerCommands.isEmpty())
        assertTrue(queueCommands.isEmpty())

        // Live queue snapshot transitions to REFUSED WITHOUT observer notification while player
        // still reports NETWORK -> non-retryable terminal error on queue side also blocks retry.
        livePlayerSnapshot = PlayerSnapshot(
            entryId = id1,
            trackInfo = track1,
            phase = PlayerPhase.Error,
            error = PlayerError.NETWORK,
        )
        liveQueueSnapshot = Snapshot(
            listOf(
                QueueEntryView(
                    entryId = id1,
                    trackInfo = track1,
                    isCurrent = true,
                    availability = Availability.Blocked(Refusal.REGION),
                    error = PlayerError.REFUSED,
                ),
                QueueEntryView(
                    entryId = id2,
                    trackInfo = track2,
                    isCurrent = false,
                ),
            ),
        )
        assertFalse(controller.retryCurrent())
        assertFalse(controller.onItemClick(id1))
        assertTrue(playerCommands.isEmpty())
        assertTrue(queueCommands.isEmpty())

        // Once both live snapshots agree on id1 + NETWORK, retry succeeds with a single Play.
        liveQueueSnapshot = Snapshot(
            listOf(
                QueueEntryView(
                    entryId = id1,
                    trackInfo = track1,
                    isCurrent = true,
                    availability = Availability.Blocked(Refusal.NETWORK),
                    error = PlayerError.NETWORK,
                ),
                QueueEntryView(
                    entryId = id2,
                    trackInfo = track2,
                    isCurrent = false,
                ),
            ),
        )
        assertTrue(controller.retryCurrent())
        assertEquals(listOf(PlayerPortCommand.Play), playerCommands)
        assertTrue(queueCommands.isEmpty())

        controller.close()
    }
}
