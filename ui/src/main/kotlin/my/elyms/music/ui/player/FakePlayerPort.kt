package my.elyms.music.ui.player

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode

/**
 * Recorded command invocation against [FakePlayerPort], exposed for unit test assertions.
 */
sealed interface PlayerPortCommand {
    data object Play : PlayerPortCommand
    data object Pause : PlayerPortCommand
    data object Next : PlayerPortCommand
    data object Previous : PlayerPortCommand
    data class SeekTo(val positionMs: Long) : PlayerPortCommand
    data class SetRepeatMode(val mode: RepeatMode) : PlayerPortCommand
    data class SetShuffle(val enabled: Boolean) : PlayerPortCommand
}

/**
 * In-memory fake [PlayerPort] for UI previews and JVM unit tests.
 *
 * Contract semantics aligned with `docs/t12-player-contract.md`:
 * - Defaults to [PlayerSnapshot] (empty queue, Idle, position 0, unknown duration).
 * - [observe] registers a listener and synchronously delivers the current frame; closing removes it.
 * - Commands only record invocations without auto-mutating the snapshot; callers/tests explicitly
 *   push subsequent frames via [emit] or helper methods, with value-equality deduplication.
 * - Uses only synthetic fake data and never performs real network, account, or media I/O.
 */
class FakePlayerPort(
    initialSnapshot: PlayerSnapshot = PlayerSnapshot(),
) : PlayerPort {

    private class Subscription(
        val listener: (PlayerSnapshot) -> Unit,
        var active: Boolean = true,
    )

    private var currentSnapshot: PlayerSnapshot = initialSnapshot
    private val subscriptions = mutableListOf<Subscription>()
    private val commands = mutableListOf<PlayerPortCommand>()

    val recordedCommands: List<PlayerPortCommand>
        get() = commands.toList()

    val activeObserverCount: Int
        get() = subscriptions.size

    fun clearRecordedCommands() {
        commands.clear()
    }

    override fun snapshot(): PlayerSnapshot = currentSnapshot

    override fun observe(listener: (PlayerSnapshot) -> Unit): AutoCloseable {
        val subscription = Subscription(listener)
        subscriptions += subscription
        listener(currentSnapshot)
        return AutoCloseable {
            if (subscription.active) {
                subscription.active = false
                subscriptions.remove(subscription)
            }
        }
    }

    override fun play() {
        commands += PlayerPortCommand.Play
    }

    override fun pause() {
        commands += PlayerPortCommand.Pause
    }

    override fun next() {
        commands += PlayerPortCommand.Next
    }

    override fun previous() {
        commands += PlayerPortCommand.Previous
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

    /**
     * Pushes a new [PlayerSnapshot]. Duplicate snapshots equal to the current value are suppressed
     * without notifying observers, matching [PlayerPort.observe] contract semantics.
     */
    fun emit(snapshot: PlayerSnapshot): Boolean {
        if (snapshot == currentSnapshot) return false
        currentSnapshot = snapshot
        val snapshotListeners = subscriptions.toList()
        for (subscription in snapshotListeners) {
            if (subscription.active) {
                subscription.listener(snapshot)
            }
        }
        return true
    }

    fun update(transform: (PlayerSnapshot) -> PlayerSnapshot): Boolean =
        emit(transform(currentSnapshot))

    fun advancePhase(
        phase: PlayerPhase,
        error: PlayerError? = if (phase == PlayerPhase.Error) PlayerError.UNKNOWN else null,
    ): Boolean = update { current ->
        current.copy(
            phase = phase,
            error = if (phase == PlayerPhase.Error) (error ?: PlayerError.UNKNOWN) else null,
        )
    }

    fun advancePosition(positionMs: Long): Boolean = update { current ->
        current.copy(positionMs = positionMs)
    }

    fun enterPreview(
        startMs: Long,
        endMs: Long,
        positionMs: Long = 0L,
        phase: PlayerPhase = PlayerPhase.Playing,
    ): Boolean = update { current ->
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs.coerceAtLeast(safeStart)
        current.copy(
            phase = phase,
            positionMs = positionMs,
            durationMs = safeEnd - safeStart,
            quality = null,
            availability = Availability.Preview(safeStart, safeEnd),
            error = null,
        )
    }

    fun failWith(
        error: PlayerError,
        refusal: Refusal? = null,
    ): Boolean = update { current ->
        current.copy(
            phase = PlayerPhase.Error,
            positionMs = 0L,
            durationMs = null,
            quality = null,
            availability = Availability.Blocked(refusal ?: Refusal.UNKNOWN),
            error = error,
        )
    }

    companion object {
        val SAMPLE_ENTRY_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")

        val SAMPLE_TRACK_INFO = PlayerTrackInfo(
            trackId = 1001L,
            mediaId = "demo_media_1001",
            title = "星海航线",
            artist = "示例歌手",
            album = "夜航测试集",
            coverKey = "cover_demo_1001",
        )

        val SAMPLE_LYRICS: List<String> = listOf(
            "风吹过寂静的夜空",
            "星光落在未眠的窗台",
            "沿着旋律驶向远方",
            "直到天明也未曾停歇",
        )

        fun sampleEmpty(): FakePlayerPort = FakePlayerPort(PlayerSnapshot())

        fun samplePlaying(): FakePlayerPort = FakePlayerPort(
            PlayerSnapshot(
                entryId = SAMPLE_ENTRY_ID,
                trackInfo = SAMPLE_TRACK_INFO,
                phase = PlayerPhase.Playing,
                positionMs = 48_000L,
                durationMs = 215_000L,
                quality = Quality.SQ,
                availability = Availability.Full(Quality.SQ, reason = null),
                repeatMode = RepeatMode.ALL,
                shuffle = false,
                error = null,
            ),
        )

        fun samplePreview(): FakePlayerPort = FakePlayerPort(
            PlayerSnapshot(
                entryId = SAMPLE_ENTRY_ID,
                trackInfo = SAMPLE_TRACK_INFO,
                phase = PlayerPhase.Playing,
                positionMs = 3_000L,
                durationMs = 30_000L,
                quality = null,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
                repeatMode = RepeatMode.OFF,
                shuffle = false,
                error = null,
            ),
        )
    }
}
