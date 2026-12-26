package my.elyms.music.ui.lyrics

import java.util.UUID
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.LyricsDocument
import my.elyms.music.domain.LyricsError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.TimedLine
import my.elyms.music.domain.TimedWord
import my.elyms.music.ui.player.PREVIEW_BADGE_LABEL
import my.elyms.music.ui.player.UNKNOWN_ARTIST_NAME
import my.elyms.music.ui.player.UNKNOWN_DURATION_LABEL
import my.elyms.music.ui.player.UNKNOWN_TRACK_TITLE
import my.elyms.music.ui.player.formatDurationMs

/**
 * Default non-authenticated public lyrics scope used when a caller mounts [LyricsScreen] without an
 * explicit logged-in [AccountScope]. Callers with an active session should pass their live scope.
 */
val DEFAULT_PUBLIC_LYRICS_SCOPE: AccountScope = AccountScope(
    accountKey = "anonymous",
    generation = 0L,
)

/**
 * Single-track display mode matching T15's three independent tracks.
 *
 * Ruling (aligned with SYNTHESIS §5 & `docs/t15-lyrics-contract.md`):
 * SYNTHESIS §5 does not define dual-track parallel rendering, and T15 explicitly allows the three
 * tracks to have different line counts and timestamps (forbidding index-based pairing). Therefore
 * T16 provides single-track switching across [ORIGINAL], [TRANSLATION], and [ROMANIZATION], with
 * an explicit missing-track state whenever the selected track is absent.
 */
enum class LyricsTrackMode(val label: String) {
    ORIGINAL("原文"),
    TRANSLATION("翻译"),
    ROMANIZATION("罗马音"),
}

/**
 * Stable semantic copy keys for lyrics states and errors.
 * Never exposes raw exceptions, URLs, credentials, or server payloads.
 */
enum class LyricsMessageKey {
    EMPTY_NO_TRACK,
    EMPTY_NO_SCOPE,
    LOADING,
    NO_LYRICS,
    INSTRUMENTAL,
    MISSING_TRACK_ORIGINAL,
    MISSING_TRACK_TRANSLATION,
    MISSING_TRACK_ROMANIZATION,
    ERROR_NETWORK,
    ERROR_REGION_DENIED,
    ERROR_CHALLENGE_STOPPED,
    ERROR_EXPIRED,
    ERROR_SCHEMA_CHANGED,
    ERROR_NEEDS_REVIEW,
    ERROR_UNKNOWN,
}

fun lyricsMessageText(key: LyricsMessageKey): String = when (key) {
    LyricsMessageKey.EMPTY_NO_TRACK -> "当前暂无播放曲目"
    LyricsMessageKey.EMPTY_NO_SCOPE -> "当前会话未就绪，暂无法加载歌词"
    LyricsMessageKey.LOADING -> "正在加载歌词…"
    LyricsMessageKey.NO_LYRICS -> "暂无歌词"
    LyricsMessageKey.INSTRUMENTAL -> "纯音乐，请欣赏"
    LyricsMessageKey.MISSING_TRACK_ORIGINAL -> "当前曲目暂无原文歌词"
    LyricsMessageKey.MISSING_TRACK_TRANSLATION -> "当前曲目暂无翻译歌词"
    LyricsMessageKey.MISSING_TRACK_ROMANIZATION -> "当前曲目暂无罗马音歌词"
    LyricsMessageKey.ERROR_NETWORK -> "网络异常，歌词加载失败，请稍后重试"
    LyricsMessageKey.ERROR_REGION_DENIED -> "受地区版权限制，当前曲目歌词不可用"
    LyricsMessageKey.ERROR_CHALLENGE_STOPPED -> "当前触发官方访问限制，已暂停自动请求歌词"
    LyricsMessageKey.ERROR_EXPIRED -> "登录状态已失效，请重新登录后查看歌词"
    LyricsMessageKey.ERROR_SCHEMA_CHANGED -> "歌词服务响应结构变化，当前曲目歌词暂不可用"
    LyricsMessageKey.ERROR_NEEDS_REVIEW -> "当前曲目标识异常，无法获取歌词"
    LyricsMessageKey.ERROR_UNKNOWN -> "歌词加载遇到异常，请稍后再试"
}

fun lyricsMissingTrackMessageKey(mode: LyricsTrackMode): LyricsMessageKey = when (mode) {
    LyricsTrackMode.ORIGINAL -> LyricsMessageKey.MISSING_TRACK_ORIGINAL
    LyricsTrackMode.TRANSLATION -> LyricsMessageKey.MISSING_TRACK_TRANSLATION
    LyricsTrackMode.ROMANIZATION -> LyricsMessageKey.MISSING_TRACK_ROMANIZATION
}

