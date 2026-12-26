package my.elyms.music.ui.player

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Downgrade
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode

/**
 * Stable semantic copy keys for player states and errors.
 * Never embeds raw exceptions, source error text, URLs, or credential material.
 */
enum class PlayerMessageKey {
    EMPTY_QUEUE,
    LOADING_QUEUE,
    PREPARING_TRACK,
    BUFFERING_TRACK,
    ERROR_NETWORK,
    ERROR_REFUSED,
    ERROR_REFUSED_REGION,
    ERROR_REFUSED_PAYMENT,
    ERROR_REFUSED_REMOVED,
    ERROR_DECRYPTION,
    ERROR_DECODE,
    ERROR_UNKNOWN,
}

fun playerMessageText(key: PlayerMessageKey): String = when (key) {
    PlayerMessageKey.EMPTY_QUEUE -> "播放队列为空"
    PlayerMessageKey.LOADING_QUEUE -> "正在载入播放队列…"
    PlayerMessageKey.PREPARING_TRACK -> "正在准备播放…"
    PlayerMessageKey.BUFFERING_TRACK -> "正在缓冲音频…"
    PlayerMessageKey.ERROR_NETWORK -> "网络异常，音频加载失败，请稍后重试"
    PlayerMessageKey.ERROR_REFUSED -> "当前账号暂无该曲目的播放权益"
    PlayerMessageKey.ERROR_REFUSED_REGION -> "受地区版权限制，当前曲目无法播放"
    PlayerMessageKey.ERROR_REFUSED_PAYMENT -> "该曲目需要相应会员或专辑权益"
    PlayerMessageKey.ERROR_REFUSED_REMOVED -> "该曲目已下架，暂时无法播放"
    PlayerMessageKey.ERROR_DECRYPTION -> "音频解密失败，当前曲目暂无法播放"
    PlayerMessageKey.ERROR_DECODE -> "音频解码失败，当前设备不支持该格式"
    PlayerMessageKey.ERROR_UNKNOWN -> "播放遇到异常，请切换其他曲目"
}

/**
 * Distinguishes the three loading presentations required on the player page:
 * - [AwaitingItem]: no active queue entry yet while queue/playback is loading.
 * - [Preparing]: active entry selected, resolving/preparing playback source.
 * - [Buffering]: source loaded, buffering audio data.
 */
enum class PlayerLoadingKind {
    AwaitingItem,
    Preparing,
    Buffering,
}

/**
 * Actual playback tier capsule (capped at SQ per DECISION.md; Hi-Res/臻品 are never shown).
 */
data class QualityBadgeUiState(
    val quality: Quality,
    val label: String,
    val isDowngraded: Boolean = false,
    val downgradeReason: Downgrade? = null,
)

/**
 * Preview window metadata and track highlight bounds.
 *
 * When full-track duration is absent from [PlayerSnapshot] (the default in W-CON),
 * the progress axis renders the playable preview clip (`[0f, 1f]` highlighted) while
 * still exposing whole-track cursor coordinates (`startMs + positionMs`).
 */
data class PreviewWindowUiState(
    val startMs: Long,
    val endMs: Long,
    val trackPositionMs: Long,
    val highlightStartFraction: Float,
    val highlightEndFraction: Float,
    val trackCursorFraction: Float,
    val label: String = PREVIEW_BADGE_LABEL,
    val rangeLabel: String = "${formatDurationMs(startMs)} - ${formatDurationMs(endMs)}",
)

data class PlayerProgressUiState(
    val positionMs: Long = 0L,
    val durationMs: Long? = null,
    val progressFraction: Float = 0f,
    val isScrubbing: Boolean = false,
    val seekEnabled: Boolean = false,
    val formattedPosition: String = formatDurationMs(0L),
    val formattedDuration: String = UNKNOWN_DURATION_LABEL,
    val previewWindow: PreviewWindowUiState? = null,
) {
    val isPreview: Boolean get() = previewWindow != null

    /**
     * Slider thumb position in `[0f, 1f]`. Matches [progressFraction] in clip-segment mode and
     * projects onto whole-track coordinates when full-track preview duration is available.
     */
    val sliderFraction: Float
        get() = previewWindow?.trackCursorFraction ?: progressFraction
}

data class PlayerTrackContent(
    val entryId: UUID,
    val title: String,
    val artist: String,
    val album: String?,
    val coverKey: String?,
    val hasMetadata: Boolean,
    val qualityBadge: QualityBadgeUiState?,
    val trackId: Long? = null,
)

