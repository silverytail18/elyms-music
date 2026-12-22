package my.elyms.music.ui.player

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUiControllerTest {

    private val entryA: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val entryB: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val trackA = PlayerTrackInfo(
        trackId = 1L,
        mediaId = "track_a",
        title = "第一首",
        artist = "歌手甲",
        album = "专辑甲",
        coverKey = "cover_a",
    )
    private val trackB = PlayerTrackInfo(
        trackId = 2L,
        mediaId = "track_b",
        title = "第二首",
        artist = "歌手乙",
        album = "专辑乙",
        coverKey = "cover_b",
    )

    private fun playingSnapshot(
        entryId: UUID = entryA,
        trackInfo: PlayerTrackInfo? = trackA,
        positionMs: Long = 10_000L,
        durationMs: Long? = 100_000L,
        phase: PlayerPhase = PlayerPhase.Playing,
        availability: Availability = Availability.Full(Quality.SQ, null),
        quality: Quality? = if (availability is Availability.Full) availability.requested else null,
    ): PlayerSnapshot = PlayerSnapshot(
        entryId = entryId,
        trackInfo = trackInfo,
        phase = phase,
        positionMs = positionMs,
        durationMs = durationMs,
        quality = quality,
        availability = availability,
    )

    @Test
    fun fakePlayerPortDeliversInitialFrameDeduplicatesAndStopsAfterClose() {
        val initial = PlayerSnapshot()
        val port = FakePlayerPort(initial)
        val received = mutableListOf<PlayerSnapshot>()

        val sub = port.observe { received += it }
        assertEquals(1, port.activeObserverCount)
        assertEquals(listOf(initial), received)

        // Equal snapshot must be suppressed.
        assertFalse(port.emit(PlayerSnapshot()))
        assertEquals(1, received.size)

        // Distinct snapshot notifies observer.
        val preparing = PlayerSnapshot(entryId = entryA, trackInfo = trackA, phase = PlayerPhase.Preparing)
        assertTrue(port.emit(preparing))
        assertEquals(listOf(initial, preparing), received)

        // Close unregisters observer and suppresses future updates.
        sub.close()
        assertEquals(0, port.activeObserverCount)
        assertTrue(port.advancePhase(PlayerPhase.Playing))
        assertEquals(2, received.size)
    }

    @Test
    fun scrubStateMachineProtectsDraggedPositionClampsOnReleaseAndRestoresOnCancel() {
        val port = FakePlayerPort(playingSnapshot(positionMs = 10_000L, durationMs = 100_000L))
        val controller = PlayerUiController(port)
        controller.start()

        // Begin dragging to 45s.
        assertTrue(controller.startSeek(45_000L))
        assertTrue(controller.state.value.progress.isScrubbing)
        assertEquals(45_000L, controller.state.value.progress.positionMs)
        assertTrue(port.recordedCommands.isEmpty())

        // Incoming 200ms snapshot ticks must NOT overwrite dragged position.
        port.advancePosition(10_200L)
        port.advancePosition(10_600L)
        assertTrue(controller.state.value.progress.isScrubbing)
        assertEquals(45_000L, controller.state.value.progress.positionMs)
        assertTrue(port.recordedCommands.isEmpty())

        // Cancel drag restores latest snapshot position without dispatching seekTo.
        assertTrue(controller.cancelSeek())
        assertFalse(controller.state.value.progress.isScrubbing)
        assertEquals(10_600L, controller.state.value.progress.positionMs)
        assertTrue(port.recordedCommands.isEmpty())

        // Drag past upper bound -> clamped to durationMs and dispatched ONCE on release.
        assertTrue(controller.startSeek(150_000L))
        assertEquals(100_000L, controller.state.value.progress.positionMs)
        assertTrue(controller.finishSeek())
        assertFalse(controller.state.value.progress.isScrubbing)
        assertEquals(listOf(PlayerPortCommand.SeekTo(100_000L)), port.recordedCommands)

        // Duplicate finishSeek after release must be a no-op.
        assertFalse(controller.finishSeek())
        assertEquals(1, port.recordedCommands.size)

        // Drag below zero -> clamped to 0 and dispatched ONCE on release.
        port.clearRecordedCommands()
        assertTrue(controller.updateSeekPosition(-5_000L))
        assertEquals(0L, controller.state.value.progress.positionMs)
        assertTrue(controller.finishSeek())
        assertEquals(listOf(PlayerPortCommand.SeekTo(0L)), port.recordedCommands)

        controller.close()
        assertEquals(0, port.activeObserverCount)
    }

    @Test
    fun previewDragToMidpointDispatchesWindowRelativeSeekOnce() {
        val port = FakePlayerPort(
            PlayerSnapshot(
                entryId = entryA,
                trackInfo = trackA,
                phase = PlayerPhase.Playing,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
                positionMs = 3_000L,
                durationMs = 30_000L,
            ),
        )
        val controller = PlayerUiController(port)
        controller.start()

        // Drag to midpoint (50%) of preview clip; snapshot ticks during drag do not override.
        assertTrue(controller.updateSeekFraction(0.5f))
        assertEquals(15_000L, controller.state.value.progress.positionMs)
        assertEquals(35_000L, controller.state.value.progress.previewWindow!!.trackPositionMs)
        port.advancePosition(4_200L)
        assertEquals(15_000L, controller.state.value.progress.positionMs)
        assertEquals(35_000L, controller.state.value.progress.previewWindow!!.trackPositionMs)

        // Release dispatches window-relative 15_000ms exactly once.
        assertTrue(controller.finishSeek())
        assertEquals(listOf(PlayerPortCommand.SeekTo(15_000L)), port.recordedCommands)
        controller.close()
    }

    @Test
    fun previewWholeTrackProjectionClampsOutOfWindowDragsToClipBounds() {
        val port = FakePlayerPort(
            PlayerSnapshot(
                entryId = entryA,
                trackInfo = trackA,
                phase = PlayerPhase.Playing,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
                positionMs = 3_000L,
                durationMs = 30_000L,
            ),
        )
        val controller = PlayerUiController(
            port = port,
            fullTrackDurationMsProvider = { 200_000L },
        )
        controller.start()

        // Midpoint of [20s, 50s] inside 200s track is 35s -> fraction 0.175 -> window-relative 15s.
        assertTrue(controller.updateSeekFraction(0.175f))
        assertEquals(15_000L, controller.state.value.progress.positionMs)
        assertTrue(controller.finishSeek())

        // Drag before preview start (4s / 200s = 0.02) clamps to window start 0ms.
        assertTrue(controller.updateSeekFraction(0.02f))
        assertEquals(0L, controller.state.value.progress.positionMs)
        assertTrue(controller.finishSeek())

        // Drag after preview end (160s / 200s = 0.8) clamps to window end 30_000ms.
        assertTrue(controller.updateSeekFraction(0.8f))
        assertEquals(30_000L, controller.state.value.progress.positionMs)
        assertTrue(controller.finishSeek())

        assertEquals(
            listOf(
                PlayerPortCommand.SeekTo(15_000L),
                PlayerPortCommand.SeekTo(0L),
                PlayerPortCommand.SeekTo(30_000L),
            ),
            port.recordedCommands,
        )
        controller.close()
    }

    @Test
    fun scrubIsDisabledForUnknownDurationAndCancelledOnTrackSwitchOrError() {
        val port = FakePlayerPort(playingSnapshot(durationMs = null))
        val controller = PlayerUiController(port)
        controller.start()

        assertFalse(controller.state.value.progress.seekEnabled)
        assertFalse(controller.startSeek(10_000L))
        assertFalse(controller.updateSeekFraction(0.5f))
        assertFalse(controller.finishSeek())
        assertTrue(port.recordedCommands.isEmpty())

        // Enable valid duration and start dragging.
        port.emit(playingSnapshot(entryId = entryA, positionMs = 10_000L, durationMs = 120_000L))
        assertTrue(controller.startSeek(60_000L))
        assertTrue(controller.state.value.progress.isScrubbing)

        // Switching to a new track cancels the active drag so stale seek is never sent.
        port.emit(playingSnapshot(entryId = entryB, trackInfo = trackB, positionMs = 0L, durationMs = 90_000L))
        assertFalse(controller.state.value.progress.isScrubbing)
        assertEquals(0L, controller.state.value.progress.positionMs)
        assertFalse(controller.finishSeek())
        assertTrue(port.recordedCommands.isEmpty())

        // Entering Error mid-drag also cancels active drag.
        assertTrue(controller.startSeek(30_000L))
        assertTrue(controller.state.value.progress.isScrubbing)
        port.failWith(PlayerError.NETWORK, Refusal.NETWORK)
        assertFalse(controller.state.value.progress.isScrubbing)
        assertFalse(controller.finishSeek())
        assertTrue(port.recordedCommands.isEmpty())

        controller.close()
    }

    @Test
    fun modeCyclingFollowsOffAllOneOrderAndShuffleTogglesIndependentlyEvenWhenEmpty() {
        val port = FakePlayerPort(PlayerSnapshot(repeatMode = RepeatMode.OFF, shuffle = false))
        val controller = PlayerUiController(port)
        controller.start()

        // OFF -> ALL
        controller.cycleRepeatMode()
        port.update { it.copy(repeatMode = RepeatMode.ALL) }
        assertEquals(RepeatMode.ALL, controller.state.value.mode.repeatMode)

        // ALL -> ONE
        controller.cycleRepeatMode()
        port.update { it.copy(repeatMode = RepeatMode.ONE) }
        assertEquals(RepeatMode.ONE, controller.state.value.mode.repeatMode)

        // ONE -> OFF
        controller.cycleRepeatMode()
        port.update { it.copy(repeatMode = RepeatMode.OFF) }
        assertEquals(RepeatMode.OFF, controller.state.value.mode.repeatMode)

        // Shuffle toggles independently without altering repeatMode.
        controller.toggleShuffle()
        port.update { it.copy(shuffle = true) }
        assertTrue(controller.state.value.mode.shuffle)
        assertEquals(RepeatMode.OFF, controller.state.value.mode.repeatMode)

        controller.toggleShuffle()
        port.update { it.copy(shuffle = false) }
        assertFalse(controller.state.value.mode.shuffle)

        assertEquals(
            listOf(
                PlayerPortCommand.SetRepeatMode(RepeatMode.ALL),
                PlayerPortCommand.SetRepeatMode(RepeatMode.ONE),
                PlayerPortCommand.SetRepeatMode(RepeatMode.OFF),
                PlayerPortCommand.SetShuffle(true),
                PlayerPortCommand.SetShuffle(false),
            ),
            port.recordedCommands,
        )
        controller.close()
    }

    @Test
    fun allTransportCommandsReachFakePlayerPortOnceEachWithStateGating() {
        var nowMs = 1_000L
        val port = FakePlayerPort(playingSnapshot(phase = PlayerPhase.Paused))
        val controller = PlayerUiController(
            port = port,
            clockMs = { nowMs },
        )
        controller.start()

        // play arrives once
        assertTrue(controller.play())
        port.advancePhase(PlayerPhase.Playing)

        // pause arrives once
        assertTrue(controller.pause())
        port.advancePhase(PlayerPhase.Paused)

        // next arrives once
        assertTrue(controller.next())

        // previous arrives once
        assertTrue(controller.previous())

        // seek arrives once
        assertTrue(controller.updateSeekPosition(25_000L))
        assertTrue(controller.finishSeek())

        assertEquals(
            listOf(
                PlayerPortCommand.Play,
                PlayerPortCommand.Pause,
                PlayerPortCommand.Next,
                PlayerPortCommand.Previous,
                PlayerPortCommand.SeekTo(25_000L),
            ),
            port.recordedCommands,
        )
        controller.close()
    }

    @Test
    fun rapidDuplicateTapsAreThrottledAndEmptyOrNonRetryableErrorGatesCommands() {
        var nowMs = 1_000L
        val port = FakePlayerPort(playingSnapshot(phase = PlayerPhase.Paused))
        val controller = PlayerUiController(
            port = port,
            clockMs = { nowMs },
            commandThrottleMs = 250L,
        )
        controller.start()

        // Rapid double-tap on play before snapshot updates -> only first reaches port.
        assertTrue(controller.play())
        nowMs += 100L
        assertFalse(controller.play())
        assertEquals(listOf(PlayerPortCommand.Play), port.recordedCommands)

        // After throttle window expires, command is accepted again.
        nowMs += 200L
        assertTrue(controller.play())
        assertEquals(listOf(PlayerPortCommand.Play, PlayerPortCommand.Play), port.recordedCommands)

        // Rapid double-tap on next within throttle window -> only first reaches port.
        port.clearRecordedCommands()
        assertTrue(controller.next())
        nowMs += 50L
        assertFalse(controller.next())
        assertEquals(listOf(PlayerPortCommand.Next), port.recordedCommands)

        // Non-retryable REFUSED error blocks retry/play, while still permitting next/previous.
        port.clearRecordedCommands()
        port.failWith(PlayerError.REFUSED, Refusal.REGION)
        assertFalse(controller.retry())
        assertFalse(controller.play())
        assertFalse(controller.togglePlayPause())
        nowMs += 300L
        assertTrue(controller.next())
        assertEquals(listOf(PlayerPortCommand.Next), port.recordedCommands)

        // Retryable NETWORK error allows retry() -> dispatches play().
        port.clearRecordedCommands()
        port.failWith(PlayerError.NETWORK, Refusal.NETWORK)
        assertTrue(controller.retry())
        assertEquals(listOf(PlayerPortCommand.Play), port.recordedCommands)

        // Empty queue blocks all transport commands.
        port.clearRecordedCommands()
        port.emit(PlayerSnapshot())
        assertFalse(controller.play())
        assertFalse(controller.pause())
        assertFalse(controller.togglePlayPause())
        assertFalse(controller.next())
        assertFalse(controller.previous())
        assertFalse(controller.retry())
        assertTrue(port.recordedCommands.isEmpty())

        controller.close()
    }

    private class DelayedNotifyPlayerPort(
        initialSnapshot: PlayerSnapshot,
    ) : PlayerPort {
        private var currentSnapshot: PlayerSnapshot = initialSnapshot
        private val listeners = mutableListOf<(PlayerSnapshot) -> Unit>()
        private val commands = mutableListOf<PlayerPortCommand>()

        var onNext: (() -> Unit)? = null
        var onPrevious: (() -> Unit)? = null

        val recordedCommands: List<PlayerPortCommand>
            get() = commands.toList()

        override fun snapshot(): PlayerSnapshot = currentSnapshot

        override fun observe(listener: (PlayerSnapshot) -> Unit): AutoCloseable {
            listeners += listener
            listener(currentSnapshot)
            return AutoCloseable { listeners.remove(listener) }
        }

        override fun play() {
            commands += PlayerPortCommand.Play
        }

        override fun pause() {
            commands += PlayerPortCommand.Pause
        }

        override fun next() {
            commands += PlayerPortCommand.Next
            onNext?.invoke()
        }

        override fun previous() {
            commands += PlayerPortCommand.Previous
            onPrevious?.invoke()
        }

        override fun seekTo(positionMs: Long) {
            commands += PlayerPortCommand.SeekTo(positionMs)
        }

        override fun setRepeatMode(mode: RepeatMode) {
            commands += PlayerPortCommand.SetRepeatMode(mode)
        }

        override fun setShuffle(enabled: Boolean) {
            commands += PlayerPortCommand.SetShuffle(enabled)
        }

        fun setSnapshotSilently(snapshot: PlayerSnapshot) {
            currentSnapshot = snapshot
        }

        fun emit(snapshot: PlayerSnapshot) {
            if (snapshot == currentSnapshot) return
            currentSnapshot = snapshot
            listeners.toList().forEach { it(snapshot) }
        }
    }

    @Test
    fun staleGestureContinuedAfterTrackSwitchDispatchesZeroSeeksAndNewGestureOnBWorks() {
        val port = FakePlayerPort(playingSnapshot(entryId = entryA, trackInfo = trackA, positionMs = 10_000L, durationMs = 100_000L))
        val controller = PlayerUiController(port)
        controller.start()

        // Start gesture on track A (100s) and drag to 0.6 -> 60s.
        val gestureA = controller.beginSeekGesture(expectedEntryId = entryA)
        assertNotNull(gestureA)
        assertTrue(controller.updateSeekFraction(gestureA!!, 0.6f))
        assertTrue(controller.state.value.progress.isScrubbing)
        assertEquals(60_000L, controller.state.value.progress.positionMs)

        // Track switches directly to seekable B (90s, Playing), skipping/merging Preparing.
        port.emit(playingSnapshot(entryId = entryB, trackInfo = trackB, positionMs = 5_000L, durationMs = 90_000L))
        assertFalse(controller.state.value.progress.isScrubbing)
        assertEquals(entryB, controller.state.value.entryId)
        assertEquals(5_000L, controller.state.value.progress.positionMs)

        // Same gesture from A keeps moving to 0.7 and releases -> must be rejected with zero dispatch.
        assertFalse(controller.updateSeekFraction(gestureA, 0.7f))
        assertFalse(controller.updateSeekFraction(0.7f, expectedEntryId = entryA))
        assertFalse(controller.finishSeek(gestureA))
        assertFalse(controller.finishSeek(expectedEntryId = entryA))
        assertFalse(controller.state.value.progress.isScrubbing)
        assertEquals(5_000L, controller.state.value.progress.positionMs)
        assertTrue(port.recordedCommands.isEmpty())

        // Even if track later returns to entryA, the invalidated gestureA stays rejected.
        port.emit(playingSnapshot(entryId = entryA, trackInfo = trackA, positionMs = 12_000L, durationMs = 100_000L))
        assertFalse(controller.updateSeekFraction(gestureA, 0.7f))
        assertFalse(controller.finishSeek(gestureA))
        assertTrue(port.recordedCommands.isEmpty())

        // Back on B: starting a brand-new gesture on B dispatches SeekTo once.
        port.emit(playingSnapshot(entryId = entryB, trackInfo = trackB, positionMs = 5_000L, durationMs = 90_000L))
        val gestureB = controller.beginSeekGesture(expectedEntryId = entryB)
        assertNotNull(gestureB)
        assertTrue(controller.updateSeekFraction(gestureB!!, 0.5f))
        assertEquals(45_000L, controller.state.value.progress.positionMs)
        assertTrue(controller.finishSeek(gestureB))
        assertEquals(listOf(PlayerPortCommand.SeekTo(45_000L)), port.recordedCommands)

        controller.close()
    }

    @Test
    fun finishSeekReverifiesLivePortSnapshotBeforeDispatchWhenTrackSwitchedSilently() {
        val port = DelayedNotifyPlayerPort(
            playingSnapshot(entryId = entryA, trackInfo = trackA, positionMs = 10_000L, durationMs = 100_000L),
        )
        val controller = PlayerUiController(port)
        controller.start()

        // Drag on A (100s) to 0.6 -> 60s.
        val gestureA = controller.beginSeekGesture(expectedEntryId = entryA)
        assertNotNull(gestureA)
        assertTrue(controller.updateSeekFraction(gestureA!!, 0.6f))
        assertEquals(60_000L, controller.state.value.progress.positionMs)

        // Port silently switches current entry to seekable B (90s) before UI receives the frame.
        port.setSnapshotSilently(
            playingSnapshot(entryId = entryB, trackInfo = trackB, positionMs = 2_000L, durationMs = 90_000L),
        )
        assertEquals(entryA, controller.state.value.entryId)

        // Releasing drag checks live snapshot BEFORE dispatch -> rejects with zero seekTo and syncs to B.
        assertFalse(controller.finishSeek(gestureA))
        assertTrue(port.recordedCommands.isEmpty())
        assertEquals(entryB, controller.state.value.entryId)
        assertFalse(controller.state.value.progress.isScrubbing)
        assertEquals(2_000L, controller.state.value.progress.positionMs)

        // Same check for direct startSeek/finishSeek without explicit gesture when port loses seekability silently.
        assertTrue(controller.startSeek(30_000L))
        port.setSnapshotSilently(
            playingSnapshot(
                entryId = entryB,
                trackInfo = trackB,
                positionMs = 2_000L,
                durationMs = null,
                phase = PlayerPhase.Preparing,
            ),
        )
        assertFalse(controller.finishSeek())
        assertTrue(port.recordedCommands.isEmpty())

        // Once B is seekable again, a fresh gesture on B dispatches exactly once.
        port.emit(playingSnapshot(entryId = entryB, trackInfo = trackB, positionMs = 4_000L, durationMs = 90_000L))
        val gestureB = controller.beginSeekGesture(expectedEntryId = entryB)
        assertNotNull(gestureB)
        assertTrue(controller.updateSeekFraction(gestureB!!, 0.5f))
        assertTrue(controller.finishSeek(gestureB))
        assertEquals(listOf(PlayerPortCommand.SeekTo(45_000L)), port.recordedCommands)

        // Stale expectedEntryId cannot begin a gesture on B.
        assertNull(controller.beginSeekGesture(expectedEntryId = entryA))

        controller.close()
    }

    @Test
    fun skipThrottlePersistsAcrossEntrySwitchWhileOppositeDirectionRemainsIndependent() {
        var nowMs = 1_000L
        val port = FakePlayerPort(playingSnapshot(entryId = entryA, trackInfo = trackA))
        val controller = PlayerUiController(
            port = port,
            clockMs = { nowMs },
            commandThrottleMs = 250L,
        )
        controller.start()

        // First next() dispatches once, then B Preparing frame arrives.
        assertTrue(controller.next())
        port.emit(
            PlayerSnapshot(
                entryId = entryB,
                trackInfo = trackB,
                phase = PlayerPhase.Preparing,
            ),
        )
        assertEquals(entryB, controller.state.value.entryId)
        assertTrue(controller.state.value.controls.canSkipNext)

        // Second next() 50ms later is still inside NEXT's throttle window -> blocked.
        nowMs += 50L
        assertFalse(controller.next())
        assertEquals(listOf(PlayerPortCommand.Next), port.recordedCommands)

        // Opposite direction previous() is timed independently and dispatches immediately.
        assertTrue(controller.previous())
        assertEquals(
            listOf(PlayerPortCommand.Next, PlayerPortCommand.Previous),
            port.recordedCommands,
        )

        // Push A Preparing frame after previous(): second previous() 50ms later is throttled.
        port.emit(
            PlayerSnapshot(
                entryId = entryA,
                trackInfo = trackA,
                phase = PlayerPhase.Preparing,
            ),
        )
        nowMs += 50L
        assertFalse(controller.previous())

        // Once NEXT's 250ms window expires (1_000 + 250 = 1_250), next() dispatches again.
        nowMs = 1_250L
        assertTrue(controller.next())

        // Once PREVIOUS's 250ms window expires (1_050 + 250 = 1_300), previous() dispatches again.
        nowMs = 1_300L
        assertTrue(controller.previous())

        assertEquals(
            listOf(
                PlayerPortCommand.Next,
                PlayerPortCommand.Previous,
                PlayerPortCommand.Next,
                PlayerPortCommand.Previous,
            ),
            port.recordedCommands,
        )
        controller.close()
    }

    @Test
    fun skipThrottleHoldsWhenPortSwitchesEntrySynchronouslyInsideNextAndPrevious() {
        var nowMs = 1_000L
        val port = DelayedNotifyPlayerPort(playingSnapshot(entryId = entryA, trackInfo = trackA))
        port.onNext = {
            port.setSnapshotSilently(
                PlayerSnapshot(
                    entryId = entryB,
                    trackInfo = trackB,
                    phase = PlayerPhase.Preparing,
                ),
            )
        }
        port.onPrevious = {
            port.setSnapshotSilently(
                PlayerSnapshot(
                    entryId = entryA,
                    trackInfo = trackA,
                    phase = PlayerPhase.Preparing,
                ),
            )
        }
        val controller = PlayerUiController(
            port = port,
            clockMs = { nowMs },
            commandThrottleMs = 250L,
        )
        controller.start()

        // Synchronous switch inside port.next() updates snapshot to B Preparing during syncSnapshotAfterCommand().
        assertTrue(controller.next())
        assertEquals(entryB, controller.state.value.entryId)

        // Rapid second next() 50ms later must still be throttled.
        nowMs += 50L
        assertFalse(controller.next())
        assertEquals(listOf(PlayerPortCommand.Next), port.recordedCommands)

        // Opposite direction previous() is unaffected and switches synchronously back to A Preparing.
        assertTrue(controller.previous())
        assertEquals(entryA, controller.state.value.entryId)
        nowMs += 50L
        assertFalse(controller.previous())

        // After window expires, next() succeeds again.
        nowMs = 1_250L
        assertTrue(controller.next())
        assertEquals(
            listOf(PlayerPortCommand.Next, PlayerPortCommand.Previous, PlayerPortCommand.Next),
            port.recordedCommands,
        )
        controller.close()
    }

    @Test
    fun busyPhasePrimaryButtonThrottlesRepeatedPauseAndResetsOnEntryOrPhaseChange() {
        var nowMs = 1_000L
        val port = FakePlayerPort(
            PlayerSnapshot(
                entryId = entryA,
                trackInfo = trackA,
                phase = PlayerPhase.Preparing,
            ),
        )
        val controller = PlayerUiController(
            port = port,
            clockMs = { nowMs },
            commandThrottleMs = 250L,
        )
        controller.start()

        // Rapid double-tap on primary button in Preparing sends Pause only once within window.
        assertTrue(controller.state.value.controls.isBusy)
        assertTrue(controller.togglePlayPause())
        nowMs += 80L
        assertFalse(controller.togglePlayPause())
        assertEquals(listOf(PlayerPortCommand.Pause), port.recordedCommands)

        // After throttle window expires in same phase, Pause is allowed again.
        nowMs += 200L
        assertTrue(controller.togglePlayPause())
        assertEquals(listOf(PlayerPortCommand.Pause, PlayerPortCommand.Pause), port.recordedCommands)

        // Switching to track B Preparing resets pause throttle immediately so B can be paused.
        port.emit(
            PlayerSnapshot(
                entryId = entryB,
                trackInfo = trackB,
                phase = PlayerPhase.Preparing,
            ),
        )
        nowMs += 50L
        assertTrue(controller.togglePlayPause())
        assertEquals(
            listOf(PlayerPortCommand.Pause, PlayerPortCommand.Pause, PlayerPortCommand.Pause),
            port.recordedCommands,
        )
        controller.close()
    }

    @Test
    fun previewLyricsInjectionAndToggleWorkWithoutSyncEngine() {
        val port = FakePlayerPort.samplePlaying()
        val controller = PlayerUiController(port)

        assertFalse(controller.state.value.lyrics.hasLyrics)
        assertEquals("暂无歌词", controller.state.value.lyrics.emptyLabel)

        controller.setPreviewLyrics(listOf("  第一行歌词  ", "", "   ", "第二行歌词"))
        assertTrue(controller.state.value.lyrics.hasLyrics)
        assertEquals(listOf("第一行歌词", "第二行歌词"), controller.state.value.lyrics.lines)
        assertFalse(controller.state.value.lyrics.isExpanded)

        controller.toggleLyricsPreview()
        assertTrue(controller.state.value.lyrics.isExpanded)

        controller.setPreviewLyricLines(
            listOf(
                LyricLine(startMs = 1_000L, text = "结构化歌词甲", words = Snapshot(emptyList())),
                LyricLine(startMs = 5_000L, text = "结构化歌词乙", words = Snapshot(emptyList())),
            ),
        )
        assertEquals(listOf("结构化歌词甲", "结构化歌词乙"), controller.state.value.lyrics.lines)
    }
}
