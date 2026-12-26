package my.elyms.music.ui.lyrics

import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.TimedWord

/**
 * Maximum frame-level forward extrapolation beyond the latest [PlayerPort] 200 ms snapshot
 * (SYNTHESIS §3 clock contract).
 */
const val MAX_LYRICS_EXTRAPOLATION_MS: Long = 200L

/**
 * Target vertical anchor of the active lyric line within the lyrics viewport (SYNTHESIS §5: ~42%).
 */
const val ACTIVE_LINE_VIEWPORT_FRACTION: Float = 0.42f

private val LYRICS_SEEKABLE_PHASES = setOf(
    PlayerPhase.Buffering,
    PlayerPhase.Ready,
    PlayerPhase.Playing,
    PlayerPhase.Paused,
)

/**
 * Playback position anchor derived solely from a [PlayerSnapshot] and captured monotonic time.
 *
 * Clock contract (SYNTHESIS §3):
 * - No independent second clock is constructed; all anchors originate from [PlayerPort] snapshots.
 * - Extrapolation is permitted strictly while [phase] is [PlayerPhase.Playing] and
 *   [awaitingSeekReanchor] is `false`, bounded to `[0, MAX_LYRICS_EXTRAPOLATION_MS]`.
 * - Buffering, Paused, Ready, Preparing, Ended, Error, and Idle freeze strictly at
 *   [anchorTrackPositionMs].
 * - Every post-seek or track-switch snapshot creates a new anchor with a higher [revision].
 */
data class LyricsPlaybackAnchor(
    val entryId: UUID? = null,
    val phase: PlayerPhase = PlayerPhase.Idle,
    val anchorTrackPositionMs: Long = 0L,
    val capturedAtMonotonicMs: Long = 0L,
    val maxTrackPositionMs: Long? = null,
    val awaitingSeekReanchor: Boolean = false,
    val revision: Long = 0L,
) {
    val canExtrapolate: Boolean
        get() = phase == PlayerPhase.Playing && !awaitingSeekReanchor
}

/**
 * Converts a [PlayerSnapshot] into whole-track lyric timeline coordinates and creates an immutable
 * [LyricsPlaybackAnchor].
 *
 * For [Availability.Preview], adds `preview.startMs` to the window-relative `snapshot.positionMs`
 * so the whole-track lyric timeline aligns with the preview segment, and bounds extrapolation by
 * `preview.endMs`.
 */
fun createLyricsPlaybackAnchor(
    snapshot: PlayerSnapshot,
    capturedAtMonotonicMs: Long,
    revision: Long,
    awaitingSeekReanchor: Boolean = false,
): LyricsPlaybackAnchor {
    val validDurationMs = snapshot.durationMs?.takeIf { it > 0L }
    val clampedWindowPositionMs = if (validDurationMs != null) {
        snapshot.positionMs.coerceIn(0L, validDurationMs)
    } else {
        snapshot.positionMs.coerceAtLeast(0L)
    }

    val (trackPositionMs, maxTrackPositionMs) = when (val availability = snapshot.availability) {
        is Availability.Preview -> {
            val safeStart = availability.startMs.coerceAtLeast(0L)
            val safeEnd = availability.endMs.coerceAtLeast(safeStart)
            val wholeTrackPos = (safeStart + clampedWindowPositionMs).coerceIn(safeStart, safeEnd)
            wholeTrackPos to safeEnd
        }

        is Availability.Full,
        is Availability.Blocked,
        -> clampedWindowPositionMs to validDurationMs
    }

    return LyricsPlaybackAnchor(
        entryId = snapshot.entryId,
        phase = snapshot.phase,
        anchorTrackPositionMs = trackPositionMs,
        capturedAtMonotonicMs = capturedAtMonotonicMs,
        maxTrackPositionMs = maxTrackPositionMs,
        awaitingSeekReanchor = awaitingSeekReanchor,
        revision = revision,
    )
}

/**
 * Computes the effective whole-track playback position (ms) at [nowMonotonicMs] from [anchor].
 *
 * - Returns [LyricsPlaybackAnchor.anchorTrackPositionMs] unchanged when not actively playing
 *   (Buffering / Paused / Ready / Preparing / Ended / Error / Idle) or while waiting for seek
 *   re-anchor.
 * - Advances by at most [maxExtrapolationMs] (default 200 ms) beyond [anchor.capturedAtMonotonicMs]
 *   and never exceeds [LyricsPlaybackAnchor.maxTrackPositionMs] when known.
 */
