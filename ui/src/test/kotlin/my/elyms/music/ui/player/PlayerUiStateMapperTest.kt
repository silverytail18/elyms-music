package my.elyms.music.ui.player

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Downgrade
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUiStateMapperTest {

    private data class ErrorCase(
        val error: PlayerError?,
        val availability: Availability,
        val expectedError: PlayerError,
        val expectedKey: PlayerMessageKey,
        val expectedRetryable: Boolean,
    )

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
    fun emptyQueueMapsToEmptyStateAndPreservesModeSettings() {
        val snapshot = PlayerSnapshot(
            entryId = null,
            trackInfo = null,
            phase = PlayerPhase.Idle,
            positionMs = 0L,
            durationMs = null,
            repeatMode = RepeatMode.ALL,
            shuffle = true,
        )

        val ui = mapPlayerUiState(snapshot)

        assertTrue(ui.contentState is PlayerContentState.Empty)
        assertEquals(
            PlayerMessageKey.EMPTY_QUEUE,
            (ui.contentState as PlayerContentState.Empty).messageKey,
        )
        assertNull(ui.entryId)
        assertEquals(RepeatMode.ALL, ui.mode.repeatMode)
        assertEquals("列表循环", ui.mode.repeatLabel)
        assertTrue(ui.mode.shuffle)
        assertFalse(ui.controls.isPlaying)
        assertFalse(ui.controls.canTogglePlayPause)
        assertFalse(ui.controls.canPlay)
        assertFalse(ui.controls.canPause)
        assertFalse(ui.controls.canSkipNext)
        assertFalse(ui.controls.canSkipPrevious)
        assertFalse(ui.controls.canRetry)
        assertFalse(ui.progress.seekEnabled)
        assertNull(ui.progress.durationMs)
        assertEquals(0f, ui.progress.progressFraction, 0.0001f)
        assertEquals(UNKNOWN_DURATION_LABEL, ui.progress.formattedDuration)
    }

    @Test
    fun loadingStatesDistinguishAwaitingItemPreparingAndBuffering() {
        // 1) No current entry yet while queue/playback is loading.
        val awaitingPreparing = mapPlayerUiState(
            PlayerSnapshot(entryId = null, phase = PlayerPhase.Preparing),
        )
        val awaitingPendingFlag = mapPlayerUiState(
            PlayerSnapshot(entryId = null, phase = PlayerPhase.Idle),
            hasPendingQueue = true,
        )
        for (ui in listOf(awaitingPreparing, awaitingPendingFlag)) {
            val loading = ui.contentState as PlayerContentState.Loading
            assertEquals(PlayerLoadingKind.AwaitingItem, loading.kind)
            assertEquals(PlayerMessageKey.LOADING_QUEUE, loading.messageKey)
            assertNull(loading.content)
            assertFalse(ui.controls.canTogglePlayPause)
            assertFalse(ui.controls.canSkipNext)
            assertFalse(ui.progress.seekEnabled)
        }

        // 2) Active entry in Preparing.
        val preparingUi = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Preparing,
                positionMs = 0L,
                durationMs = null,
            ),
        )
        val preparingState = preparingUi.contentState as PlayerContentState.Loading
        assertEquals(PlayerLoadingKind.Preparing, preparingState.kind)
        assertEquals(PlayerMessageKey.PREPARING_TRACK, preparingState.messageKey)
        assertNotNull(preparingState.content)
        assertEquals("夜航船", preparingState.content!!.title)
        assertTrue(preparingUi.controls.isBusy)
        assertTrue(preparingUi.controls.canPause)
        assertFalse(preparingUi.controls.canPlay)
        assertTrue(preparingUi.controls.canSkipNext)
        assertTrue(preparingUi.controls.canSkipPrevious)
        assertFalse(preparingUi.progress.seekEnabled)

        // 3) Active entry in Buffering with known duration.
        val bufferingUi = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Buffering,
                positionMs = 12_000L,
                durationMs = 120_000L,
                quality = Quality.HQ,
                availability = Availability.Full(Quality.HQ, null),
            ),
        )
        val bufferingState = bufferingUi.contentState as PlayerContentState.Loading
        assertEquals(PlayerLoadingKind.Buffering, bufferingState.kind)
        assertEquals(PlayerMessageKey.BUFFERING_TRACK, bufferingState.messageKey)
        assertEquals(Quality.HQ, bufferingState.content!!.qualityBadge!!.quality)
        assertTrue(bufferingUi.controls.isBusy)
        assertTrue(bufferingUi.controls.canPause)
        assertTrue(bufferingUi.progress.seekEnabled)
        assertEquals(0.1f, bufferingUi.progress.progressFraction, 0.0001f)
    }

    @Test
    fun contentPhasesMapIsPlayingAndSeekabilityAccurately() {
        val base = PlayerSnapshot(
            entryId = entryId,
            trackInfo = trackInfo,
            positionMs = 30_000L,
            durationMs = 150_000L,
            quality = Quality.SQ,
            availability = Availability.Full(Quality.SQ, reason = null),
        )

        val idleWithEntry = mapPlayerUiState(base.copy(phase = PlayerPhase.Idle, durationMs = null, positionMs = 0L))
        assertTrue(idleWithEntry.contentState is PlayerContentState.Content)
        assertFalse(idleWithEntry.controls.isPlaying)
        assertTrue(idleWithEntry.controls.canPlay)
        assertFalse(idleWithEntry.progress.seekEnabled)

        val ready = mapPlayerUiState(base.copy(phase = PlayerPhase.Ready))
        assertTrue(ready.contentState is PlayerContentState.Content)
        assertFalse(ready.controls.isPlaying) // Ready != Playing per contract
        assertTrue(ready.controls.canPlay)
        assertTrue(ready.progress.seekEnabled)

        val playing = mapPlayerUiState(base.copy(phase = PlayerPhase.Playing))
        assertTrue(playing.contentState is PlayerContentState.Content)
        assertTrue(playing.controls.isPlaying)
        assertTrue(playing.controls.canPause)
        assertFalse(playing.controls.canPlay)
        assertTrue(playing.progress.seekEnabled)
        assertEquals(0.2f, playing.progress.progressFraction, 0.0001f)

        val paused = mapPlayerUiState(base.copy(phase = PlayerPhase.Paused))
        assertTrue(paused.contentState is PlayerContentState.Content)
        assertFalse(paused.controls.isPlaying)
        assertTrue(paused.controls.canPlay)
        assertTrue(paused.progress.seekEnabled)

        val ended = mapPlayerUiState(base.copy(phase = PlayerPhase.Ended, durationMs = null, positionMs = 0L))
        assertTrue(ended.contentState is PlayerContentState.Content)
        assertFalse(ended.controls.isPlaying)
        assertTrue(ended.controls.canPlay)
        assertFalse(ended.progress.seekEnabled)
    }

    @Test
    fun missingTrackInfoFallsBackToSafePlaceholdersWithoutDisablingControls() {
        val ui = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = null,
                phase = PlayerPhase.Playing,
                positionMs = 5_000L,
                durationMs = 100_000L,
            ),
        )

        val content = (ui.contentState as PlayerContentState.Content).content
        assertEquals(UNKNOWN_TRACK_TITLE, content.title)
        assertEquals(UNKNOWN_ARTIST_NAME, content.artist)
        assertNull(content.album)
        assertNull(content.coverKey)
        assertFalse(content.hasMetadata)
        assertTrue(ui.controls.isPlaying)
        assertTrue(ui.controls.canTogglePlayPause)
        assertTrue(ui.controls.canSkipNext)
        assertTrue(ui.controls.canSkipPrevious)
    }

    @Test
    fun qualityBadgeCapsAtSqPreservesDowngradeAndIsHiddenForPreview() {
        val cases = listOf(
            Quality.STANDARD to "标准",
            Quality.HQ to "HQ",
            Quality.SQ to "SQ",
        )
        for ((quality, expectedLabel) in cases) {
            val ui = mapPlayerUiState(
                PlayerSnapshot(
                    entryId = entryId,
                    trackInfo = trackInfo,
                    phase = PlayerPhase.Playing,
                    quality = quality,
                    availability = Availability.Full(quality, Downgrade.ACCOUNT_LIMIT),
                    durationMs = 200_000L,
                ),
            )
            val badge = (ui.contentState as PlayerContentState.Content).content.qualityBadge
            assertNotNull(badge)
            assertEquals(quality, badge!!.quality)
            assertEquals(expectedLabel, badge.label)
            assertTrue(badge.isDowngraded)
            assertEquals(Downgrade.ACCOUNT_LIMIT, badge.downgradeReason)
        }

        // Preview must never show a quality badge even if quality field were non-null.
        val previewUi = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                quality = Quality.SQ,
                availability = Availability.Preview(20_000L, 50_000L),
                positionMs = 3_000L,
                durationMs = 30_000L,
            ),
        )
        assertNull((previewUi.contentState as PlayerContentState.Content).content.qualityBadge)
    }

    @Test
    fun previewWindowMapsClipProgressWholeTrackCursorAndOptionalFullTrackHighlight() {
        val previewSnapshot = PlayerSnapshot(
            entryId = entryId,
            trackInfo = trackInfo,
            phase = PlayerPhase.Playing,
            availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
            positionMs = 3_000L,
            durationMs = 30_000L,
        )

        // Default clip-only mode (PlayerSnapshot carries clip durationMs, no fullTrackDurationMs).
        val clipMode = mapPlayerUiState(previewSnapshot)
        assertTrue(clipMode.progress.isPreview)
        assertTrue(clipMode.progress.seekEnabled)
        assertEquals(0.1f, clipMode.progress.progressFraction, 0.0001f)
        assertEquals(0.1f, clipMode.progress.sliderFraction, 0.0001f)
        val clipWindow = clipMode.progress.previewWindow!!
        assertEquals(20_000L, clipWindow.startMs)
        assertEquals(50_000L, clipWindow.endMs)
        assertEquals(23_000L, clipWindow.trackPositionMs)
        assertEquals(0f, clipWindow.highlightStartFraction, 0.0001f)
        assertEquals(1f, clipWindow.highlightEndFraction, 0.0001f)
        assertEquals(PREVIEW_BADGE_LABEL, clipWindow.label)
        assertEquals("00:20 - 00:50", clipWindow.rangeLabel)

        // Optional whole-track duration projection highlights [startMs, endMs] inside full track.
        val wholeTrackMode = mapPlayerUiState(previewSnapshot, fullTrackDurationMs = 200_000L)
        val wholeWindow = wholeTrackMode.progress.previewWindow!!
        assertEquals(0.1f, wholeWindow.highlightStartFraction, 0.0001f)
        assertEquals(0.25f, wholeWindow.highlightEndFraction, 0.0001f)
        assertEquals(0.115f, wholeWindow.trackCursorFraction, 0.0001f)
        assertEquals(0.115f, wholeTrackMode.progress.sliderFraction, 0.0001f)
    }

    @Test
    fun errorClassificationMapsSafeMessageKeysAndRetryabilityStrictly() {
        val cases = listOf(
            ErrorCase(
                error = PlayerError.NETWORK,
                availability = Availability.Blocked(Refusal.NETWORK),
                expectedError = PlayerError.NETWORK,
                expectedKey = PlayerMessageKey.ERROR_NETWORK,
                expectedRetryable = true,
            ),
            ErrorCase(
                error = PlayerError.REFUSED,
                availability = Availability.Blocked(Refusal.REGION),
                expectedError = PlayerError.REFUSED,
                expectedKey = PlayerMessageKey.ERROR_REFUSED_REGION,
                expectedRetryable = false,
            ),
            ErrorCase(
                error = PlayerError.REFUSED,
                availability = Availability.Blocked(Refusal.PAYMENT),
                expectedError = PlayerError.REFUSED,
                expectedKey = PlayerMessageKey.ERROR_REFUSED_PAYMENT,
                expectedRetryable = false,
            ),
            ErrorCase(
                error = PlayerError.REFUSED,
                availability = Availability.Blocked(Refusal.REMOVED),
                expectedError = PlayerError.REFUSED,
                expectedKey = PlayerMessageKey.ERROR_REFUSED_REMOVED,
                expectedRetryable = false,
            ),
            ErrorCase(
                error = PlayerError.REFUSED,
                availability = Availability.Blocked(Refusal.UNKNOWN),
                expectedError = PlayerError.REFUSED,
                expectedKey = PlayerMessageKey.ERROR_REFUSED,
                expectedRetryable = false,
            ),
            ErrorCase(
                error = PlayerError.DECRYPTION,
                availability = Availability.Blocked(Refusal.UNKNOWN),
                expectedError = PlayerError.DECRYPTION,
                expectedKey = PlayerMessageKey.ERROR_DECRYPTION,
                expectedRetryable = false,
            ),
            ErrorCase(
                error = PlayerError.DECODE,
                availability = Availability.Blocked(Refusal.UNKNOWN),
                expectedError = PlayerError.DECODE,
                expectedKey = PlayerMessageKey.ERROR_DECODE,
                expectedRetryable = false,
            ),
            ErrorCase(
                error = PlayerError.UNKNOWN,
                availability = Availability.Blocked(Refusal.UNKNOWN),
                expectedError = PlayerError.UNKNOWN,
                expectedKey = PlayerMessageKey.ERROR_UNKNOWN,
                expectedRetryable = false,
            ),
            ErrorCase(
                error = null,
                availability = Availability.Blocked(Refusal.UNKNOWN),
                expectedError = PlayerError.UNKNOWN,
                expectedKey = PlayerMessageKey.ERROR_UNKNOWN,
                expectedRetryable = false,
            ),
        )

        for (case in cases) {
            val ui = mapPlayerUiState(
                PlayerSnapshot(
                    entryId = entryId,
                    trackInfo = trackInfo,
                    phase = PlayerPhase.Error,
                    availability = case.availability,
                    error = case.error,
                ),
            )
            val errState = ui.contentState as PlayerContentState.Error
            assertEquals(case.expectedError, errState.error)
            assertEquals(case.expectedKey, errState.messageKey)
            assertEquals(case.expectedRetryable, errState.canRetry)
            assertEquals(case.expectedRetryable, ui.controls.canRetry)
            assertEquals(case.expectedRetryable, ui.controls.canPlay)
            assertFalse(ui.progress.seekEnabled)
            assertTrue(playerMessageText(errState.messageKey).isNotBlank())
        }
    }

    @Test
    fun blockedUnconfirmedWithoutErrorPhaseIsNotMappedToError() {
        val ui = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Ready,
                availability = Availability.Blocked(Refusal.UNCONFIRMED),
            ),
        )

        assertTrue(ui.contentState is PlayerContentState.Content)
        assertFalse(ui.controls.canRetry)
    }

    @Test
    fun unknownOrZeroDurationDisablesSeekAndShowsStaticProgress() {
        val unknownDuration = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                positionMs = 15_000L,
                durationMs = null,
            ),
        )
        assertFalse(unknownDuration.progress.seekEnabled)
        assertEquals(0f, unknownDuration.progress.progressFraction, 0.0001f)
        assertEquals("00:15", unknownDuration.progress.formattedPosition)
        assertEquals(UNKNOWN_DURATION_LABEL, unknownDuration.progress.formattedDuration)

        val zeroDuration = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                positionMs = 5_000L,
                durationMs = 0L,
            ),
        )
        assertFalse(zeroDuration.progress.seekEnabled)
        assertNull(zeroDuration.progress.durationMs)
        assertEquals(0f, zeroDuration.progress.progressFraction, 0.0001f)
        assertEquals(UNKNOWN_DURATION_LABEL, zeroDuration.progress.formattedDuration)

        // Preview with unknown clip duration stays in preview mode but disables seeking.
        val previewUnknownDuration = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Playing,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
                positionMs = 3_000L,
                durationMs = null,
            ),
        )
        assertTrue(previewUnknownDuration.progress.isPreview)
        assertFalse(previewUnknownDuration.progress.seekEnabled)

        // Error phase disables seeking even when snapshot carries a positive durationMs.
        val errorWithPositiveDuration = mapPlayerUiState(
            PlayerSnapshot(
                entryId = entryId,
                trackInfo = trackInfo,
                phase = PlayerPhase.Error,
                positionMs = 10_000L,
                durationMs = 120_000L,
                error = PlayerError.NETWORK,
            ),
        )
        assertFalse(errorWithPositiveDuration.progress.seekEnabled)
        assertEquals(120_000L, errorWithPositiveDuration.progress.durationMs)
    }

    @Test
    fun repeatModeCycleOrderAndDurationFormattingFollowContract() {
        assertEquals(RepeatMode.ALL, nextRepeatMode(RepeatMode.OFF))
        assertEquals(RepeatMode.ONE, nextRepeatMode(RepeatMode.ALL))
        assertEquals(RepeatMode.OFF, nextRepeatMode(RepeatMode.ONE))

        assertEquals(UNKNOWN_DURATION_LABEL, formatDurationMs(null))
        assertEquals(UNKNOWN_DURATION_LABEL, formatDurationMs(-100L))
        assertEquals("00:00", formatDurationMs(0L))
        assertEquals("00:03", formatDurationMs(3_000L))
        assertEquals("01:05", formatDurationMs(65_000L))
        assertEquals("1:01:01", formatDurationMs(3_661_000L))
    }
}
