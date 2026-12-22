package my.elyms.music.ui.history

import java.time.ZoneId
import java.util.UUID
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistorySnapshot
import my.elyms.music.domain.HistoryTrack
import my.elyms.music.domain.PlaybackQueue
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.QueueItem

/**
 * Single aggregated song row rendered on the local playback history page.
 * Derived directly from [HistorySnapshot.byTrack] without duplicating aggregation logic in UI.
 */
data class HistoryTrackRowItem(
    val trackId: Long,
    val mediaId: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val coverKey: String?,
    val lastPlayedAtMs: Long,
    val lastPlayedLabel: String,
    val playCount: Int,
    val playCountLabel: String,
)

sealed interface HistoryContentState {
    val scope: AccountScope

    data class Loading(
        override val scope: AccountScope,
    ) : HistoryContentState

    data class Empty(
        override val scope: AccountScope,
        val title: String = DEFAULT_EMPTY_TITLE,
        val subtitle: String = DEFAULT_EMPTY_SUBTITLE,
    ) : HistoryContentState

    data class Content(
        override val scope: AccountScope,
        val items: List<HistoryTrackRowItem>,
        val totalPlayRecords: Int,
    ) : HistoryContentState

    companion object {
        const val DEFAULT_EMPTY_TITLE = "暂无播放历史"
        const val DEFAULT_EMPTY_SUBTITLE = "整曲实际起播后会自动按歌曲记录在这里"
    }
}

enum class ClearHistoryConfirmState {
    Hidden,
    AwaitingConfirmation,
    Clearing,
}

data class HistoryUiState(
    val activeScope: AccountScope,
    val content: HistoryContentState = HistoryContentState.Loading(activeScope),
    val clearConfirmState: ClearHistoryConfirmState = ClearHistoryConfirmState.Hidden,
    val feedbackMessage: String? = null,
) {
    val canRequestClear: Boolean
        get() = content is HistoryContentState.Content &&
            clearConfirmState == ClearHistoryConfirmState.Hidden

    val isClearDialogVisible: Boolean
        get() = clearConfirmState == ClearHistoryConfirmState.AwaitingConfirmation

    val isClearing: Boolean
        get() = clearConfirmState == ClearHistoryConfirmState.Clearing
}

/**
 * Command surface for replaying a song from playback history.
 */
fun interface HistoryReplayCommand {
    fun replay(trackId: Long, mediaId: String): Boolean
}

/**
 * Default replay path routed strictly through existing :domain playback contracts:
 * 1. Enqueue a fresh [QueueItem] immediately after current (or as current when empty) via [PlaybackQueue.enqueueNext].
 * 2. If the queue was non-empty, advance to the newly enqueued item via [PlayerPort.next].
 * 3. Ensure active playback intent via [PlayerPort.play].
 */
class QueuePlayerHistoryReplayCommand(
    private val playbackQueue: PlaybackQueue,
    private val playerPort: PlayerPort,
    private val entryIdFactory: () -> UUID = { UUID.randomUUID() },
) : HistoryReplayCommand {
    override fun replay(trackId: Long, mediaId: String): Boolean {
        val item = QueueItem(
            trackId = trackId,
            mediaId = mediaId,
            entryId = entryIdFactory(),
        )
        val wasEmpty = playbackQueue.current() == null
        if (!playbackQueue.enqueueNext(item)) {
            return false
        }
        if (!wasEmpty) {
            playerPort.next()
        }
        playerPort.play()
        return true
    }
}

/**
 * Synchronously shields the rendered UI state on the first frame of an [AccountScope] switch
 * so stale history entries or confirmation dialogs from a previous generation are never rendered.
 */
fun resolveScopedHistoryUiState(
    expectedScope: AccountScope,
    state: HistoryUiState,
): HistoryUiState {
    if (state.activeScope == expectedScope && state.content.scope == expectedScope) {
        return state
    }
    return HistoryUiState(activeScope = expectedScope)
}

/**
 * Pure mapper converting a [HistorySnapshot] into [HistoryContentState] using [HistorySnapshot.byTrack].
 * Returns null when [snapshot] belongs to a different [AccountScope] so stale frames are discarded.
 */
fun mapHistorySnapshot(
    expectedScope: AccountScope,
    snapshot: HistorySnapshot,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): HistoryContentState? {
    if (snapshot.scope != expectedScope) return null
    val aggregated = snapshot.byTrack
    if (aggregated.isEmpty()) {
        return HistoryContentState.Empty(scope = expectedScope)
    }
    return HistoryContentState.Content(
        scope = expectedScope,
        items = aggregated.map { track ->
            mapHistoryTrackRow(track = track, nowMs = nowMs, zoneId = zoneId)
        },
        totalPlayRecords = snapshot.entries.size,
    )
}

fun mapHistoryTrackRow(
    track: HistoryTrack,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): HistoryTrackRowItem {
    val latest = track.latest
    return HistoryTrackRowItem(
        trackId = latest.trackId,
        mediaId = latest.mediaId,
        title = latest.title,
        artist = latest.artist,
        album = latest.album,
        coverKey = latest.coverKey,
        lastPlayedAtMs = track.lastPlayedAtMs,
        lastPlayedLabel = formatHistoryPlayedAt(
            playedAtMs = track.lastPlayedAtMs,
            nowMs = nowMs,
            zoneId = zoneId,
        ),
        playCount = track.count,
        playCountLabel = "播放 ${track.count} 次",
    )
}