sealed interface PlayerContentState {
    data class Empty(
        val messageKey: PlayerMessageKey = PlayerMessageKey.EMPTY_QUEUE,
    ) : PlayerContentState

    data class Loading(
        val kind: PlayerLoadingKind,
        val messageKey: PlayerMessageKey,
        val content: PlayerTrackContent?,
    ) : PlayerContentState

    data class Error(
        val error: PlayerError,
        val refusal: Refusal?,
        val messageKey: PlayerMessageKey,
        val canRetry: Boolean,
        val content: PlayerTrackContent?,
    ) : PlayerContentState

    data class Content(
        val phase: PlayerPhase,
        val content: PlayerTrackContent,
    ) : PlayerContentState
}

data class PlayerModeUiState(
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
) {
    val repeatLabel: String
        get() = when (repeatMode) {
            RepeatMode.OFF -> "顺序播放"
            RepeatMode.ALL -> "列表循环"
            RepeatMode.ONE -> "单曲循环"
        }

    val shuffleLabel: String
        get() = if (shuffle) "随机已开" else "随机已关"
}

data class PlayerControlsUiState(
    val isPlaying: Boolean = false,
    val isBusy: Boolean = false,
    val canTogglePlayPause: Boolean = false,
    val canPlay: Boolean = false,
    val canPause: Boolean = false,
    val canSkipNext: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val canRetry: Boolean = false,
)

data class PlayerLyricsPreviewUiState(
    val entryLabel: String = "歌词",
    val lines: List<String> = emptyList(),
    val emptyLabel: String = "暂无歌词",
    val isExpanded: Boolean = false,
) {
    val hasLyrics: Boolean get() = lines.isNotEmpty()
}

data class PlayerUiState(
    val phase: PlayerPhase = PlayerPhase.Idle,
    val entryId: UUID? = null,
    val contentState: PlayerContentState = PlayerContentState.Empty(),
    val progress: PlayerProgressUiState = PlayerProgressUiState(),
    val mode: PlayerModeUiState = PlayerModeUiState(),
    val controls: PlayerControlsUiState = PlayerControlsUiState(),
    val lyrics: PlayerLyricsPreviewUiState = PlayerLyricsPreviewUiState(),
)

const val UNKNOWN_TRACK_TITLE = "未知曲目"
const val UNKNOWN_ARTIST_NAME = "未知歌手"
const val UNKNOWN_DURATION_LABEL = "--:--"
const val PREVIEW_BADGE_LABEL = "试听"

private val SEEKABLE_PHASES = setOf(
    PlayerPhase.Buffering,
    PlayerPhase.Ready,
    PlayerPhase.Playing,
    PlayerPhase.Paused,
)

/**
 * Cycles repeat mode in fixed order: OFF -> ALL -> ONE -> OFF.
 */
fun nextRepeatMode(current: RepeatMode): RepeatMode = when (current) {
    RepeatMode.OFF -> RepeatMode.ALL
    RepeatMode.ALL -> RepeatMode.ONE
    RepeatMode.ONE -> RepeatMode.OFF
}

fun qualityBadgeLabel(quality: Quality): String = when (quality) {
    Quality.STANDARD -> "标准"
    Quality.HQ -> "HQ"
    Quality.SQ -> "SQ"
}

fun formatDurationMs(durationMs: Long?): String {
    if (durationMs == null || durationMs < 0L) return UNKNOWN_DURATION_LABEL
    val totalSeconds = durationMs / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    val mm = minutes.toString().padStart(2, '0')
    val ss = seconds.toString().padStart(2, '0')
    return if (hours > 0L) "$hours:$mm:$ss" else "$mm:$ss"
}

/**
 * Pure presentation mapper from [PlayerSnapshot] + optional active scrub position + preview lyrics
 * to [PlayerUiState].
 *
 * - Never extrapolates playback position; position comes solely from [snapshot] or active user drag.
 * - `Availability.Blocked(Refusal.UNCONFIRMED)` is never treated as an error unless
 *   `snapshot.phase == PlayerPhase.Error`.
 * - [fullTrackDurationMs] is an optional future hook for whole-track preview coordinate projection;
 *   when null (default), Preview renders strictly in clip-segment mode per `docs/t12-player-contract.md`.
 */