fun computeEffectiveTrackPositionMs(
    anchor: LyricsPlaybackAnchor,
    nowMonotonicMs: Long,
    maxExtrapolationMs: Long = MAX_LYRICS_EXTRAPOLATION_MS,
): Long {
    if (!anchor.canExtrapolate) {
        return anchor.anchorTrackPositionMs
    }
    val boundedCap = maxExtrapolationMs.coerceIn(0L, MAX_LYRICS_EXTRAPOLATION_MS)
    val deltaMs = (nowMonotonicMs - anchor.capturedAtMonotonicMs).coerceIn(0L, boundedCap)
    val extrapolated = anchor.anchorTrackPositionMs + deltaMs
    val upperBound = anchor.maxTrackPositionMs
    return if (upperBound != null) {
        extrapolated.coerceAtMost(upperBound)
    } else {
        extrapolated
    }
}

/**
 * Checks whether [snapshot] currently permits lyric-line seek commands.
 */
fun isLyricsSeekEnabled(snapshot: PlayerSnapshot): Boolean =
    snapshot.entryId != null &&
        snapshot.phase in LYRICS_SEEKABLE_PHASES &&
        (snapshot.durationMs?.let { it > 0L } == true)

/**
 * Converts a lyric line's whole-track [lineStartMs] into a window-relative millisecond target
 * suitable for [my.elyms.music.domain.PlayerPort.seekTo], enforcing seekability and window bounds.
 *
 * Returns `null` when seeking is disabled (empty queue, non-seekable phase, or unknown/zero duration).
 * For [Availability.Preview], subtracts `preview.startMs` and clamps strictly into the playable
 * preview window `[0, min(durationMs, endMs - startMs)]` per `docs/t15-lyrics-contract.md`.
 */
fun resolveSeekWindowPositionMs(
    lineStartMs: Long,
    snapshot: PlayerSnapshot,
): Long? {
    if (!isLyricsSeekEnabled(snapshot)) return null
    val durationMs = snapshot.durationMs?.takeIf { it > 0L } ?: return null
    val safeLineStart = lineStartMs.coerceAtLeast(0L)

    return when (val availability = snapshot.availability) {
        is Availability.Preview -> {
            val safeStart = availability.startMs.coerceAtLeast(0L)
            val safeEnd = availability.endMs.coerceAtLeast(safeStart)
            val previewSpan = safeEnd - safeStart
            val maxWindowMs = if (previewSpan > 0L) minOf(durationMs, previewSpan) else durationMs
            (safeLineStart - safeStart).coerceIn(0L, maxWindowMs)
        }

        is Availability.Full,
        is Availability.Blocked,
        -> safeLineStart.coerceIn(0L, durationMs)
    }
}

/**
 * Resolves the active lyric line index via binary search over ascending [lineStartTimesMs].
 *
 * Boundary & inter-line gap ruling:
 * - Empty list -> `-1` (no active line).
 * - `trackPositionMs < lineStartTimesMs.first()` (intro silence before first line) -> `-1`.
 * - Inter-line silence between `line[i]` and `line[i + 1]` stays on the **previous line `i`**
 *   (`lastIndex` with `startMs <= trackPositionMs`), avoiding premature highlighting of the next
 *   line before vocals begin.
 * - Duplicate identical timestamps resolve to the last line sharing that timestamp.
 * - `trackPositionMs >= lineStartTimesMs.last()` stays on the final line.
 */
fun findActiveLineIndex(
    lineStartTimesMs: List<Long>,
    trackPositionMs: Long,
): Int {
    if (lineStartTimesMs.isEmpty()) return -1
    if (trackPositionMs < lineStartTimesMs[0]) return -1

    var lo = 0
    var hi = lineStartTimesMs.lastIndex
    var result = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lineStartTimesMs[mid] <= trackPositionMs) {
            result = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return result
}

/**
 * Interpolates a single [TimedWord]'s highlight progress in `[0f, 1f]` at [trackPositionMs].
 *
 * Edge cases:
 * - `trackPositionMs < word.startMs` -> `0f`
 * - Zero or negative duration (`word.endMs <= word.startMs`) -> degrades safely to `1f` once
 *   `trackPositionMs >= word.startMs` (never produces `NaN` or division by zero).
 * - `trackPositionMs >= word.endMs` -> `1f`
 * - Inside `[startMs, endMs)` -> linear interpolation in `[0f, 1f]`.
 */
