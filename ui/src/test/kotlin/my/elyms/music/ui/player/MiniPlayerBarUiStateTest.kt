package my.elyms.music.ui.player

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.ui.theme.FilmAura
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerBarUiStateTest {

    private val entryId: UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val trackInfo = PlayerTrackInfo(
        trackId = 42L,
        mediaId = "media_42",
        title = "夜航船",
        artist = "林川",
        album = "潮汐纪",
        coverKey = "cover_42",
    )

    @Test
    fun rhythmStopsOnPauseAndClearAndFilmColorFollowsTrackAcrossQueueEntries() {
        val current = PlayerSnapshot(entryId = entryId, trackInfo = trackInfo, phase = PlayerPhase.Playing)
        val playing = mapPlayerUiState(current).toMiniPlayerBarUiState()
        assertTrue(playing.visible)
        assertTrue(playing.animateRhythm)
        assertEquals(FilmAura.forSong("42"), playing.aura)

        val duplicate = current.copy(entryId = UUID(0L, 1L), phase = PlayerPhase.Paused)
        val paused = mapPlayerUiState(duplicate).toMiniPlayerBarUiState()
        assertTrue(paused.visible)
        assertFalse(paused.animateRhythm)
        assertEquals(playing.aura, paused.aura)

        val next = current.copy(trackInfo = trackInfo.copy(trackId = 43L))
        assertEquals(FilmAura.forSong("43"), mapPlayerUiState(next).toMiniPlayerBarUiState().aura)
        val cleared = PlayerUiState().toMiniPlayerBarUiState()
        assertFalse(cleared.visible)
        assertFalse(cleared.animateRhythm)
    }

    @Test
    fun emptyOrNoEntryStatesHideMiniPlayerBar() {
        val emptyUi = mapPlayerUiState(
            PlayerSnapshot(entryId = null, phase = PlayerPhase.Idle),
        )
        assertFalse(emptyUi.toMiniPlayerBarUiState().visible)

        val awaitingItemUi = mapPlayerUiState(
            PlayerSnapshot(entryId = null, phase = PlayerPhase.Preparing),
        )
        assertFalse(awaitingItemUi.toMiniPlayerBarUiState().visible)

        val pendingQueueUi = mapPlayerUiState(
            PlayerSnapshot(entryId = null, phase = PlayerPhase.Idle),
            hasPendingQueue = true,
        )
        assertFalse(pendingQueueUi.toMiniPlayerBarUiState().visible)

        val errorWithoutEntryUi = mapPlayerUiState(
            PlayerSnapshot(
                entryId = null,
                phase = PlayerPhase.Error,
                error = PlayerError.NETWORK,
            ),
        )
        assertFalse(errorWithoutEntryUi.toMiniPlayerBarUiState().visible)

        // Guard against inconsistent synthetic PlayerUiState with entryId but Empty content.
        val syntheticEmpty = PlayerUiState(
            entryId = entryId,
            contentState = PlayerContentState.Empty(),
        )
        assertFalse(syntheticEmpty.toMiniPlayerBarUiState().visible)
    }

    @Test
    fun activeEntryProjectsTrackMetadataControlsAndDeterminateProgress() {
        val ui = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                positionMs = 30_000L,
                durationMs = 150_000L,
                quality = Quality.SQ,
                availability = Availability.Full(Quality.SQ, reason = null),
            ),
        )

        val mini = ui.toMiniPlayerBarUiState()

        assertTrue(mini.visible)
        assertEquals(entryId, mini.entryId)
        assertEquals("夜航船", mini.title)
        assertEquals("林川", mini.artist)
        assertEquals("cover_42", mini.coverKey)
        assertFalse(mini.isPreview)
        assertNull(mini.previewBadgeLabel)
        assertTrue(mini.isPlaying)
        assertFalse(mini.isBusy)
        assertTrue(mini.canTogglePlayPause)
        val progress = mini.progress as MiniPlayerProgress.Determinate
        assertEquals(0.2f, progress.fraction, 0.0001f)
    }

    @Test
    fun missingMetadataUsesFallbackLabelsWhileStayingVisible() {
        val ui = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = null,
                phase = PlayerPhase.Paused,
                positionMs = 10_000L,
                durationMs = 100_000L,
            ),
        )

        val mini = ui.toMiniPlayerBarUiState()

        assertTrue(mini.visible)
        assertEquals(UNKNOWN_TRACK_TITLE, mini.title)
        assertEquals(UNKNOWN_ARTIST_NAME, mini.artist)
        assertNull(mini.coverKey)
        assertFalse(mini.isPlaying)
        assertTrue(mini.canTogglePlayPause)
    }

    @Test
    fun unknownOrZeroDurationUsesIndeterminateProgress() {
        val unknownDurationUi = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Preparing,
                positionMs = 0L,
                durationMs = null,
            ),
        )
        val preparingMini = unknownDurationUi.toMiniPlayerBarUiState()
        assertTrue(preparingMini.visible)
        assertTrue(preparingMini.isBusy)
        assertTrue(preparingMini.canTogglePlayPause)
        assertEquals(MiniPlayerProgress.Indeterminate, preparingMini.progress)

        val zeroDurationUi = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                positionMs = 5_000L,
                durationMs = 0L,
            ),
        )
        assertEquals(
            MiniPlayerProgress.Indeterminate,
            zeroDurationUi.toMiniPlayerBarUiState().progress,
        )
    }

    @Test
    fun previewBadgeMatchesPlayerScreenSemanticsAcrossContentLoadingAndError() {
        val previewPlaying = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
                positionMs = 6_000L,
                durationMs = 30_000L,
            ),
        ).toMiniPlayerBarUiState()

        assertTrue(previewPlaying.visible)
        assertTrue(previewPlaying.isPreview)
        assertEquals(PREVIEW_BADGE_LABEL, previewPlaying.previewBadgeLabel)
        assertEquals(
            0.2f,
            (previewPlaying.progress as MiniPlayerProgress.Determinate).fraction,
            0.0001f,
        )

        val previewBuffering = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Buffering,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
                positionMs = 0L,
                durationMs = null,
            ),
        ).toMiniPlayerBarUiState()
        assertTrue(previewBuffering.visible)
        assertTrue(previewBuffering.isPreview)
        assertEquals(PREVIEW_BADGE_LABEL, previewBuffering.previewBadgeLabel)
        assertEquals(MiniPlayerProgress.Indeterminate, previewBuffering.progress)

        // Consistent with PlayerContent: error state suppresses preview badge.
        val errorWithEntry = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Error,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
                error = PlayerError.NETWORK,
            ),
        ).toMiniPlayerBarUiState()
        assertTrue(errorWithEntry.visible)
        assertFalse(errorWithEntry.isPreview)
        assertNull(errorWithEntry.previewBadgeLabel)
        assertTrue(errorWithEntry.canTogglePlayPause)

        val nonRetryableError = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Error,
                availability = Availability.Blocked(Refusal.REGION),
                error = PlayerError.REFUSED,
            ),
        ).toMiniPlayerBarUiState()
        assertTrue(nonRetryableError.visible)
        assertFalse(nonRetryableError.canTogglePlayPause)
    }

    @Test
    fun derivesFromSharedPlayerUiControllerWithoutExtraSubscription() {
        val port = FakePlayerPort(PlayerSnapshot(entryId = null, phase = PlayerPhase.Idle))
        val controller = PlayerUiController(port)
        controller.start()

        assertEquals(1, port.activeObserverCount)
        assertFalse(controller.state.value.toMiniPlayerBarUiState().visible)

        port.emit(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                availability = Availability.Preview(startMs = 10_000L, endMs = 40_000L),
                positionMs = 15_000L,
                durationMs = 30_000L,
            ),
        )
        val playingMini = controller.state.value.toMiniPlayerBarUiState()
        assertTrue(playingMini.visible)
        assertTrue(playingMini.isPlaying)
        assertTrue(playingMini.isPreview)
        assertEquals(PREVIEW_BADGE_LABEL, playingMini.previewBadgeLabel)
        assertEquals(0.5f, (playingMini.progress as MiniPlayerProgress.Determinate).fraction, 0.0001f)
        assertEquals(1, port.activeObserverCount)

        // Clearing current entry hides the mini bar again.
        port.emit(PlayerSnapshot(entryId = null, phase = PlayerPhase.Idle))
        assertFalse(controller.state.value.toMiniPlayerBarUiState().visible)

        controller.close()
        assertEquals(0, port.activeObserverCount)
    }
}
