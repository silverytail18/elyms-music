package my.elyms.music.ui.lyrics

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricsDocument
import my.elyms.music.domain.LyricsError
import my.elyms.music.domain.LyricsPort
import my.elyms.music.domain.LyricsResult
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.PlayerSnapshot

/**
 * Pure Kotlin presentation controller bridging [PlayerPort] and [LyricsPort] to [LyricsUiState].
 *
 * Guarantees:
 * - Track/entry/scope isolation: changing [AccountScope], `entryId` (including duplicate queue
 *   entries of the same song), or `trackId` immediately cancels the in-flight lyrics request,
 *   increments the monotonic request sequence, and wipes old lyrics before starting the new fetch.
 *   Before publishing any result, `(requestSeq, scope, entryId, trackId)` and `LyricsDocument`
 *   `(scope, trackId)` are all verified; late or stale responses are discarded with zero leakage.
 * - Four-state contract mapping: maps T15's `Available`, `NoLyrics`, `Instrumental`, and `Failed`
 *   plus UI `Loading` and `Empty`. Discards `LyricsError.STALE_SCOPE`, propagates
 *   `CancellationException`, and maps unexpected throwables to safe fixed copy.
 * - Retry isolation: [retryLyrics] is strictly gated on `Failed` with `error.retryable == true`
 *   and re-runs ONLY [LyricsPort.lyrics], emitting ZERO commands to [PlayerPort].
 * - Clock contract (SYNTHESIS §3): derives position exclusively from [PlayerPort] snapshots plus
 *   bounded frame-level extrapolation (<= [maxExtrapolationMs], default 200 ms) while playing,
 *   frozen on buffering/pause/non-playing phases, and re-anchored on every new snapshot after seek.
 * - Single-track three-mode switching: switching across `ORIGINAL` / `TRANSLATION` / `ROMANIZATION`
 *   preserves the chosen mode and renders an explicit missing-track state when that track is absent
 *   (never silently falling back to original).
 * - User-scroll-first follow: manual user scroll pauses auto-follow for [userScrollHoldMs]
 *   (default 3 000 ms) after release; auto-follow resumes automatically after the hold window or
 *   immediately via [recenterToActiveLine] or tapping a line to seek.
 */