fun mapLyricsErrorMessageKey(error: LyricsError): LyricsMessageKey = when (error) {
    LyricsError.NETWORK -> LyricsMessageKey.ERROR_NETWORK
    LyricsError.REGION_DENIED -> LyricsMessageKey.ERROR_REGION_DENIED
    LyricsError.CHALLENGE_STOPPED -> LyricsMessageKey.ERROR_CHALLENGE_STOPPED
    LyricsError.EXPIRED -> LyricsMessageKey.ERROR_EXPIRED
    LyricsError.STALE_SCOPE -> LyricsMessageKey.LOADING
    LyricsError.SCHEMA_CHANGED -> LyricsMessageKey.ERROR_SCHEMA_CHANGED
    LyricsError.NEEDS_REVIEW -> LyricsMessageKey.ERROR_NEEDS_REVIEW
    LyricsError.UNKNOWN -> LyricsMessageKey.ERROR_UNKNOWN
}

/**
 * Compact header metadata displayed at the top of the lyrics page.
 */
data class LyricsTrackHeaderUiState(
    val entryId: UUID,
    val trackId: Long?,
    val title: String,
    val artist: String,
    val coverKey: String?,
    val album: String? = null,
) {
    val subtitle: String
        get() = if (album.isNullOrBlank()) artist else "$artist · $album"
}

/**
 * Preview window metadata exposed on the lyrics page so users know playback & seek bounds.
 */
data class LyricsPreviewBadgeUiState(
    val startMs: Long,
    val endMs: Long,
    val label: String = PREVIEW_BADGE_LABEL,
    val rangeLabel: String = "${formatDurationMs(startMs)} - ${formatDurationMs(endMs)}",
)

/**
 * Compact bottom playback controls state on the lyrics page.
 * Shares the exact same non-retryable error gating rules as `PlayerUiState`.
 */
data class LyricsTransportUiState(
    val phase: PlayerPhase = PlayerPhase.Idle,
    val isPlaying: Boolean = false,
    val isBusy: Boolean = false,
    val canPlay: Boolean = false,
    val canPause: Boolean = false,
    val canTogglePlayPause: Boolean = false,
    val seekEnabled: Boolean = false,
    val formattedPosition: String = formatDurationMs(0L),
    val formattedDuration: String = UNKNOWN_DURATION_LABEL,
    val previewBadge: LyricsPreviewBadgeUiState? = null,
    val progressFraction: Float = 0f,
    val durationMs: Long? = null,
)

/**
 * Track availability summary across the three T15 tracks.
 */
data class LyricsTrackAvailability(
    val hasOriginal: Boolean = false,
    val hasTranslation: Boolean = false,
    val hasRomanization: Boolean = false,
) {
    fun hasTrack(mode: LyricsTrackMode): Boolean = when (mode) {
        LyricsTrackMode.ORIGINAL -> hasOriginal
        LyricsTrackMode.TRANSLATION -> hasTranslation
        LyricsTrackMode.ROMANIZATION -> hasRomanization
    }

    fun availableModes(): List<LyricsTrackMode> = buildList {
        if (hasOriginal) add(LyricsTrackMode.ORIGINAL)
        if (hasTranslation) add(LyricsTrackMode.TRANSLATION)
        if (hasRomanization) add(LyricsTrackMode.ROMANIZATION)
    }
}

/**
 * Single rendered lyric line for the active track mode.
 * [words] is populated only for word-timed original lines; empty for LRC, translation, and
 * romanization lines (which render with line-level highlight).
 */
data class LyricsDisplayLine(
    val index: Int,
    val startMs: Long,
    val text: String,
    val words: List<TimedWord> = emptyList(),
) {
    val isWordTimed: Boolean get() = words.isNotEmpty()

    override fun toString(): String = "LyricsDisplayLine(index=$index, startMs=$startMs, redacted)"
}

/**
 * Monotonic scroll command emitted by [LyricsUiController].
 * Compose MUST key its scroll effect strictly on [token] (never on `activeLineIndex` alone)
 * so user scroll pauses and cooldown windows can never be bypassed.
 */
data class LyricsScrollRequest(
    val token: Long,
    val targetLineIndex: Int,
    val entryId: UUID? = null,
    val trackId: Long? = null,
    val mode: LyricsTrackMode? = null,
)

/**
 * Evaluates whether [request] is still valid and eligible to be consumed by the lyrics list.
 * Guards against replaying stale scroll tokens across track/entry changes, track-mode switches,
 * intro silence (`activeLineIndex < 0`), missing tracks, and manual-scroll pause/cooldown.
 */
