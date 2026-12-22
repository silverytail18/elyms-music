@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.ui.lyrics

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.LyricsDocument
import my.elyms.music.domain.LyricsError
import my.elyms.music.domain.LyricsResult
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.TimedLine
import my.elyms.music.domain.TimedWord
import my.elyms.music.ui.player.FakePlayerPort
import my.elyms.music.ui.player.PlayerPortCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsUiControllerTest {

    private val scopeGen1 = AccountScope("account-a", 1L)
    private val scopeGen2 = AccountScope("account-a", 2L)

    private val entryA: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val entryB: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val entryADuplicate: UUID = UUID.fromString("33333333-3333-3333-3333-333333333333")

    private val trackA = PlayerTrackInfo(
        trackId = 101L,
        mediaId = "media_101",
        title = "曲目甲",
        artist = "歌手甲",
        coverKey = "cover_101",
    )
    private val trackB = PlayerTrackInfo(
        trackId = 202L,
        mediaId = "media_202",
        title = "曲目乙",
        artist = "歌手乙",
        coverKey = "cover_202",
    )

    private fun playingSnapshot(
        entryId: UUID = entryA,
        trackInfo: PlayerTrackInfo? = trackA,
        positionMs: Long = 2_000L,
        durationMs: Long? = 180_000L,
        phase: PlayerPhase = PlayerPhase.Playing,
        availability: Availability = Availability.Full(Quality.SQ, null),
        error: PlayerError? = null,
    ): PlayerSnapshot = PlayerSnapshot(
        entryId = entryId,
        trackInfo = trackInfo,
        phase = phase,
        positionMs = positionMs,
        durationMs = durationMs,
        quality = if (availability is Availability.Full) availability.requested else null,
        availability = availability,
        error = error,
    )

    private fun threeTrackDoc(
        scope: AccountScope = scopeGen1,
        trackId: Long = trackA.trackId,
    ): LyricsDocument = LyricsDocument(
        scope = scope,
        trackId = trackId,
        original = Snapshot(
            listOf(
                LyricLine(
                    startMs = 1_000L,
                    text = "第一句词",
                    words = Snapshot(
                        listOf(
                            TimedWord(1_000L, 1_500L, "第一"),
                            TimedWord(1_500L, 2_000L, "句词"),
                        ),
                    ),
                ),
                LyricLine(
                    startMs = 5_000L,
                    text = "第二句词",
                    words = Snapshot(
                        listOf(
                            TimedWord(5_000L, 6_000L, "第二句词"),
                        ),
                    ),
                ),
            ),
        ),
        translation = Snapshot(
            listOf(
                TimedLine(1_200L, "First translated line"),
                TimedLine(4_800L, "Second translated line"),
                TimedLine(9_000L, "Third translated line"),
            ),
        ),
        romanization = Snapshot(
            listOf(
                TimedLine(1_000L, "di yi ju ci"),
            ),
        ),
    )

    @Test
    fun mapsAllFourContractStatesPlusLoadingAndEmptyAndRetryableFlags() = runTest {
        val playerPort = FakePlayerPort(PlayerSnapshot())
        val pending = CompletableDeferred<LyricsResult>()
        val lyricsPort = FakeLyricsPort()
        val nowMs = 1_000L

        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
            clockMs = { nowMs },
        )
        controller.start()

        // Empty queue -> Empty state with zero LyricsPort requests
        assertTrue(controller.state.value.body is LyricsBodyState.Empty)
        assertTrue(lyricsPort.recordedRequests.isEmpty())

        // Loading while fetch in flight
        lyricsPort.handler = { _, _ -> pending.await() }
        playerPort.emit(playingSnapshot(entryId = entryA, trackInfo = trackA))
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        // Complete -> Available
        pending.complete(LyricsResult.Available(threeTrackDoc(scopeGen1, trackA.trackId)))
        runCurrent()
        val available = controller.state.value.body as LyricsBodyState.Available
        assertEquals(trackA.trackId, available.trackId)
        assertEquals(2, available.lines.size)
        assertFalse(available.lines.first().toString().contains("第一句词"))

        // Switch to NoLyrics track
        lyricsPort.handler = null
        lyricsPort.setResult(trackB.trackId, LyricsResult.NoLyrics)
        playerPort.emit(playingSnapshot(entryId = entryB, trackInfo = trackB))
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.NoLyrics)

        // Switch to Instrumental track
        val entryInst = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val trackInst = trackB.copy(trackId = 303L, title = "纯音乐样本")
        lyricsPort.setResult(trackInst.trackId, LyricsResult.Instrumental)
        playerPort.emit(playingSnapshot(entryId = entryInst, trackInfo = trackInst))
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Instrumental)

        // Verify all Failed error kinds and retryable gates
        val allErrors = listOf(
            LyricsError.NETWORK to true,
            LyricsError.REGION_DENIED to false,
            LyricsError.CHALLENGE_STOPPED to false,
            LyricsError.EXPIRED to false,
            LyricsError.SCHEMA_CHANGED to false,
            LyricsError.NEEDS_REVIEW to false,
            LyricsError.UNKNOWN to false,
        )
        allErrors.forEachIndexed { idx, (error, expectedRetryable) ->
            val errEntry = UUID(0L, 100L + idx)
            val errTrack = trackB.copy(trackId = 400L + idx)
            lyricsPort.setResult(errTrack.trackId, LyricsResult.Failed(error))
            playerPort.emit(playingSnapshot(entryId = errEntry, trackInfo = errTrack))
            runCurrent()
            val failed = controller.state.value.body as LyricsBodyState.Failed
            assertEquals(error, failed.error)
            assertEquals("Retryable mismatch for $error", expectedRetryable, failed.canRetry)
        }

        // Unexpected throwable maps to safe copy without leaking internal exception message
        val boomEntry = UUID(0L, 999L)
        val boomTrack = trackB.copy(trackId = 999L)
        lyricsPort.handler = { _, _ -> throw IllegalStateException("secret_token=abc123") }
        playerPort.emit(playingSnapshot(entryId = boomEntry, trackInfo = boomTrack))
        runCurrent()
        val failedUnknown = controller.state.value.body as LyricsBodyState.Failed
        assertEquals(LyricsError.UNKNOWN, failedUnknown.error)
        assertFalse(failedUnknown.canRetry)
        assertFalse(lyricsMessageText(failedUnknown.messageKey).contains("secret_token"))

        controller.close()
        assertEquals(0, playerPort.activeObserverCount)
    }

    @Test
    fun trackSwitchAndDuplicateEntryIsolateLateResponsesWithZeroLeakage() = runTest {
        val deferredA = CompletableDeferred<LyricsResult>()
        val deferredB = CompletableDeferred<LyricsResult>()
        val deferredADup = CompletableDeferred<LyricsResult>()

        val callCountByTrack = mutableMapOf<Long, Int>()
        val lyricsPort = FakeLyricsPort(
            handler = { _, trackId ->
                val count = (callCountByTrack[trackId] ?: 0) + 1
                callCountByTrack[trackId] = count
                when {
                    trackId == trackA.trackId && count == 1 -> deferredA.await()
                    trackId == trackB.trackId -> deferredB.await()
                    else -> deferredADup.await()
                }
            },
        )
        val playerPort = FakePlayerPort(playingSnapshot(entryId = entryA, trackInfo = trackA))
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
        )
        controller.start()
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        // Switch to track B before track A finishes -> immediately cancels A and stays Loading for B
        playerPort.emit(playingSnapshot(entryId = entryB, trackInfo = trackB))
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        // Complete B -> Available for B
        val docB = LyricsDocument(
            scope = scopeGen1,
            trackId = trackB.trackId,
            original = Snapshot(listOf(LyricLine(500L, "曲目乙歌词", Snapshot(emptyList())))),
        )
        deferredB.complete(LyricsResult.Available(docB))
        runCurrent()
        val bodyB = controller.state.value.body as LyricsBodyState.Available
        assertEquals(trackB.trackId, bodyB.trackId)
        assertEquals(listOf("曲目乙歌词"), bodyB.lines.map { it.text })

        // Late completion of A (even if non-cancellable) must NEVER overwrite B
        deferredA.complete(LyricsResult.Available(threeTrackDoc(scopeGen1, trackA.trackId)))
        runCurrent()
        val stillB = controller.state.value.body as LyricsBodyState.Available
        assertEquals(trackB.trackId, stillB.trackId)
        assertEquals(listOf("曲目乙歌词"), stillB.lines.map { it.text })

        // Switch to duplicate entry of track A (new entryId) -> immediately wipes B lyrics to Loading
        playerPort.emit(playingSnapshot(entryId = entryADuplicate, trackInfo = trackA))
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        deferredADup.complete(LyricsResult.Available(threeTrackDoc(scopeGen1, trackA.trackId)))
        runCurrent()
        val bodyADup = controller.state.value.body as LyricsBodyState.Available
        assertEquals(entryADuplicate, bodyADup.entryId)
        assertEquals(trackA.trackId, bodyADup.trackId)

        // Late failure from a previous track must NEVER overwrite newer track's Available state
        val lateFailureDeferred = CompletableDeferred<LyricsResult>()
        val freshSuccessDeferred = CompletableDeferred<LyricsResult>()
        val entryLateFail = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val entryFresh = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val trackLateFail = trackA.copy(trackId = 601L)
        val trackFresh = trackB.copy(trackId = 602L)
        lyricsPort.handler = { _, trackId ->
            if (trackId == trackLateFail.trackId) {
                lateFailureDeferred.await()
            } else {
                freshSuccessDeferred.await()
            }
        }
        playerPort.emit(playingSnapshot(entryId = entryLateFail, trackInfo = trackLateFail))
        runCurrent()
        playerPort.emit(playingSnapshot(entryId = entryFresh, trackInfo = trackFresh))
        runCurrent()

        val freshDoc = LyricsDocument(
            scope = scopeGen1,
            trackId = trackFresh.trackId,
            original = Snapshot(listOf(LyricLine(800L, "新曲歌词", Snapshot(emptyList())))),
        )
        freshSuccessDeferred.complete(LyricsResult.Available(freshDoc))
        runCurrent()
        assertEquals(trackFresh.trackId, (controller.state.value.body as LyricsBodyState.Available).trackId)

        lateFailureDeferred.complete(LyricsResult.Failed(LyricsError.NETWORK))
        runCurrent()
        val preservedFresh = controller.state.value.body as LyricsBodyState.Available
        assertEquals(trackFresh.trackId, preservedFresh.trackId)
        assertEquals(listOf("新曲歌词"), preservedFresh.lines.map { it.text })

        controller.close()
    }

    @Test
    fun scopeChangeWipesOldLyricsDiscardsMismatchedDocumentAndIgnoresStaleScopeError() = runTest {
        val deferredGen1 = CompletableDeferred<LyricsResult>()
        val lyricsPort = FakeLyricsPort(
            handler = { scope, trackId ->
                if (scope == scopeGen1) {
                    deferredGen1.await()
                } else {
                    // Return a wrongly scoped document on first gen2 call to verify echo guard
                    LyricsResult.Available(threeTrackDoc(scope = scopeGen1, trackId = trackId))
                }
            },
        )
        val playerPort = FakePlayerPort(playingSnapshot(entryId = entryA, trackInfo = trackA))
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
        )
        controller.start()
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        // Switch to gen2 while gen1 in flight -> mismatched scope doc is rejected, stays Loading
        controller.onScopeChanged(scopeGen2)
        runCurrent()
        assertEquals(scopeGen2, controller.state.value.activeScope)
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        // Late completion from gen1 is discarded
        deferredGen1.complete(LyricsResult.Available(threeTrackDoc(scope = scopeGen1, trackId = trackA.trackId)))
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        // STALE_SCOPE error is discarded rather than published as an error card
        lyricsPort.handler = { _, _ -> LyricsResult.Failed(LyricsError.STALE_SCOPE) }
        controller.onScopeChanged(AccountScope("account-a", 3L))
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)

        // Properly scoped response under gen4 publishes cleanly
        val scopeGen4 = AccountScope("account-a", 4L)
        lyricsPort.handler = { scope, trackId ->
            LyricsResult.Available(threeTrackDoc(scope = scope, trackId = trackId))
        }
        controller.onScopeChanged(scopeGen4)
        runCurrent()
        val body = controller.state.value.body as LyricsBodyState.Available
        assertEquals(scopeGen4, body.scope)

        // Logging out (null scope) immediately wipes old lyrics
        controller.onScopeChanged(null)
        runCurrent()
        assertTrue(controller.state.value.body is LyricsBodyState.Empty)

        controller.close()
    }

    @Test
    fun threeTrackSwitchingUsesIndependentTimelinesAndPreservesExplicitMissingTrackState() = runTest {
        val originalOnlyDoc = LyricsDocument(
            scope = scopeGen1,
            trackId = trackA.trackId,
            original = Snapshot(
                listOf(
                    LyricLine(1_000L, "只有原文一", Snapshot(emptyList())),
                    LyricLine(5_000L, "只有原文二", Snapshot(emptyList())),
                ),
            ),
            translation = Snapshot(emptyList()),
            romanization = Snapshot(emptyList()),
        )
        val transOnlyDoc = LyricsDocument(
            scope = scopeGen1,
            trackId = trackB.trackId,
            original = Snapshot(emptyList()),
            translation = Snapshot(
                listOf(
                    TimedLine(1_500L, "只有翻译一"),
                    TimedLine(4_000L, "只有翻译二"),
                ),
            ),
            romanization = Snapshot(emptyList()),
        )

        val lyricsPort = FakeLyricsPort().apply {
            setResult(trackA.trackId, LyricsResult.Available(threeTrackDoc(scopeGen1, trackA.trackId)))
            setResult(trackB.trackId, LyricsResult.Available(transOnlyDoc))
        }
        val playerPort = FakePlayerPort(playingSnapshot(entryId = entryA, trackInfo = trackA, positionMs = 4_900L))
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
        )
        controller.start()
        runCurrent()

        // At 4_900ms: original line 0 (1000..5000) is active; translation line 1 (starts at 4800) is active!
        val origBody = controller.state.value.body as LyricsBodyState.Available
        assertEquals(LyricsTrackMode.ORIGINAL, origBody.selectedMode)
        assertFalse(origBody.isSelectedTrackMissing)
        assertEquals(0, origBody.activeLineIndex)

        // Switch to TRANSLATION -> independent timeline picks index 1 (4_800 <= 4_900 < 9_000)
        controller.selectTrackMode(LyricsTrackMode.TRANSLATION)
        val transBody = controller.state.value.body as LyricsBodyState.Available
        assertEquals(LyricsTrackMode.TRANSLATION, transBody.selectedMode)
        assertFalse(transBody.isSelectedTrackMissing)
        assertEquals(1, transBody.activeLineIndex)
        assertEquals("Second translated line", transBody.lines[1].text)

        // Switch to ROMANIZATION -> single line at 1_000 -> index 0
        controller.selectTrackMode(LyricsTrackMode.ROMANIZATION)
        val romaBody = controller.state.value.body as LyricsBodyState.Available
        assertEquals(LyricsTrackMode.ROMANIZATION, romaBody.selectedMode)
        assertEquals(0, romaBody.activeLineIndex)

        // Track with missing original while translation exists: switching to ORIGINAL stays on ORIGINAL
        // and reports explicit MISSING_TRACK_ORIGINAL without auto-reverting or blank page!
        playerPort.emit(playingSnapshot(entryId = entryB, trackInfo = trackB, positionMs = 2_000L))
        runCurrent()
        // Still on ROMANIZATION -> missing on trackB
        val missingRoma = controller.state.value.body as LyricsBodyState.Available
        assertEquals(LyricsTrackMode.ROMANIZATION, missingRoma.selectedMode)
        assertTrue(missingRoma.isSelectedTrackMissing)
        assertEquals(LyricsMessageKey.MISSING_TRACK_ROMANIZATION, missingRoma.missingTrackMessageKey)

        // Switch to ORIGINAL -> missing on trackB (does NOT silently switch to TRANSLATION!)
        controller.selectTrackMode(LyricsTrackMode.ORIGINAL)
        val missingOrig = controller.state.value.body as LyricsBodyState.Available
        assertEquals(LyricsTrackMode.ORIGINAL, missingOrig.selectedMode)
        assertTrue(missingOrig.isSelectedTrackMissing)
        assertEquals(LyricsMessageKey.MISSING_TRACK_ORIGINAL, missingOrig.missingTrackMessageKey)
        assertEquals(listOf(LyricsTrackMode.TRANSLATION), missingOrig.availability.availableModes())

        // Switch to TRANSLATION -> shows available translation lines
        controller.selectTrackMode(LyricsTrackMode.TRANSLATION)
        val availTrans = controller.state.value.body as LyricsBodyState.Available
        assertFalse(availTrans.isSelectedTrackMissing)
        assertEquals(2, availTrans.lines.size)

        // Now test track with original only -> TRANSLATION shows explicit missing state
        val entryC = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val trackC = trackA.copy(trackId = 505L)
        lyricsPort.setResult(trackC.trackId, LyricsResult.Available(originalOnlyDoc.copy(trackId = 505L)))
        playerPort.emit(playingSnapshot(entryId = entryC, trackInfo = trackC))
        runCurrent()
        val missingTransOnC = controller.state.value.body as LyricsBodyState.Available
        assertEquals(LyricsTrackMode.TRANSLATION, missingTransOnC.selectedMode)
        assertTrue(missingTransOnC.isSelectedTrackMissing)
        assertEquals(LyricsMessageKey.MISSING_TRACK_TRANSLATION, missingTransOnC.missingTrackMessageKey)

        controller.close()
    }

    @Test
    fun clickLineSeekDispatchesStartMsHandlesPreviewBoundsAndReanchorsOnNewSnapshot() = runTest {
        var nowMs = 10_000L
        val lyricsPort = FakeLyricsPort().apply {
            setResult(trackA.trackId, LyricsResult.Available(threeTrackDoc(scopeGen1, trackA.trackId)))
        }
        val playerPort = FakePlayerPort(
            playingSnapshot(
                entryId = entryA,
                trackInfo = trackA,
                positionMs = 1_200L,
                durationMs = 180_000L,
            ),
        )
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
            clockMs = { nowMs },
        )
        controller.start()
        runCurrent()

        // Advance 100ms while playing -> extrapolation active (1_200 + 100 = 1_300)
        nowMs += 100L
        assertEquals(1_300L, controller.currentTrackPositionMs())

        // Click line 1 (startMs = 5_000L) -> dispatches SeekTo(5_000L), records feedback, freezes old extrapolation
        assertTrue(controller.seekToLine(1))
        assertEquals(listOf(PlayerPortCommand.SeekTo(5_000L)), playerPort.recordedCommands)
        assertEquals(1, controller.state.value.lastSeekFeedbackLineIndex)
        assertTrue(controller.state.value.anchor.awaitingSeekReanchor)

        // While waiting for post-seek snapshot, old position does not drift forward
        nowMs += 150L
        assertEquals(1_200L, controller.currentTrackPositionMs())

        // Post-seek snapshot arrives at 5_000L -> re-anchors immediately, clears transient feedback, resumes extrapolation
        playerPort.advancePosition(5_000L)
        assertFalse(controller.state.value.anchor.awaitingSeekReanchor)
        assertNull(controller.state.value.lastSeekFeedbackLineIndex)
        assertEquals(5_000L, controller.currentTrackPositionMs())
        val afterSeekBody = controller.state.value.body as LyricsBodyState.Available
        assertEquals(1, afterSeekBody.activeLineIndex)
        nowMs += 80L
        assertEquals(5_080L, controller.currentTrackPositionMs())

        // Preview mode: lines at 15_000, 35_000, 65_000 with Preview [20_000, 50_000] (duration 30_000)
        val previewDoc = LyricsDocument(
            scope = scopeGen1,
            trackId = trackB.trackId,
            original = Snapshot(
                listOf(
                    LyricLine(15_000L, "试听前一句", Snapshot(emptyList())),
                    LyricLine(35_000L, "试听内一句", Snapshot(emptyList())),
                    LyricLine(65_000L, "试听后一句", Snapshot(emptyList())),
                ),
            ),
        )
        lyricsPort.setResult(trackB.trackId, LyricsResult.Available(previewDoc))
        playerPort.clearRecordedCommands()
        playerPort.emit(
            playingSnapshot(
                entryId = entryB,
                trackInfo = trackB,
                positionMs = 3_000L,
                durationMs = 30_000L,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
            ),
        )
        runCurrent()

        assertTrue(controller.seekToLine(1)) // 35_000 - 20_000 = 15_000
        assertTrue(controller.seekToLine(0)) // 15_000 < 20_000 -> clamped to 0
        assertTrue(controller.seekToLine(2)) // 65_000 > 50_000 -> clamped to 30_000
        assertEquals(
            listOf(
                PlayerPortCommand.SeekTo(15_000L),
                PlayerPortCommand.SeekTo(0L),
                PlayerPortCommand.SeekTo(30_000L),
            ),
            playerPort.recordedCommands,
        )

        // Unknown duration disables seek
        playerPort.clearRecordedCommands()
        playerPort.emit(playingSnapshot(entryId = entryB, trackInfo = trackB, durationMs = null))
        assertFalse(controller.seekToLine(1))
        assertTrue(playerPort.recordedCommands.isEmpty())

        controller.close()
    }

    @Test
    fun failedRetryOnlyRefetchesLyricsWithoutTouchingPlaybackAndBlocksNonRetryableErrors() = runTest {
        val lyricsPort = FakeLyricsPort().apply {
            setResult(trackA.trackId, LyricsResult.Failed(LyricsError.NETWORK))
            setResult(trackB.trackId, LyricsResult.Failed(LyricsError.REGION_DENIED))
        }
        val playerPort = FakePlayerPort(playingSnapshot(entryId = entryA, trackInfo = trackA))
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
        )
        controller.start()
        runCurrent()

        val networkFailed = controller.state.value.body as LyricsBodyState.Failed
        assertEquals(LyricsError.NETWORK, networkFailed.error)
        assertTrue(networkFailed.canRetry)
        assertEquals(1, lyricsPort.recordedRequests.size)
        assertTrue(playerPort.recordedCommands.isEmpty())

        // Retry after backend recovers -> only LyricsPort called, ZERO PlayerPort commands
        lyricsPort.setResult(trackA.trackId, LyricsResult.Available(threeTrackDoc(scopeGen1, trackA.trackId)))
        assertTrue(controller.retryLyrics())
        runCurrent()

        assertEquals(2, lyricsPort.recordedRequests.size)
        assertTrue("Lyrics retry must never touch PlayerPort", playerPort.recordedCommands.isEmpty())
        assertTrue(controller.state.value.body is LyricsBodyState.Available)

        // Switch to non-retryable REGION_DENIED -> retryLyrics() rejected with zero port calls
        playerPort.emit(playingSnapshot(entryId = entryB, trackInfo = trackB))
        runCurrent()
        val regionFailed = controller.state.value.body as LyricsBodyState.Failed
        assertFalse(regionFailed.canRetry)
        val requestsBefore = lyricsPort.recordedRequests.size
        assertFalse(controller.retryLyrics())
        runCurrent()
        assertEquals(requestsBefore, lyricsPort.recordedRequests.size)
        assertTrue(playerPort.recordedCommands.isEmpty())

        controller.close()
    }

    @Test
    fun userScrollPausesAutoFollowAndResumesAfterCooldownOrExplicitRecenter() = runTest {
        val nowMs = 1_000L
        val lyricsPort = FakeLyricsPort().apply {
            setResult(trackA.trackId, LyricsResult.Available(threeTrackDoc(scopeGen1, trackA.trackId)))
        }
        val playerPort = FakePlayerPort(
            playingSnapshot(entryId = entryA, trackInfo = trackA, positionMs = 1_200L),
        )
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
            clockMs = { nowMs },
            userScrollHoldMs = 3_000L,
        )
        controller.start()
        runCurrent()

        // Initial load emits scroll request for active line 0
        val initialRequest = controller.state.value.scrollFollow.scrollRequest
        assertNotNull(initialRequest)
        assertEquals(0, initialRequest!!.targetLineIndex)
        val tokenAfterLoad = initialRequest.token

        // User starts manual scroll -> pauses auto-follow
        controller.onUserScrollStarted()
        assertTrue(controller.state.value.scrollFollow.isAutoFollowPaused)

        // Active line advances to 1 while user is scrolling -> activeLineIndex updates, scroll token does NOT change!
        nowMs += 500L
        playerPort.advancePosition(5_200L)
        assertEquals(1, (controller.state.value.body as LyricsBodyState.Available).activeLineIndex)
        assertEquals(tokenAfterLoad, controller.state.value.scrollFollow.scrollRequest!!.token)

        // User releases scroll -> enters 3 000 ms cooldown window
        controller.onUserScrollEnded()
        assertTrue(controller.state.value.scrollFollow.isAutoFollowPaused)
        assertEquals(nowMs + 3_000L, controller.state.value.scrollFollow.autoFollowSuspendedUntilMs)

        // Inside cooldown (2 999 ms elapsed) -> checkAutoFollowResume returns false, token unchanged
        nowMs += 2_999L
        assertFalse(controller.checkAutoFollowResume())
        assertEquals(tokenAfterLoad, controller.state.value.scrollFollow.scrollRequest!!.token)

        // After 3 000 ms elapsed -> auto-follow resumes and emits fresh scroll request for line 1
        nowMs += 1L
        assertTrue(controller.checkAutoFollowResume())
        assertFalse(controller.state.value.scrollFollow.isAutoFollowPaused)
        val resumedRequest = controller.state.value.scrollFollow.scrollRequest!!
        assertTrue(resumedRequest.token > tokenAfterLoad)
        assertEquals(1, resumedRequest.targetLineIndex)

        // Explicit recenter immediately overrides pause/cooldown
        controller.onUserScrollStarted()
        controller.onUserScrollEnded()
        assertTrue(controller.state.value.scrollFollow.isAutoFollowPaused)
        val tokenBeforeRecenter = controller.state.value.scrollFollow.scrollRequest!!.token
        assertTrue(controller.recenterToActiveLine())
        assertFalse(controller.state.value.scrollFollow.isAutoFollowPaused)
        assertNull(controller.state.value.scrollFollow.autoFollowSuspendedUntilMs)
        assertNotEquals(tokenBeforeRecenter, controller.state.value.scrollFollow.scrollRequest!!.token)

        controller.close()
    }

    @Test
    fun transportToggleRespectsNonRetryableErrorAndRestartRecoversInterruptedLoading() = runTest {
        val playerPort = FakePlayerPort(
            playingSnapshot(
                entryId = entryA,
                trackInfo = trackA,
                phase = PlayerPhase.Error,
                availability = Availability.Blocked(Refusal.REGION),
                error = PlayerError.REFUSED,
            ),
        )
        val gate = CompletableDeferred<LyricsResult>()
        var attempts = 0
        val lyricsPort = FakeLyricsPort(
            handler = { scope, trackId ->
                attempts += 1
                if (attempts == 1) {
                    gate.await()
                } else {
                    LyricsResult.Available(threeTrackDoc(scope, trackId))
                }
            },
        )
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = lyricsPort,
            coroutineScope = backgroundScope,
            initialScope = scopeGen1,
        )
        controller.start()
        runCurrent()

        // Non-retryable player error blocks play/pause toggle
        assertFalse(controller.state.value.transport.canTogglePlayPause)
        assertFalse(controller.togglePlayPause())
        assertTrue(playerPort.recordedCommands.isEmpty())

        // Stopping while Loading cancels first attempt; restarting cleanly initiates second attempt
        assertTrue(controller.state.value.body is LyricsBodyState.Loading)
        controller.stop()
        assertEquals(0, playerPort.activeObserverCount)

        controller.start()
        runCurrent()
        assertEquals(2, attempts)
        assertTrue(controller.state.value.body is LyricsBodyState.Available)

        controller.close()
    }
}
