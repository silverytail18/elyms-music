package my.elyms.music.ui.player

import java.util.UUID
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.PlayerSnapshot

/**
 * Opaque handle binding one slider drag gesture to the queue entry and gesture sequence in which
 * it started. Once invalidated by an entry switch, loss of seekability, cancel, or commit, all
 * subsequent update/finish callbacks carrying this handle are rejected with zero port dispatch.
 */
class SeekGesture internal constructor(
    val entryId: UUID,
    internal val id: Long,
    internal val owner: PlayerUiController,
)

/**
 * Pure Kotlin presentation controller bridging [PlayerPort] snapshots and UI commands.
 *
 * Guarantees:
 * - Never extrapolates playback position; all position updates originate from [PlayerPort] snapshots
 *   except while the user is actively dragging the seek bar.
 * - Each drag gesture is bound to its starting entryId; incoming snapshot position updates for that
 *   same entry do not overwrite the dragged position. Changing entryId, losing valid duration, or
 *   entering a non-seekable phase immediately invalidates the active gesture so stale updates or
 *   releases are rejected. Before dispatching [PlayerPort.seekTo], [finishSeek] re-verifies the
 *   live [PlayerPort.snapshot] for matching entryId and seekability.
 * - Transport commands are both state-gated and per-command throttled against accidental rapid
 *   double-taps. Same-direction skip throttles ([next]/[previous]) persist across entry transitions
 *   while opposite directions time independently; play/pause/retry throttles reset on entry or
 *   phase transitions.
 */