fun shouldConsumeLyricsScrollRequest(
    request: LyricsScrollRequest?,
    lastConsumedToken: Long,
    body: LyricsBodyState.Available,
    scrollFollow: LyricsScrollFollowUiState,
): Boolean {
    if (request == null) return false
    if (request.token <= lastConsumedToken) return false
    if (scrollFollow.isAutoFollowPaused) return false
    if (body.isSelectedTrackMissing) return false
    if (body.activeLineIndex < 0) return false
    if (request.entryId != null && request.entryId != body.entryId) return false
    if (request.trackId != null && request.trackId != body.trackId) return false
    if (request.mode != null && request.mode != body.selectedMode) return false
    if (request.targetLineIndex != body.activeLineIndex) return false
    if (request.targetLineIndex !in body.lines.indices) return false
    return true
}

/**
 * User-scroll-first auto-follow policy state.
 */
data class LyricsScrollFollowUiState(
    val isUserScrolling: Boolean = false,
    val autoFollowSuspendedUntilMs: Long? = null,
    val scrollRequest: LyricsScrollRequest? = null,
) {
    val isAutoFollowPaused: Boolean
        get() = isUserScrolling || autoFollowSuspendedUntilMs != null
}

/**
 * Presentation states mapping T15's four contract outcomes (`Available`, `NoLyrics`,
 * `Instrumental`, `Failed`) plus `Loading` and `Empty`.
 */
sealed interface LyricsBodyState {
    data class Empty(
        val messageKey: LyricsMessageKey = LyricsMessageKey.EMPTY_NO_TRACK,
    ) : LyricsBodyState

    data class Loading(
        val messageKey: LyricsMessageKey = LyricsMessageKey.LOADING,
    ) : LyricsBodyState

    data class Available(
        val scope: AccountScope,
        val trackId: Long,
        val entryId: UUID,
        val selectedMode: LyricsTrackMode,
        val availability: LyricsTrackAvailability,
        val lines: List<LyricsDisplayLine>,
        val activeLineIndex: Int,
        val missingTrackMessageKey: LyricsMessageKey? = null,
    ) : LyricsBodyState {
        val isSelectedTrackMissing: Boolean get() = missingTrackMessageKey != null
    }

    data class NoLyrics(
        val messageKey: LyricsMessageKey = LyricsMessageKey.NO_LYRICS,
    ) : LyricsBodyState

    data class Instrumental(
        val messageKey: LyricsMessageKey = LyricsMessageKey.INSTRUMENTAL,
    ) : LyricsBodyState

    data class Failed(
        val error: LyricsError,
        val canRetry: Boolean,
        val messageKey: LyricsMessageKey,
    ) : LyricsBodyState
}

/**
 * Top-level immutable state consumed by [LyricsScreen] / [LyricsContent].
 */
data class LyricsUiState(
    val activeScope: AccountScope? = null,
    val entryId: UUID? = null,
    val trackHeader: LyricsTrackHeaderUiState? = null,
    val selectedMode: LyricsTrackMode = LyricsTrackMode.ORIGINAL,
    val body: LyricsBodyState = LyricsBodyState.Empty(),
    val anchor: LyricsPlaybackAnchor = LyricsPlaybackAnchor(),
    val transport: LyricsTransportUiState = LyricsTransportUiState(),
    val scrollFollow: LyricsScrollFollowUiState = LyricsScrollFollowUiState(),
    val lastSeekFeedbackLineIndex: Int? = null,
    val lastSeekFeedbackToken: Long = 0L,
) {
    val isPlaying: Boolean get() = transport.isPlaying
}

/**
 * Synchronously shields the rendered [LyricsUiState] on the first frame of an [AccountScope]
 * generation switch or logout (`expectedScope == null`) so stale lyrics, errors, or scroll
 * requests from a previous account generation are never presented.
 */
fun resolveScopedLyricsUiState(
    expectedScope: AccountScope?,
    state: LyricsUiState,
): LyricsUiState {
    if (expectedScope == null) {
        if (
            state.activeScope == null &&
            state.body is LyricsBodyState.Empty &&
            state.scrollFollow.scrollRequest == null
        ) {
            return state
        }
        val emptyKey = if (state.entryId == null) {
            LyricsMessageKey.EMPTY_NO_TRACK
        } else {
            LyricsMessageKey.EMPTY_NO_SCOPE
        }
        return state.copy(
            activeScope = null,
            body = LyricsBodyState.Empty(messageKey = emptyKey),
            scrollFollow = LyricsScrollFollowUiState(),
            lastSeekFeedbackLineIndex = null,
            lastSeekFeedbackToken = 0L,
        )
    }

    val bodyScopeMatches = when (val body = state.body) {
        is LyricsBodyState.Available -> body.scope == expectedScope
        else -> true
    }
    if (state.activeScope == expectedScope && bodyScopeMatches) {
        return state
    }

    val shieldedBody = if (state.entryId == null) {
        LyricsBodyState.Empty(messageKey = LyricsMessageKey.EMPTY_NO_TRACK)
    } else {
        LyricsBodyState.Loading()
    }
    return state.copy(
        activeScope = expectedScope,
        body = shieldedBody,
        scrollFollow = LyricsScrollFollowUiState(),
        lastSeekFeedbackLineIndex = null,
        lastSeekFeedbackToken = 0L,
    )
}