fun mapPlayerUiState(
    snapshot: PlayerSnapshot,
    scrubPositionMs: Long? = null,
    lyrics: PlayerLyricsPreviewUiState = PlayerLyricsPreviewUiState(),
    hasPendingQueue: Boolean = false,
    fullTrackDurationMs: Long? = null,
): PlayerUiState {
    val entryId = snapshot.entryId
    val trackContent = entryId?.let { mapTrackContent(it, snapshot) }
    val progress = mapProgress(
        snapshot = snapshot,
        scrubPositionMs = scrubPositionMs,
        fullTrackDurationMs = fullTrackDurationMs,
    )
    val contentState = mapContentState(
        snapshot = snapshot,
        trackContent = trackContent,
        hasPendingQueue = hasPendingQueue,
    )
    val controls = mapControls(
        snapshot = snapshot,
        contentState = contentState,
    )
    return PlayerUiState(
        phase = snapshot.phase,
        entryId = entryId,
        contentState = contentState,
        progress = progress,
        mode = PlayerModeUiState(
            repeatMode = snapshot.repeatMode,
            shuffle = snapshot.shuffle,
        ),
        controls = controls,
        lyrics = lyrics,
    )
}

private fun mapTrackContent(
    entryId: UUID,
    snapshot: PlayerSnapshot,
): PlayerTrackContent {
    val info = snapshot.trackInfo
    val title = info?.title?.takeIf { it.isNotBlank() } ?: UNKNOWN_TRACK_TITLE
    val artist = info?.artist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST_NAME
    val album = info?.album?.takeIf { it.isNotBlank() }
    val qualityBadge = mapQualityBadge(snapshot)
    return PlayerTrackContent(
        entryId = entryId,
        title = title,
        artist = artist,
        album = album,
        coverKey = info?.coverKey,
        hasMetadata = info != null,
        qualityBadge = qualityBadge,
        trackId = info?.trackId,
    )
}

private fun mapQualityBadge(snapshot: PlayerSnapshot): QualityBadgeUiState? {
    val resolvedQuality = when (val availability = snapshot.availability) {
        is Availability.Preview -> null
        is Availability.Full -> snapshot.quality ?: availability.requested
        is Availability.Blocked -> snapshot.quality
    } ?: return null
    val downgrade = (snapshot.availability as? Availability.Full)?.reason
    return QualityBadgeUiState(
        quality = resolvedQuality,
        label = qualityBadgeLabel(resolvedQuality),
        isDowngraded = downgrade != null,
        downgradeReason = downgrade,
    )
}

private fun mapContentState(
    snapshot: PlayerSnapshot,
    trackContent: PlayerTrackContent?,
    hasPendingQueue: Boolean,
): PlayerContentState {
    if (snapshot.phase == PlayerPhase.Error) {
        val error = snapshot.error ?: PlayerError.UNKNOWN
        val refusal = (snapshot.availability as? Availability.Blocked)?.reason
        val messageKey = mapErrorMessageKey(error, refusal)
        val canRetry = error.retryable && snapshot.entryId != null
        return PlayerContentState.Error(
            error = error,
            refusal = refusal,
            messageKey = messageKey,
            canRetry = canRetry,
            content = trackContent,
        )
    }

    if (snapshot.entryId == null) {
        val isAwaitingItem = snapshot.phase == PlayerPhase.Preparing ||
            snapshot.phase == PlayerPhase.Buffering ||
            (hasPendingQueue && snapshot.phase == PlayerPhase.Idle)
        return if (isAwaitingItem) {
            PlayerContentState.Loading(
                kind = PlayerLoadingKind.AwaitingItem,
                messageKey = PlayerMessageKey.LOADING_QUEUE,
                content = null,
            )
        } else {
            PlayerContentState.Empty(PlayerMessageKey.EMPTY_QUEUE)
        }
    }

    val nonNullTrackContent = checkNotNull(trackContent)
    return when (snapshot.phase) {
        PlayerPhase.Preparing -> PlayerContentState.Loading(
            kind = PlayerLoadingKind.Preparing,
            messageKey = PlayerMessageKey.PREPARING_TRACK,
            content = nonNullTrackContent,
        )

        PlayerPhase.Buffering -> PlayerContentState.Loading(
            kind = PlayerLoadingKind.Buffering,
            messageKey = PlayerMessageKey.BUFFERING_TRACK,
            content = nonNullTrackContent,
        )

        PlayerPhase.Idle,
        PlayerPhase.Ready,
        PlayerPhase.Playing,
        PlayerPhase.Paused,
        PlayerPhase.Ended,
        -> PlayerContentState.Content(
            phase = snapshot.phase,
            content = nonNullTrackContent,
        )

        PlayerPhase.Error -> error("unreachable")
    }
}