class PlayerUiController(
    private val port: PlayerPort,
    initialLyricsLines: List<String> = emptyList(),
    private val hasPendingQueue: () -> Boolean = { false },
    private val fullTrackDurationMsProvider: () -> Long? = { null },
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val commandThrottleMs: Long = DEFAULT_COMMAND_THROTTLE_MS,
) : AutoCloseable {

    private enum class ThrottledCommand {
        PLAY,
        PAUSE,
        NEXT,
        PREVIOUS,
        RETRY,
    }

    private data class ActiveSeekGesture(
        val id: Long,
        val entryId: UUID,
        val positionMs: Long? = null,
    )

    private var latestSnapshot: PlayerSnapshot = port.snapshot()
    private var nextGestureId: Long = 0L
    private var activeSeek: ActiveSeekGesture? = null
    private var lyricsState: PlayerLyricsPreviewUiState = buildLyricsState(
        lines = initialLyricsLines,
        isExpanded = false,
    )
    private var subscription: AutoCloseable? = null
    private val lastCommandAtMs = mutableMapOf<ThrottledCommand, Long>()

    private val _state = MutableStateFlow(buildUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    /**
     * Subscribes to [PlayerPort.observe] and delivers snapshots into [state]. Idempotent.
     */
    fun start() {
        if (subscription != null) return
        subscription = port.observe { snapshot ->
            onSnapshot(snapshot)
        }
    }

    /**
     * Unsubscribes from [PlayerPort]. Safe to call multiple times.
     */
    fun stop() {
        subscription?.close()
        subscription = null
    }

    override fun close() {
        stop()
    }

    fun play(): Boolean {
        val current = _state.value
        if (!current.controls.canPlay) return false
        if (!tryAcquireThrottle(ThrottledCommand.PLAY)) return false
        port.play()
        syncSnapshotAfterCommand()
        return true
    }

    fun pause(): Boolean {
        val current = _state.value
        if (!current.controls.canPause) return false
        if (!tryAcquireThrottle(ThrottledCommand.PAUSE)) return false
        port.pause()
        syncSnapshotAfterCommand()
        return true
    }

    fun togglePlayPause(): Boolean {
        val current = _state.value
        return if (current.controls.canPause) {
            pause()
        } else {
            play()
        }
    }

    fun retry(): Boolean {
        val current = _state.value
        if (!current.controls.canRetry) return false
        if (!tryAcquireThrottle(ThrottledCommand.RETRY)) return false
        port.play()
        syncSnapshotAfterCommand()
        return true
    }

    fun next(): Boolean {
        val current = _state.value
        if (!current.controls.canSkipNext) return false
        if (!tryAcquireThrottle(ThrottledCommand.NEXT)) return false
        port.next()
        syncSnapshotAfterCommand()
        return true
    }

    fun previous(): Boolean {
        val current = _state.value
        if (!current.controls.canSkipPrevious) return false
        if (!tryAcquireThrottle(ThrottledCommand.PREVIOUS)) return false
        port.previous()
        syncSnapshotAfterCommand()
        return true
    }

    fun cycleRepeatMode() {
        val nextMode = nextRepeatMode(latestSnapshot.repeatMode)
        port.setRepeatMode(nextMode)
        syncSnapshotAfterCommand()
    }

    fun toggleShuffle() {
        port.setShuffle(!latestSnapshot.shuffle)
        syncSnapshotAfterCommand()
    }

    /**
     * Starts a seek drag gesture bound to the current seekable queue entry.
     * Returns null when seeking is disabled or [expectedEntryId] does not match the live entry.
     */
    fun beginSeekGesture(expectedEntryId: UUID? = null): SeekGesture? {
        syncLiveSnapshotBeforeSeek()
        val entryId = latestSnapshot.entryId ?: return null
        if (expectedEntryId != null && expectedEntryId != entryId) return null
        if (activeSeekDurationMs(latestSnapshot) == null) return null
        val hadScrubPosition = activeSeek?.positionMs != null
        val gestureId = ++nextGestureId
        activeSeek = ActiveSeekGesture(
            id = gestureId,
            entryId = entryId,
            positionMs = null,
        )
        if (hadScrubPosition) {
            publishState()
        }
        return SeekGesture(
            entryId = entryId,
            id = gestureId,
            owner = this,
        )
    }

    /**
     * Updates an active [gesture] using a window-relative millisecond value.
     * Rejected once the gesture is invalidated by entry switch, loss of seekability, cancel, or commit.
     */
    fun updateSeekPosition(gesture: SeekGesture, positionMs: Long): Boolean {
        if (gesture.owner !== this) return false
        syncLiveSnapshotBeforeSeek()
        val current = activeSeek ?: return false
        if (current.id != gesture.id || current.entryId != gesture.entryId) return false
        if (latestSnapshot.entryId != gesture.entryId) {
            activeSeek = null
            publishState()
            return false
        }
        val durationMs = activeSeekDurationMs(latestSnapshot)
        if (durationMs == null) {
            activeSeek = null
            publishState()
            return false
        }
        activeSeek = current.copy(positionMs = positionMs.coerceIn(0L, durationMs))
        publishState()
        return true
    }

    /**
     * Updates an active [gesture] from a normalized slider fraction in `[0f, 1f]`.
     * Rejected once the gesture is invalidated by entry switch, loss of seekability, cancel, or commit.
     */
    fun updateSeekFraction(gesture: SeekGesture, fraction: Float): Boolean {
        if (gesture.owner !== this) return false
        syncLiveSnapshotBeforeSeek()
        val current = activeSeek ?: return false
        if (current.id != gesture.id || current.entryId != gesture.entryId) return false
        if (latestSnapshot.entryId != gesture.entryId) {
            activeSeek = null
            publishState()
            return false
        }
        val targetMs = fractionToWindowPositionMs(fraction, latestSnapshot)
        if (targetMs == null) {
            activeSeek = null
            publishState()
            return false
        }
        activeSeek = current.copy(positionMs = targetMs)
        publishState()
        return true
    }

    /**
     * Commits [gesture] by re-verifying live [PlayerPort.snapshot] entryId and seekability before
     * dispatching [PlayerPort.seekTo] at most once. Returns false with zero dispatch if stale.
     */
    fun finishSeek(gesture: SeekGesture): Boolean {
        if (gesture.owner !== this) return false
        return commitActiveSeek(
            expectedEntryId = gesture.entryId,
            expectedGestureId = gesture.id,
        )
    }

    /**
     * Cancels [gesture] without affecting any newer gesture that may already be active.
     */
    fun cancelSeek(gesture: SeekGesture): Boolean {
        if (gesture.owner !== this) return false
        val current = activeSeek ?: return false
        if (current.id != gesture.id || current.entryId != gesture.entryId) return false
        activeSeek = null
        publishState()
        return true
    }

    /**
     * Begins a seek drag using a window-relative millisecond value, optionally constrained to
     * [expectedEntryId]. Ignored when seeking is disabled or the entry does not match.
     */
    fun startSeek(positionMs: Long, expectedEntryId: UUID? = null): Boolean {
        syncLiveSnapshotBeforeSeek()
        val entryId = latestSnapshot.entryId ?: return false
        if (expectedEntryId != null && expectedEntryId != entryId) return false
        val durationMs = activeSeekDurationMs(latestSnapshot) ?: return false
        activeSeek = ActiveSeekGesture(
            id = ++nextGestureId,
            entryId = entryId,
            positionMs = positionMs.coerceIn(0L, durationMs),
        )
        publishState()
        return true
    }

    /**
     * Updates the in-flight seek drag position in window-relative milliseconds, optionally
     * constrained to [expectedEntryId].
     */
    fun updateSeekPosition(positionMs: Long, expectedEntryId: UUID? = null): Boolean {
        syncLiveSnapshotBeforeSeek()
        val entryId = latestSnapshot.entryId ?: return false
        if (expectedEntryId != null && expectedEntryId != entryId) return false
        val durationMs = activeSeekDurationMs(latestSnapshot) ?: return false
        val clamped = positionMs.coerceIn(0L, durationMs)
        val current = activeSeek
        activeSeek = if (current != null && current.entryId == entryId) {
            current.copy(positionMs = clamped)
        } else {
            ActiveSeekGesture(
                id = ++nextGestureId,
                entryId = entryId,
                positionMs = clamped,
            )
        }
        publishState()
        return true
    }

    /**
     * Updates the in-flight seek drag position from a normalized slider fraction in `[0f, 1f]`,
     * optionally constrained to [expectedEntryId]. When whole-track preview projection is active,
     * maps the whole-track fraction back into clamped window-relative milliseconds (`0..durationMs`).
     */
    fun updateSeekFraction(fraction: Float, expectedEntryId: UUID? = null): Boolean {
        syncLiveSnapshotBeforeSeek()
        val entryId = latestSnapshot.entryId ?: return false
        if (expectedEntryId != null && expectedEntryId != entryId) return false
        val targetMs = fractionToWindowPositionMs(fraction, latestSnapshot) ?: return false
        return updateSeekPosition(targetMs, expectedEntryId = entryId)
    }

    /**
     * Commits the active drag after re-verifying live [PlayerPort.snapshot] entryId and seekability,
     * dispatching [PlayerPort.seekTo] at most once. No-op when not scrubbing or stale.
     */
    fun finishSeek(expectedEntryId: UUID? = null): Boolean =
        commitActiveSeek(expectedEntryId = expectedEntryId)

    /**
     * Aborts the active drag and immediately restores the latest snapshot position without
     * calling [PlayerPort.seekTo].
     */
    fun cancelSeek(expectedEntryId: UUID? = null): Boolean {
        val current = activeSeek ?: return false
        if (expectedEntryId != null && current.entryId != expectedEntryId) return false
        activeSeek = null
        publishState()
        return true
    }

    /**
     * Injects plain-text preview lyrics lines (fake/stub data in E5; no timeline sync engine).
     */
    fun setPreviewLyrics(lines: List<String>) {
        lyricsState = buildLyricsState(lines = lines, isExpanded = lyricsState.isExpanded)
        publishState()
    }

    fun setPreviewLyricLines(lines: List<LyricLine>) {
        setPreviewLyrics(lines.map { it.text })
    }

    fun toggleLyricsPreview() {
        lyricsState = lyricsState.copy(isExpanded = !lyricsState.isExpanded)
        publishState()
    }

    private fun commitActiveSeek(
        expectedEntryId: UUID? = null,
        expectedGestureId: Long? = null,
    ): Boolean {
        val current = activeSeek ?: return false
        if (expectedGestureId != null && current.id != expectedGestureId) return false
        if (expectedEntryId != null && current.entryId != expectedEntryId) return false

        val targetMs = current.positionMs
        if (targetMs == null) {
            activeSeek = null
            publishState()
            return false
        }

        val liveSnapshot = port.snapshot()
        if (liveSnapshot != latestSnapshot) {
            onSnapshot(liveSnapshot)
        }
        val liveDurationMs = activeSeekDurationMs(liveSnapshot)
        if (
            liveSnapshot.entryId != current.entryId ||
            (expectedEntryId != null && liveSnapshot.entryId != expectedEntryId) ||
            liveDurationMs == null
        ) {
            if (activeSeek?.id == current.id) {
                activeSeek = null
                publishState()
            }
            return false
        }

        val clampedMs = targetMs.coerceIn(0L, liveDurationMs)
        activeSeek = null
        publishState()
        port.seekTo(clampedMs)
        syncSnapshotAfterCommand()
        return true
    }

    private fun fractionToWindowPositionMs(
        fraction: Float,
        snapshot: PlayerSnapshot,
    ): Long? {
        val durationMs = activeSeekDurationMs(snapshot) ?: return null
        val clampedFraction = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        val preview = snapshot.availability as? Availability.Preview
        val fullTrackDurationMs = if (preview != null) {
            val safeEnd = preview.endMs.coerceAtLeast(preview.startMs.coerceAtLeast(0L))
            fullTrackDurationMsProvider()?.takeIf { it > 0L && it >= safeEnd }
        } else {
            null
        }
        return if (preview != null && fullTrackDurationMs != null) {
            val safeStart = preview.startMs.coerceAtLeast(0L)
            val rawTrackMs = (clampedFraction.toDouble() * fullTrackDurationMs.toDouble()).roundToLong()
            (rawTrackMs - safeStart).coerceIn(0L, durationMs)
        } else {
            (clampedFraction.toDouble() * durationMs.toDouble()).roundToLong()
        }
    }

    private fun onSnapshot(next: PlayerSnapshot) {
        val previous = latestSnapshot
        latestSnapshot = next

        if (previous.entryId != next.entryId) {
            activeSeek = null
            clearPlaybackCommandThrottles()
        } else {
            if (previous.phase != next.phase) {
                clearPlaybackCommandThrottles()
            }
            if (activeSeek != null && activeSeekDurationMs(next) == null) {
                activeSeek = null
            }
        }
        publishState()
    }

    private fun clearPlaybackCommandThrottles() {
        lastCommandAtMs.remove(ThrottledCommand.PLAY)
        lastCommandAtMs.remove(ThrottledCommand.PAUSE)
        lastCommandAtMs.remove(ThrottledCommand.RETRY)
    }

    private fun syncLiveSnapshotBeforeSeek() {
        val live = port.snapshot()
        if (live != latestSnapshot) {
            onSnapshot(live)
        }
    }

    private fun syncSnapshotAfterCommand() {
        val current = port.snapshot()
        if (current != latestSnapshot) {
            onSnapshot(current)
        }
    }

    private fun activeSeekDurationMs(snapshot: PlayerSnapshot = latestSnapshot): Long? {
        if (snapshot.entryId == null) return null
        if (snapshot.phase !in SEEKABLE_PHASES) return null
        return snapshot.durationMs?.takeIf { it > 0L }
    }

    private fun tryAcquireThrottle(command: ThrottledCommand): Boolean {
        val now = clockMs()
        val last = lastCommandAtMs[command]
        if (last != null && commandThrottleMs > 0L && (now - last) < commandThrottleMs) {
            return false
        }
        lastCommandAtMs[command] = now
        return true
    }

    private fun publishState() {
        _state.value = buildUiState()
    }

    private fun buildUiState(): PlayerUiState = mapPlayerUiState(
        snapshot = latestSnapshot,
        scrubPositionMs = activeSeek?.positionMs,
        lyrics = lyricsState,
        hasPendingQueue = hasPendingQueue(),
        fullTrackDurationMs = fullTrackDurationMsProvider(),
    )

    private fun buildLyricsState(
        lines: List<String>,
        isExpanded: Boolean,
    ): PlayerLyricsPreviewUiState = PlayerLyricsPreviewUiState(
        lines = lines.map { it.trim() }.filter { it.isNotEmpty() },
        isExpanded = isExpanded,
    )

    companion object {
        const val DEFAULT_COMMAND_THROTTLE_MS = 250L

        private val SEEKABLE_PHASES = setOf(
            PlayerPhase.Buffering,
            PlayerPhase.Ready,
            PlayerPhase.Playing,
            PlayerPhase.Paused,
        )
    }
}