/**
 * Projects a T15 [LyricsDocument] onto [LyricsDisplayLine]s for the requested [mode].
 * Each track uses its own independent timestamps; tracks are never paired by line index.
 */
fun extractDisplayLines(
    document: LyricsDocument,
    mode: LyricsTrackMode,
): List<LyricsDisplayLine> = when (mode) {
    LyricsTrackMode.ORIGINAL -> mapOriginalLines(document.original)
    LyricsTrackMode.TRANSLATION -> mapTimedLines(document.translation)
    LyricsTrackMode.ROMANIZATION -> mapTimedLines(document.romanization)
}

fun extractTrackAvailability(document: LyricsDocument): LyricsTrackAvailability =
    LyricsTrackAvailability(
        hasOriginal = document.original.isNotEmpty(),
        hasTranslation = document.translation.isNotEmpty(),
        hasRomanization = document.romanization.isNotEmpty(),
    )

internal fun mapLyricsTrackHeader(snapshot: PlayerSnapshot): LyricsTrackHeaderUiState? {
    val entryId = snapshot.entryId ?: return null
    val info = snapshot.trackInfo
    return LyricsTrackHeaderUiState(
        entryId = entryId,
        trackId = info?.trackId,
        title = info?.title?.takeIf { it.isNotBlank() } ?: UNKNOWN_TRACK_TITLE,
        artist = info?.artist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST_NAME,
        coverKey = info?.coverKey,
        album = info?.album?.takeIf { it.isNotBlank() },
    )
}

internal fun mapLyricsTransport(snapshot: PlayerSnapshot): LyricsTransportUiState {
    val hasEntry = snapshot.entryId != null
    val isPlaying = snapshot.isPlaying
    val isBusy = snapshot.phase == PlayerPhase.Preparing || snapshot.phase == PlayerPhase.Buffering
    val canRetryPlayback = snapshot.phase == PlayerPhase.Error &&
        snapshot.error?.retryable == true &&
        hasEntry

    val canPause = hasEntry && (isPlaying || isBusy)
    val canPlay = hasEntry && when (snapshot.phase) {
        PlayerPhase.Idle,
        PlayerPhase.Ready,
        PlayerPhase.Paused,
        PlayerPhase.Ended,
        -> true

        PlayerPhase.Error -> canRetryPlayback
        PlayerPhase.Preparing,
        PlayerPhase.Buffering,
        PlayerPhase.Playing,
        -> false
    }

    val validDurationMs = lyricsWindowEndMs(snapshot)?.takeIf { it > 0L && (snapshot.durationMs ?: 0L) > 0L }
    val clampedPosMs = if (validDurationMs != null) {
        snapshot.positionMs.coerceIn(0L, validDurationMs)
    } else {
        snapshot.positionMs.coerceAtLeast(0L)
    }

    val previewBadge = (snapshot.availability as? Availability.Preview)?.let { preview ->
        val safeStart = preview.startMs.coerceAtLeast(0L)
        val safeEnd = preview.endMs.coerceAtLeast(safeStart)
        LyricsPreviewBadgeUiState(startMs = safeStart, endMs = safeEnd)
    }

    val progressFraction = if (validDurationMs != null) {
        (clampedPosMs.toFloat() / validDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    return LyricsTransportUiState(
        phase = snapshot.phase,
        isPlaying = isPlaying,
        isBusy = isBusy,
        canPlay = canPlay,
        canPause = canPause,
        canTogglePlayPause = canPlay || canPause,
        seekEnabled = isLyricsSeekEnabled(snapshot),
        formattedPosition = formatDurationMs(clampedPosMs),
        formattedDuration = formatDurationMs(validDurationMs),
        previewBadge = previewBadge,
        progressFraction = progressFraction,
        durationMs = validDurationMs,
    )
}

private fun mapOriginalLines(lines: Snapshot<LyricLine>): List<LyricsDisplayLine> =
    lines.mapIndexed { index, line ->
        LyricsDisplayLine(
            index = index,
            startMs = line.startMs,
            text = line.text,
            words = line.words.toList(),
        )
    }

private fun mapTimedLines(lines: Snapshot<TimedLine>): List<LyricsDisplayLine> =
    lines.mapIndexed { index, line ->
        LyricsDisplayLine(
            index = index,
            startMs = line.startMs,
            text = line.text,
            words = emptyList(),
        )
    }