fun computeWordProgress(
    word: TimedWord,
    trackPositionMs: Long,
): Float {
    if (trackPositionMs < word.startMs) return 0f
    val durationMs = word.endMs - word.startMs
    if (durationMs <= 0L) return 1f
    if (trackPositionMs >= word.endMs) return 1f
    val ratio = (trackPositionMs - word.startMs).toDouble() / durationMs.toDouble()
    return ratio.toFloat().coerceIn(0f, 1f)
}

/**
 * Per-word highlight slice mapped onto UTF-16 character offsets within the line's full text.
 */
data class WordHighlightSegment(
    val wordIndex: Int,
    val charStart: Int,
    val charEnd: Int,
    val progress: Float,
)

/**
 * Complete highlight evaluation for a single lyric line at a point in time.
 */
data class LineHighlightProgress(
    val overallFraction: Float,
    val isWordTimed: Boolean,
    val segments: List<WordHighlightSegment>,
)

/**
 * Computes word-by-word highlight progress for a [LyricLine] at [trackPositionMs].
 *
 * - When `line.words` is empty (LRC or QRC fallback line), returns `isWordTimed = false` with
 *   line-level highlight (`1f` when `trackPositionMs >= line.startMs`, else `0f`), without
 *   fabricating synthetic word timings.
 * - When `line.words` is non-empty, maps each [TimedWord] sequentially onto UTF-16 offsets of
 *   `line.text` and computes weighted [LineHighlightProgress.overallFraction] plus per-segment
 *   progress for exact local `clipPath` rendering.
 */
fun computeLineHighlightProgress(
    line: LyricLine,
    trackPositionMs: Long,
): LineHighlightProgress = computeLineHighlightProgress(
    lineStartMs = line.startMs,
    lineTextLength = line.text.length,
    words = line.words,
    trackPositionMs = trackPositionMs,
)

/**
 * Overload operating on pre-extracted line metadata and [TimedWord] list.
 */