class LyricsUiController(
    private val playerPort: PlayerPort,
    private val lyricsPort: LyricsPort,
    private val coroutineScope: CoroutineScope,
    initialScope: AccountScope? = DEFAULT_PUBLIC_LYRICS_SCOPE,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    val userScrollHoldMs: Long = DEFAULT_USER_SCROLL_HOLD_MS,
    val maxExtrapolationMs: Long = MAX_LYRICS_EXTRAPOLATION_MS,
) : AutoCloseable {

    private data class LoadTarget(
        val scope: AccountScope,
        val entryId: UUID,
        val trackId: Long,
    )

    private sealed interface FetchOutcome {
        data object IdleEmpty : FetchOutcome
        data class Loading(val target: LoadTarget?) : FetchOutcome
        data class Available(val target: LoadTarget, val document: LyricsDocument) : FetchOutcome
        data class NoLyrics(val target: LoadTarget?) : FetchOutcome
        data class Instrumental(val target: LoadTarget) : FetchOutcome
        data class Failed(val target: LoadTarget?, val error: LyricsError) : FetchOutcome
    }

    private var started: Boolean = false
    private var playerSubscription: AutoCloseable? = null

    private var activeScope: AccountScope? = initialScope
    private var latestSnapshot: PlayerSnapshot = playerPort.snapshot()
    private var anchorRevision: Long = 1L
    private var anchor: LyricsPlaybackAnchor = createLyricsPlaybackAnchor(
        snapshot = latestSnapshot,
        capturedAtMonotonicMs = clockMs(),
        revision = anchorRevision,
    )

    private var selectedMode: LyricsTrackMode = LyricsTrackMode.ORIGINAL
    private var currentTarget: LoadTarget? = null
    private var fetchOutcome: FetchOutcome = initialOutcomeFor(latestSnapshot, activeScope)

    private var requestSeq: Long = 0L
    private var activeRequestSeq: Long = 0L
    private var activeFetchJob: Job? = null

    private var isUserScrolling: Boolean = false
    private var autoFollowSuspendedUntilMs: Long? = null
    private var scrollRequestSeq: Long = 0L
    private var latestScrollRequest: LyricsScrollRequest? = null
    private var lastObservedActiveLineIndex: Int = -1

    private var lastSeekFeedbackLineIndex: Int? = null
    private var lastSeekFeedbackToken: Long = 0L

    private var cachedLinesDocument: LyricsDocument? = null
    private var cachedLinesMode: LyricsTrackMode? = null
    private var cachedDisplayLines: List<LyricsDisplayLine> = emptyList()
    private var cachedLineStartTimesMs: List<Long> = emptyList()

    private val _state = MutableStateFlow(buildUiState())
    val state: StateFlow<LyricsUiState> = _state.asStateFlow()

    /**
     * Subscribes to [PlayerPort.observe] and begins loading lyrics for the active track. Idempotent.
     */
    fun start() {
        if (started) return
        started = true
        var deliveredInitial = false
        playerSubscription = playerPort.observe { snapshot ->
            val isInitial = !deliveredInitial
            deliveredInitial = true
            onPlayerSnapshot(snapshot, forceReconcileTarget = isInitial)
        }
    }

    /**
     * Cancels in-flight lyrics fetches and unsubscribes from [PlayerPort]. Idempotent.
     */
    fun stop() {
        if (!started && playerSubscription == null && activeFetchJob == null) return
        cancelActiveFetch()
        playerSubscription?.close()
        playerSubscription = null
        started = false
    }

    override fun close() {
        stop()
    }

    /**
     * Updates the active [AccountScope]. Changing scope immediately cancels in-flight requests,
     * wipes old lyrics to prevent cross-generation leakage, and fetches under the new scope if
     * started and a valid track is active.
     */
    fun onScopeChanged(newScope: AccountScope?) {
        if (activeScope == newScope) return
        activeScope = newScope
        cancelActiveFetch()
        currentTarget = null
        resetInteractionStateForTrackChange()
        reconcileFetchTarget(forceReload = true)
        publishState()
    }

    /**
     * Switches the single-track display mode (`ORIGINAL` / `TRANSLATION` / `ROMANIZATION`).
     * Never silently reverts to [LyricsTrackMode.ORIGINAL] if the chosen track is missing.
     */
    fun selectTrackMode(mode: LyricsTrackMode) {
        if (selectedMode == mode) return
        selectedMode = mode
        latestScrollRequest = null
        val nextActive = resolveCurrentActiveLineIndex()
        lastObservedActiveLineIndex = nextActive
        if (nextActive >= 0 && canAutoFollowNow()) {
            emitScrollRequest(nextActive)
        }
        publishState()
    }

    /**
     * Retries lyrics loading strictly when the current state is `Failed` with a retryable error
     * (`LyricsError.NETWORK`). Never dispatches any command to [PlayerPort].
     */
    fun retryLyrics(): Boolean {
        val failed = fetchOutcome as? FetchOutcome.Failed ?: return false
        if (!failed.error.retryable) return false
        val target = resolveLoadTarget(latestSnapshot, activeScope) ?: return false
        if (target.trackId <= 0L) return false
        startFetchFor(target)
        return true
    }

    /**
     * Seeks playback to the clicked line's `startMs`, clamped to the playable window.
     *
     * Returns `true` if `PlayerPort.seekTo` was dispatched, `false` if seeking is currently
     * disabled or the line index is invalid.
     */
    fun seekToLine(lineIndex: Int): Boolean {
        val liveSnapshot = playerPort.snapshot()
        if (liveSnapshot != latestSnapshot) {
            onPlayerSnapshot(liveSnapshot, forceReconcileTarget = false)
        }

        val available = fetchOutcome as? FetchOutcome.Available ?: return false
        val lines = displayLinesFor(available.document, selectedMode)
        if (lineIndex !in lines.indices) return false

        val line = lines[lineIndex]
        val windowTargetMs = resolveSeekWindowPositionMs(
            lineStartMs = line.startMs,
            snapshot = latestSnapshot,
        ) ?: return false

        val inWindow = isInLyricsWindow(line.startMs)
        lastSeekFeedbackLineIndex = lineIndex.takeIf { inWindow }
        lastSeekFeedbackToken += 1L

        // User explicitly tapped a lyric line: resume auto-follow immediately.
        isUserScrolling = false
        autoFollowSuspendedUntilMs = null

        val nowMs = clockMs()
        if (windowTargetMs == latestSnapshot.positionMs) {
            // Port may deduplicate an equal-position seek; re-anchor immediately without freezing.
            anchorRevision += 1L
            anchor = createLyricsPlaybackAnchor(
                snapshot = latestSnapshot,
                capturedAtMonotonicMs = nowMs,
                revision = anchorRevision,
                awaitingSeekReanchor = false,
            )
            if (inWindow) {
                lastObservedActiveLineIndex = lineIndex
                emitScrollRequest(lineIndex)
            }
        } else {
            // Freeze extrapolation from stale pre-seek position until post-seek snapshot arrives.
            anchorRevision += 1L
            anchor = anchor.copy(
                awaitingSeekReanchor = true,
                revision = anchorRevision,
            )
        }

        publishState()
        playerPort.seekTo(windowTargetMs)
        syncPlayerSnapshotAfterCommand()
        return true
    }

    /**
     * Seeks playback by normalized window fraction `[0f, 1f]` (used by the 2dp hairline progress
     * bar in the lyrics bottom bar). Respects identical seekability, preview clamping, and
     * re-anchor semantics as [seekToLine].
     */
    fun seekToFraction(fraction: Float): Boolean {
        val liveSnapshot = playerPort.snapshot()
        if (liveSnapshot != latestSnapshot) {
            onPlayerSnapshot(liveSnapshot, forceReconcileTarget = false)
        }
        if (!isLyricsSeekEnabled(latestSnapshot)) return false
        val durationMs = lyricsWindowEndMs(latestSnapshot) ?: return false
        val clamped = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        val windowTargetMs = (clamped.toDouble() * durationMs.toDouble()).toLong().coerceIn(0L, durationMs)

        isUserScrolling = false
        autoFollowSuspendedUntilMs = null
        val nowMs = clockMs()
        if (windowTargetMs == latestSnapshot.positionMs) {
            anchorRevision += 1L
            anchor = createLyricsPlaybackAnchor(
                snapshot = latestSnapshot,
                capturedAtMonotonicMs = nowMs,
                revision = anchorRevision,
                awaitingSeekReanchor = false,
            )
        } else {
            anchorRevision += 1L
            anchor = anchor.copy(
                awaitingSeekReanchor = true,
                revision = anchorRevision,
            )
        }
        publishState()
        playerPort.seekTo(windowTargetMs)
        syncPlayerSnapshotAfterCommand()
        return true
    }

    /**
     * Toggles play/pause via [PlayerPort], respecting non-retryable error gating.
     */
    fun togglePlayPause(): Boolean {
        val transport = mapLyricsTransport(latestSnapshot)
        return when {
            transport.canPause -> {
                playerPort.pause()
                syncPlayerSnapshotAfterCommand()
                true
            }

            transport.canPlay -> {
                playerPort.play()
                syncPlayerSnapshotAfterCommand()
                true
            }

            else -> false
        }
    }

    /**
     * Evaluates the current effective window position (ms) using the active anchor and
     * bounded frame-level extrapolation (<= [maxExtrapolationMs], frozen when not playing).
     */
    fun currentTrackPositionMs(nowMonotonicMs: Long = clockMs()): Long =
        computeEffectiveTrackPositionMs(
            anchor = anchor,
            nowMonotonicMs = nowMonotonicMs,
            maxExtrapolationMs = maxExtrapolationMs,
        )

    /**
     * Synchronizes active-line state and auto-follow scroll request at [nowMonotonicMs] when
     * frame-level extrapolation crosses a lyric line boundary between 200 ms player snapshots.
     * Respects [canAutoFollowNow] and never bypasses manual-scroll pause or cooldown.
     */
    fun syncActiveLineAt(nowMonotonicMs: Long = clockMs()): Boolean {
        val nextActive = resolveCurrentActiveLineIndex(nowMonotonicMs)
        if (nextActive == lastObservedActiveLineIndex) return false
        lastObservedActiveLineIndex = nextActive
        if (nextActive >= 0 && canAutoFollowNow(nowMonotonicMs)) {
            emitScrollRequest(nextActive)
        }
        publishState()
        return true
    }

    /**
     * Called when the user begins manually dragging/scrolling the lyrics list.
     * Immediately pauses auto-follow.
     */
    fun onUserScrollStarted() {
        if (isUserScrolling) return
        isUserScrolling = true
        autoFollowSuspendedUntilMs = null
        latestScrollRequest = null
        publishState()
    }

    /**
     * Called when the user finishes manually dragging/scrolling the lyrics list.
     * Starts the post-scroll cooldown window ([userScrollHoldMs], default 3 000 ms).
     */
    fun onUserScrollEnded() {
        if (!isUserScrolling) return
        isUserScrolling = false
        autoFollowSuspendedUntilMs = clockMs() + userScrollHoldMs.coerceAtLeast(0L)
        publishState()
    }

    /**
     * Checks whether the post-scroll cooldown window has elapsed according to [clockMs].
     * When elapsed, resumes auto-follow and emits a fresh scroll request back to the active line.
     */
    fun checkAutoFollowResume(): Boolean {
        if (isUserScrolling) return false
        val holdUntil = autoFollowSuspendedUntilMs ?: return false
        if (clockMs() < holdUntil) return false

        autoFollowSuspendedUntilMs = null
        val activeIndex = resolveCurrentActiveLineIndex()
        lastObservedActiveLineIndex = activeIndex
        if (activeIndex >= 0) {
            emitScrollRequest(activeIndex)
        }
        publishState()
        return true
    }

    /**
     * Immediately cancels any manual-scroll pause and scrolls back to the current active line.
     */
    fun recenterToActiveLine(): Boolean {
        val activeIndex = resolveCurrentActiveLineIndex()
        if (activeIndex < 0) {
            if (isUserScrolling || autoFollowSuspendedUntilMs != null) {
                isUserScrolling = false
                autoFollowSuspendedUntilMs = null
                publishState()
            }
            return false
        }
        isUserScrolling = false
        autoFollowSuspendedUntilMs = null
        lastObservedActiveLineIndex = activeIndex
        emitScrollRequest(activeIndex)
        publishState()
        return true
    }

    private fun onPlayerSnapshot(
        next: PlayerSnapshot,
        forceReconcileTarget: Boolean,
    ) {
        val previous = latestSnapshot
        latestSnapshot = next

        val nowMs = clockMs()
        anchorRevision += 1L
        anchor = createLyricsPlaybackAnchor(
            snapshot = next,
            capturedAtMonotonicMs = nowMs,
            revision = anchorRevision,
            awaitingSeekReanchor = false,
        )

        val entryChanged = previous.entryId != next.entryId
        val trackIdChanged = previous.trackInfo?.trackId != next.trackInfo?.trackId
        if (entryChanged || trackIdChanged) {
            resetInteractionStateForTrackChange()
        }

        if (forceReconcileTarget || entryChanged || trackIdChanged) {
            reconcileFetchTarget(forceReload = entryChanged)
        } else if (next.entryId != null && next.trackInfo == null) {
            // Keep metadata-less phase presentation accurate (Preparing/Buffering -> Loading, else NoLyrics).
            reconcileFetchTarget(forceReload = false)
        }

        // Auto-resume if cooldown expired before this snapshot tick.
        if (!isUserScrolling) {
            val holdUntil = autoFollowSuspendedUntilMs
            if (holdUntil != null && nowMs >= holdUntil) {
                autoFollowSuspendedUntilMs = null
                val resumedIndex = resolveCurrentActiveLineIndex(nowMs)
                lastObservedActiveLineIndex = resumedIndex
                if (resumedIndex >= 0) {
                    emitScrollRequest(resumedIndex)
                }
            }
        }

        // Track active line changes for auto-follow scrolling.
        val activeIndex = resolveCurrentActiveLineIndex(nowMs)
        if (activeIndex != lastObservedActiveLineIndex) {
            lastObservedActiveLineIndex = activeIndex
            if (previous.positionMs != next.positionMs && lastSeekFeedbackLineIndex != null) {
                lastSeekFeedbackLineIndex = null
            }
            if (activeIndex >= 0 && canAutoFollowNow(nowMs)) {
                emitScrollRequest(activeIndex)
            }
        } else if (previous.positionMs != next.positionMs && lastSeekFeedbackLineIndex != null) {
            // Seek re-anchored on the same line: ensure scroll aligns if auto-follow is active.
            if (activeIndex >= 0 && canAutoFollowNow(nowMs)) {
                emitScrollRequest(activeIndex)
            }
            lastSeekFeedbackLineIndex = null
        }

        publishState()
    }

    private fun reconcileFetchTarget(forceReload: Boolean) {
        val snapshot = latestSnapshot
        val entryId = snapshot.entryId
        val scope = activeScope

        if (entryId == null || scope == null) {
            cancelActiveFetch()
            currentTarget = null
            fetchOutcome = FetchOutcome.IdleEmpty
            return
        }

        val trackInfo = snapshot.trackInfo
        if (trackInfo == null) {
            cancelActiveFetch()
            currentTarget = null
            fetchOutcome = if (
                snapshot.phase == PlayerPhase.Preparing ||
                snapshot.phase == PlayerPhase.Buffering
            ) {
                FetchOutcome.Loading(target = null)
            } else {
                FetchOutcome.NoLyrics(target = null)
            }
            return
        }

        if (trackInfo.trackId <= 0L) {
            cancelActiveFetch()
            currentTarget = null
            fetchOutcome = FetchOutcome.Failed(target = null, error = LyricsError.NEEDS_REVIEW)
            return
        }

        val target = LoadTarget(
            scope = scope,
            entryId = entryId,
            trackId = trackInfo.trackId,
        )

        val alreadyLoadedOrRunning = target == currentTarget &&
            fetchOutcome !is FetchOutcome.IdleEmpty &&
            (fetchOutcome !is FetchOutcome.Loading || activeFetchJob?.isActive == true)
        if (!forceReload && alreadyLoadedOrRunning) {
            return
        }

        if (started) {
            startFetchFor(target)
        } else {
            currentTarget = target
            fetchOutcome = FetchOutcome.Loading(target)
        }
    }

    private fun startFetchFor(target: LoadTarget) {
        cancelActiveFetch()
        val seq = ++requestSeq
        activeRequestSeq = seq
        currentTarget = target
        fetchOutcome = FetchOutcome.Loading(target)
        lastObservedActiveLineIndex = -1
        latestScrollRequest = null
        publishState()

        activeFetchJob = coroutineScope.launch {
            val result = try {
                lyricsPort.lyrics(target.scope, target.trackId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                LyricsResult.Failed(LyricsError.UNKNOWN)
            }
            onFetchCompleted(target = target, seq = seq, result = result)
        }
    }

    private fun onFetchCompleted(
        target: LoadTarget,
        seq: Long,
        result: LyricsResult,
    ) {
        if (!isCurrentRequest(target, seq)) return

        // Re-verify live PlayerPort snapshot before publishing so a track/entry switch that
        // already occurred in the queue before its observe callback arrived can never leak old
        // lyrics or old errors into visible state.
        val liveSnapshot = playerPort.snapshot()
        if (
            liveSnapshot.entryId != target.entryId ||
            liveSnapshot.trackInfo?.trackId != target.trackId
        ) {
            onPlayerSnapshot(liveSnapshot, forceReconcileTarget = true)
            return
        }

        when (result) {
            is LyricsResult.Available -> {
                val doc = result.document
                // Verify T15 document scope and trackId echo to prevent stale leakage.
                if (doc.scope != target.scope || doc.trackId != target.trackId) {
                    return
                }
                fetchOutcome = FetchOutcome.Available(target = target, document = doc)
                val nowMs = clockMs()
                val activeIndex = resolveCurrentActiveLineIndex(nowMs)
                lastObservedActiveLineIndex = activeIndex
                if (activeIndex >= 0 && canAutoFollowNow(nowMs)) {
                    emitScrollRequest(activeIndex)
                } else {
                    latestScrollRequest = null
                }
            }

            LyricsResult.NoLyrics -> {
                fetchOutcome = FetchOutcome.NoLyrics(target = target)
                lastObservedActiveLineIndex = -1
                latestScrollRequest = null
            }

            LyricsResult.Instrumental -> {
                fetchOutcome = FetchOutcome.Instrumental(target = target)
                lastObservedActiveLineIndex = -1
                latestScrollRequest = null
            }

            is LyricsResult.Failed -> {
                // Per docs/t15-lyrics-contract.md, STALE_SCOPE must be discarded rather than shown.
                if (result.error == LyricsError.STALE_SCOPE) {
                    return
                }
                fetchOutcome = FetchOutcome.Failed(target = target, error = result.error)
                lastObservedActiveLineIndex = -1
                latestScrollRequest = null
            }
        }
        publishState()
    }

    private fun isCurrentRequest(target: LoadTarget, seq: Long): Boolean {
        if (activeRequestSeq != seq) return false
        if (activeScope != target.scope) return false
        if (latestSnapshot.entryId != target.entryId) return false
        if (latestSnapshot.trackInfo?.trackId != target.trackId) return false
        return true
    }

    private fun cancelActiveFetch() {
        activeRequestSeq = ++requestSeq
        activeFetchJob?.cancel()
        activeFetchJob = null
    }

    private fun resetInteractionStateForTrackChange() {
        isUserScrolling = false
        autoFollowSuspendedUntilMs = null
        lastObservedActiveLineIndex = -1
        latestScrollRequest = null
        lastSeekFeedbackLineIndex = null
    }

    private fun canAutoFollowNow(nowMs: Long = clockMs()): Boolean {
        if (isUserScrolling) return false
        val holdUntil = autoFollowSuspendedUntilMs ?: return true
        return nowMs >= holdUntil
    }

    private fun emitScrollRequest(targetLineIndex: Int) {
        if (targetLineIndex < 0) return
        val available = fetchOutcome as? FetchOutcome.Available ?: return
        scrollRequestSeq += 1L
        latestScrollRequest = LyricsScrollRequest(
            token = scrollRequestSeq,
            targetLineIndex = targetLineIndex,
            entryId = available.target.entryId,
            trackId = available.document.trackId,
            mode = selectedMode,
        )
    }

    private fun displayLinesFor(
        document: LyricsDocument,
        mode: LyricsTrackMode,
    ): List<LyricsDisplayLine> {
        if (cachedLinesDocument !== document || cachedLinesMode != mode) {
            val extracted = extractDisplayLines(document, mode)
            cachedLinesDocument = document
            cachedLinesMode = mode
            cachedDisplayLines = extracted
            cachedLineStartTimesMs = extracted.map { it.startMs }
        }
        return cachedDisplayLines
    }

    // 试听终点允许定位，但该时刻以及之后的行都不参与高亮或点击反馈。
    private fun isInLyricsWindow(positionMs: Long): Boolean =
        latestSnapshot.availability !is Availability.Preview ||
            positionMs in 0L until (anchor.maxTrackPositionMs ?: 0L)

    private fun resolveCurrentActiveLineIndex(nowMs: Long = clockMs()): Int {
        val available = fetchOutcome as? FetchOutcome.Available ?: return -1
        val lines = displayLinesFor(available.document, selectedMode)
        if (lines.isEmpty()) return -1
        val effectivePosMs = computeEffectiveTrackPositionMs(
            anchor = anchor,
            nowMonotonicMs = nowMs,
            maxExtrapolationMs = maxExtrapolationMs,
        )
        if (!isInLyricsWindow(effectivePosMs)) return -1
        return findActiveLineIndex(
            lineStartTimesMs = cachedLineStartTimesMs,
            trackPositionMs = effectivePosMs,
        )
    }

    private fun resolveLoadTarget(
        snapshot: PlayerSnapshot,
        scope: AccountScope?,
    ): LoadTarget? {
        val entryId = snapshot.entryId ?: return null
        val trackId = snapshot.trackInfo?.trackId ?: return null
        val nonNullScope = scope ?: return null
        return LoadTarget(scope = nonNullScope, entryId = entryId, trackId = trackId)
    }

    private fun syncPlayerSnapshotAfterCommand() {
        val live = playerPort.snapshot()
        if (live != latestSnapshot) {
            onPlayerSnapshot(live, forceReconcileTarget = false)
        }
    }

    private fun initialOutcomeFor(
        snapshot: PlayerSnapshot,
        scope: AccountScope?,
    ): FetchOutcome {
        val entryId = snapshot.entryId
        val trackInfo = snapshot.trackInfo
        return when {
            entryId == null || scope == null -> FetchOutcome.IdleEmpty
            trackInfo == null -> if (
                snapshot.phase == PlayerPhase.Preparing ||
                snapshot.phase == PlayerPhase.Buffering
            ) {
                FetchOutcome.Loading(null)
            } else {
                FetchOutcome.NoLyrics(null)
            }

            trackInfo.trackId <= 0L -> FetchOutcome.Failed(null, LyricsError.NEEDS_REVIEW)
            else -> FetchOutcome.Loading(
                LoadTarget(
                    scope = scope,
                    entryId = entryId,
                    trackId = trackInfo.trackId,
                ),
            )
        }
    }

    private fun publishState() {
        _state.value = buildUiState()
    }

    private fun buildUiState(): LyricsUiState {
        val body: LyricsBodyState = when (val outcome = fetchOutcome) {
            FetchOutcome.IdleEmpty -> {
                val key = if (latestSnapshot.entryId == null) {
                    LyricsMessageKey.EMPTY_NO_TRACK
                } else {
                    LyricsMessageKey.EMPTY_NO_SCOPE
                }
                LyricsBodyState.Empty(messageKey = key)
            }

            is FetchOutcome.Loading -> LyricsBodyState.Loading()

            is FetchOutcome.NoLyrics -> LyricsBodyState.NoLyrics()

            is FetchOutcome.Instrumental -> LyricsBodyState.Instrumental()

            is FetchOutcome.Failed -> LyricsBodyState.Failed(
                error = outcome.error,
                canRetry = outcome.error.retryable,
                messageKey = mapLyricsErrorMessageKey(outcome.error),
            )

            is FetchOutcome.Available -> {
                val doc = outcome.document
                val availability = extractTrackAvailability(doc)
                val lines = displayLinesFor(doc, selectedMode)
                if (lines.isEmpty()) {
                    LyricsBodyState.Available(
                        scope = doc.scope,
                        trackId = doc.trackId,
                        entryId = outcome.target.entryId,
                        selectedMode = selectedMode,
                        availability = availability,
                        lines = emptyList(),
                        activeLineIndex = -1,
                        missingTrackMessageKey = lyricsMissingTrackMessageKey(selectedMode),
                    )
                } else {
                    val activeIndex = resolveCurrentActiveLineIndex()
                    LyricsBodyState.Available(
                        scope = doc.scope,
                        trackId = doc.trackId,
                        entryId = outcome.target.entryId,
                        selectedMode = selectedMode,
                        availability = availability,
                        lines = lines,
                        activeLineIndex = activeIndex,
                        missingTrackMessageKey = null,
                    )
                }
            }
        }

        return LyricsUiState(
            activeScope = activeScope,
            entryId = latestSnapshot.entryId,
            trackHeader = mapLyricsTrackHeader(latestSnapshot),
            selectedMode = selectedMode,
            body = body,
            anchor = anchor,
            transport = mapLyricsTransport(latestSnapshot),
            scrollFollow = LyricsScrollFollowUiState(
                isUserScrolling = isUserScrolling,
                autoFollowSuspendedUntilMs = autoFollowSuspendedUntilMs,
                scrollRequest = latestScrollRequest,
            ),
            lastSeekFeedbackLineIndex = lastSeekFeedbackLineIndex,
            lastSeekFeedbackToken = lastSeekFeedbackToken,
        )
    }

    companion object {
        /** Idle duration after manual user scroll before auto-follow resumes (SYNTHESIS §5: 3 s). */
        const val DEFAULT_USER_SCROLL_HOLD_MS: Long = 3_000L
    }
}
