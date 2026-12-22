package my.elyms.music.ui.player

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