fun computeLineHighlightProgress(
    lineStartMs: Long,
    lineTextLength: Int,
    words: List<TimedWord>,
    trackPositionMs: Long,
): LineHighlightProgress {
    if (words.isEmpty()) {
        val fraction = if (trackPositionMs >= lineStartMs) 1f else 0f
        return LineHighlightProgress(
            overallFraction = fraction,
            isWordTimed = false,
            segments = emptyList(),
        )
    }

    val safeTextLength = lineTextLength.coerceAtLeast(0)
    val segments = ArrayList<WordHighlightSegment>(words.size)
    var cursor = 0
    var weightedFilled = 0.0
    var totalWeight = 0.0
    var unweightedSum = 0.0

    for (index in words.indices) {
        val word = words[index]
        val progress = computeWordProgress(word, trackPositionMs)
        val rawLength = word.text.length.coerceAtLeast(0)
        val charStart = cursor.coerceAtMost(safeTextLength)
        val charEnd = (cursor + rawLength).coerceAtMost(safeTextLength)
        cursor += rawLength

        val charSpan = (charEnd - charStart).coerceAtLeast(0)
        if (charSpan > 0) {
            totalWeight += charSpan.toDouble()
            weightedFilled += charSpan.toDouble() * progress.toDouble()
        }
        unweightedSum += progress.toDouble()

        segments += WordHighlightSegment(
            wordIndex = index,
            charStart = charStart,
            charEnd = charEnd,
            progress = progress,
        )
    }

    val overallFraction = if (totalWeight > 0.0) {
        (weightedFilled / totalWeight).toFloat().coerceIn(0f, 1f)
    } else {
        (unweightedSum / words.size.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    return LineHighlightProgress(
        overallFraction = overallFraction,
        isWordTimed = true,
        segments = segments,
    )
}

/**
 * Vertical content padding (in pixels) for the lyrics `LazyColumn` so even the first and last
 * lyric lines can rest centered at [anchorFraction] (~42%) of the viewport height.
 */
data class LyricsViewportPaddingPx(
    val topPx: Int,
    val bottomPx: Int,
)

fun computeLyricsViewportPaddingPx(
    viewportHeightPx: Int,
    estimatedLineHeightPx: Int,
    anchorFraction: Float = ACTIVE_LINE_VIEWPORT_FRACTION,
): LyricsViewportPaddingPx {
    if (viewportHeightPx <= 0) {
        return LyricsViewportPaddingPx(topPx = 0, bottomPx = 0)
    }
    val clampedFraction = anchorFraction.coerceIn(0f, 1f)
    val safeItemHeight = estimatedLineHeightPx.coerceAtLeast(0)
    val topPx = (viewportHeightPx * clampedFraction - safeItemHeight / 2f)
        .roundToInt()
        .coerceIn(0, viewportHeightPx)
    val bottomPx = (viewportHeightPx * (1f - clampedFraction) - safeItemHeight / 2f)
        .roundToInt()
        .coerceIn(0, viewportHeightPx)
    return LyricsViewportPaddingPx(topPx = topPx, bottomPx = bottomPx)
}

/**
 * Computes the `scrollOffset` passed to `LazyListState.animateScrollToItem(index, scrollOffset)`
 * so an item of height [itemHeightPx] lands centered at [anchorFraction] (~42%) of
 * [viewportHeightPx] when the `LazyColumn` uses [topPaddingPx] as its top content padding.
 *
 * Recall Compose `LazyListState` convention: item top lands at `topPaddingPx - scrollOffset`.
 */
fun computeLyricsScrollOffsetPx(
    viewportHeightPx: Int,
    itemHeightPx: Int,
    topPaddingPx: Int,
    anchorFraction: Float = ACTIVE_LINE_VIEWPORT_FRACTION,
): Int {
    if (viewportHeightPx <= 0) return 0
    val clampedFraction = anchorFraction.coerceIn(0f, 1f)
    val desiredTopPx = viewportHeightPx * clampedFraction - itemHeightPx.coerceAtLeast(0) / 2f
    return (topPaddingPx - desiredTopPx).roundToInt()
}

/** 歌词模式与共享滑动胶囊分段器下标的双向映射（原文=0 / 翻译=1 / 罗马音=2）。 */
fun lyricsModeIndex(mode: LyricsTrackMode): Int = LyricsTrackMode.entries.indexOf(mode)

fun lyricsModeFromIndex(index: Int): LyricsTrackMode =
    LyricsTrackMode.entries.getOrElse(index) { LyricsTrackMode.ORIGINAL }

/** §3.6 歌词三档景深透明：活动行 100% / 邻行 40% / 远行 24%。无活动行（前奏）时全部用邻行 40%。 */
fun lyricLineDepthAlpha(
    lineIndex: Int,
    activeLineIndex: Int,
    nearAlpha: Float = 0.40f,
    farAlpha: Float = 0.24f,
): Float {
    if (activeLineIndex < 0) return nearAlpha
    return when (abs(lineIndex - activeLineIndex)) {
        0 -> 1f
        1 -> nearAlpha
        else -> farAlpha
    }
}

/** §3.6 / §6.5 GPU 缩放呼吸档位：活动行 1.0×，非活动行 0.82×（禁止字号动画）。 */
fun lyricLineScale(isActive: Boolean, inactiveScale: Float = 0.82f): Float =
    if (isActive) 1f else inactiveScale

/**
 * Computes WCAG 2.1 sRGB relative luminance for an opaque ARGB color integer.
 * Exposed for pure JVM contrast verification tests.
 */
fun srgbRelativeLuminance(argb: Long): Double {
    val r = ((argb shr 16) and 0xFFL).toDouble() / 255.0
    val g = ((argb shr 8) and 0xFFL).toDouble() / 255.0
    val b = (argb and 0xFFL).toDouble() / 255.0
    return 0.2126 * linearizeSrgbChannel(r) +
        0.7152 * linearizeSrgbChannel(g) +
        0.0722 * linearizeSrgbChannel(b)
}

/**
 * Computes WCAG 2.1 contrast ratio in `[1.0, 21.0]` between two opaque ARGB colors.
 */
fun wcagContrastRatio(foregroundArgb: Long, backgroundArgb: Long): Double {
    val l1 = srgbRelativeLuminance(foregroundArgb)
    val l2 = srgbRelativeLuminance(backgroundArgb)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
}

private fun linearizeSrgbChannel(channel: Double): Double =
    if (channel <= 0.04045) {
        channel / 12.92
    } else {
        ((channel + 0.055) / 1.055).pow(2.4)
    }
