package my.elyms.music.ui.player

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
 * Pure Kotlin presentation controller bridging [PlayerPort] snapshots and UI commands.
 *
 * Guarantees:
 * - Never extrapolates playback position; all position updates originate from [PlayerPort] snapshots
 *   except while the user is actively dragging the seek bar.
 * - During an active seek drag, incoming snapshot position updates do not overwrite the dragged
 *   position. Releasing the drag dispatches [PlayerPort.seekTo] exactly once with a duration-clamped
 *   window-relative value; cancelling restores the latest snapshot position without dispatching.
 * - Changing entryId, losing valid duration, or entering a non-seekable phase cancels any in-flight
 *   drag so stale seeks are never sent to a newly selected track.
 * - Transport commands are both state-gated and per-command throttled against accidental rapid
 *   double-taps; snapshot state transitions clear stale throttle locks immediately.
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

    private var latestSnapshot: PlayerSnapshot = port.snapshot()
    private var scrubPositionMs: Long? = null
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
     * Begins or updates a seek drag using a window-relative millisecond value.
     * Ignored when seeking is disabled (e.g. unknown/zero duration or non-seekable phase).
     */
    fun startSeek(positionMs: Long): Boolean {
        val durationMs = activeSeekDurationMs() ?: return false
        scrubPositionMs = positionMs.coerceIn(0L, durationMs)
        publishState()
        return true
    }

    /**
     * Updates the in-flight seek drag position in window-relative milliseconds.
     * Also enters scrubbing mode if called directly by a slider drag callback.
     */
    fun updateSeekPosition(positionMs: Long): Boolean {
        val durationMs = activeSeekDurationMs() ?: return false
        scrubPositionMs = positionMs.coerceIn(0L, durationMs)
        publishState()
        return true
    }

    /**
     * Updates the in-flight seek drag position from a normalized slider fraction in `[0f, 1f]`.
     * When whole-track preview projection is active, maps the whole-track fraction back into
     * clamped window-relative milliseconds (`0..durationMs`).
     */
    fun updateSeekFraction(fraction: Float): Boolean {
        val durationMs = activeSeekDurationMs() ?: return false
        val clampedFraction = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        val preview = latestSnapshot.availability as? Availability.Preview
        val fullTrackDurationMs = if (preview != null) {
            val safeEnd = preview.endMs.coerceAtLeast(preview.startMs.coerceAtLeast(0L))
            fullTrackDurationMsProvider()?.takeIf { it > 0L && it >= safeEnd }
        } else {
            null
        }
        val targetMs = if (preview != null && fullTrackDurationMs != null) {
            val safeStart = preview.startMs.coerceAtLeast(0L)
            val rawTrackMs = (clampedFraction.toDouble() * fullTrackDurationMs.toDouble()).roundToLong()
            (rawTrackMs - safeStart).coerceIn(0L, durationMs)
        } else {
            (clampedFraction.toDouble() * durationMs.toDouble()).roundToLong()
        }
        return updateSeekPosition(targetMs)
    }

    /**
     * Commits the active drag by dispatching [PlayerPort.seekTo] exactly once with the clamped
     * target position, then exits scrubbing mode. No-op when not currently scrubbing.
     */
    fun finishSeek(): Boolean {
        val targetMs = scrubPositionMs ?: return false
        val durationMs = activeSeekDurationMs()
        scrubPositionMs = null
        if (durationMs == null) {
            publishState()
            return false
        }
        val clampedMs = targetMs.coerceIn(0L, durationMs)
        publishState()
        port.seekTo(clampedMs)
        syncSnapshotAfterCommand()
        return true
    }

    /**
     * Aborts the active drag and immediately restores the latest snapshot position without
     * calling [PlayerPort.seekTo].
     */
    fun cancelSeek(): Boolean {
        if (scrubPositionMs == null) return false
        scrubPositionMs = null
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

    private fun onSnapshot(next: PlayerSnapshot) {
        val previous = latestSnapshot
        latestSnapshot = next

        if (previous.entryId != next.entryId) {
            scrubPositionMs = null
            lastCommandAtMs.clear()
        } else {
            if (previous.phase != next.phase) {
                lastCommandAtMs.remove(ThrottledCommand.PLAY)
                lastCommandAtMs.remove(ThrottledCommand.PAUSE)
                lastCommandAtMs.remove(ThrottledCommand.RETRY)
            }
            if (scrubPositionMs != null && activeSeekDurationMs(next) == null) {
                scrubPositionMs = null
            }
        }
        publishState()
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
        scrubPositionMs = scrubPositionMs,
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