private fun mapErrorMessageKey(
    error: PlayerError,
    refusal: Refusal?,
): PlayerMessageKey = when (error) {
    PlayerError.NETWORK -> PlayerMessageKey.ERROR_NETWORK
    PlayerError.REFUSED -> when (refusal) {
        Refusal.REGION -> PlayerMessageKey.ERROR_REFUSED_REGION
        Refusal.PAYMENT -> PlayerMessageKey.ERROR_REFUSED_PAYMENT
        Refusal.REMOVED -> PlayerMessageKey.ERROR_REFUSED_REMOVED
        else -> PlayerMessageKey.ERROR_REFUSED
    }

    PlayerError.DECRYPTION -> PlayerMessageKey.ERROR_DECRYPTION
    PlayerError.DECODE -> PlayerMessageKey.ERROR_DECODE
    PlayerError.UNKNOWN -> PlayerMessageKey.ERROR_UNKNOWN
}

private fun mapProgress(
    snapshot: PlayerSnapshot,
    scrubPositionMs: Long?,
    fullTrackDurationMs: Long?,
): PlayerProgressUiState {
    val validDurationMs = snapshot.durationMs?.takeIf { it > 0L }
    val seekEnabled = snapshot.entryId != null &&
        validDurationMs != null &&
        snapshot.phase in SEEKABLE_PHASES
    val isScrubbing = seekEnabled && scrubPositionMs != null
    val rawPositionMs = if (seekEnabled && scrubPositionMs != null) scrubPositionMs else snapshot.positionMs
    val clampedPositionMs = when {
        validDurationMs != null -> rawPositionMs.coerceIn(0L, validDurationMs)
        else -> rawPositionMs.coerceAtLeast(0L)
    }
    val progressFraction = if (validDurationMs != null) {
        (clampedPositionMs.toFloat() / validDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val previewWindow = (snapshot.availability as? Availability.Preview)?.let { preview ->
        val safeStart = preview.startMs.coerceAtLeast(0L)
        val safeEnd = preview.endMs.coerceAtLeast(safeStart)
        val trackPositionMs = (safeStart + clampedPositionMs).coerceIn(safeStart, maxOf(safeEnd, safeStart))
        val validFullDuration = fullTrackDurationMs?.takeIf { it > 0L && it >= safeEnd }
        val highlightStart = if (validFullDuration != null) {
            (safeStart.toFloat() / validFullDuration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val highlightEnd = if (validFullDuration != null) {
            (safeEnd.toFloat() / validFullDuration.toFloat()).coerceIn(highlightStart, 1f)
        } else {
            1f
        }
        val trackCursor = if (validFullDuration != null) {
            (trackPositionMs.toFloat() / validFullDuration.toFloat()).coerceIn(highlightStart, highlightEnd)
        } else {
            progressFraction
        }
        PreviewWindowUiState(
            startMs = safeStart,
            endMs = safeEnd,
            trackPositionMs = trackPositionMs,
            highlightStartFraction = highlightStart,
            highlightEndFraction = highlightEnd,
            trackCursorFraction = trackCursor,
        )
    }

    return PlayerProgressUiState(
        positionMs = clampedPositionMs,
        durationMs = validDurationMs,
        progressFraction = progressFraction,
        isScrubbing = isScrubbing,
        seekEnabled = seekEnabled,
        formattedPosition = formatDurationMs(clampedPositionMs),
        formattedDuration = formatDurationMs(validDurationMs),
        previewWindow = previewWindow,
    )
}

private fun mapControls(
    snapshot: PlayerSnapshot,
    contentState: PlayerContentState,
): PlayerControlsUiState {
    val hasEntry = snapshot.entryId != null
    val isPlaying = snapshot.isPlaying
    val isBusy = snapshot.phase == PlayerPhase.Preparing || snapshot.phase == PlayerPhase.Buffering
    val canRetry = (contentState as? PlayerContentState.Error)?.canRetry == true

    val canPause = hasEntry && (isPlaying || isBusy)
    val canPlay = hasEntry && when (snapshot.phase) {
        PlayerPhase.Idle,
        PlayerPhase.Ready,
        PlayerPhase.Paused,
        PlayerPhase.Ended,
        -> true

        PlayerPhase.Error -> canRetry
        PlayerPhase.Preparing,
        PlayerPhase.Buffering,
        PlayerPhase.Playing,
        -> false
    }

    return PlayerControlsUiState(
        isPlaying = isPlaying,
        isBusy = isBusy,
        canTogglePlayPause = canPlay || canPause,
        canPlay = canPlay,
        canPause = canPause,
        canSkipNext = hasEntry,
        canSkipPrevious = hasEntry,
        canRetry = canRetry,
    )
}
