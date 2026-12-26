package my.elyms.music.ui.lyrics

import androidx.compose.ui.graphics.toArgb
import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.TimedWord
import my.elyms.music.ui.theme.ElymsColors
import my.elyms.music.ui.theme.FilmAura
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTimelineTest {

    private val entryId: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")

    @Test
    fun activeLineBinarySearchHandlesIntroExactBoundariesInterLineGapsDuplicatesAndTail() {
        // Empty list -> -1
        assertEquals(-1, findActiveLineIndex(emptyList(), 0L))
        assertEquals(-1, findActiveLineIndex(emptyList(), 5_000L))

        val starts = listOf(2_000L, 6_000L, 6_000L, 12_000L)

        // Intro silence before first line -> -1
        assertEquals(-1, findActiveLineIndex(starts, 0L))
        assertEquals(-1, findActiveLineIndex(starts, 1_999L))

        // Exact start of line 0 -> 0
        assertEquals(0, findActiveLineIndex(starts, 2_000L))

        // Inter-line silence between line 0 (ends e.g. 4s) and line 1 (6s) -> stays on previous line 0
        assertEquals(0, findActiveLineIndex(starts, 4_500L))
        assertEquals(0, findActiveLineIndex(starts, 5_999L))

        // Duplicate identical timestamps -> resolves to last line sharing that startMs (index 2)
        assertEquals(2, findActiveLineIndex(starts, 6_000L))
        assertEquals(2, findActiveLineIndex(starts, 11_999L))

        // Exact start and tail past last line -> stays on final line (index 3)
        assertEquals(3, findActiveLineIndex(starts, 12_000L))
        assertEquals(3, findActiveLineIndex(starts, 99_000L))
    }

    @Test
    fun wordHighlightProgressInterpolatesBoundariesGapsAndZeroDurationDegradation() {
        val wordLine = LyricLine(
            startMs = 1_000L,
            text = "你好世界",
            words = Snapshot(
                listOf(
                    TimedWord(startMs = 1_000L, endMs = 2_000L, text = "你好"),
                    TimedWord(startMs = 2_500L, endMs = 3_500L, text = "世界"),
                ),
            ),
        )

        // Before line/word start -> 0f
        val before = computeLineHighlightProgress(wordLine, 999L)
        assertTrue(before.isWordTimed)
        assertEquals(0f, before.overallFraction, 1e-4f)
        assertEquals(listOf(0f, 0f), before.segments.map { it.progress })

        // Exact line start -> 0f
        val atStart = computeLineHighlightProgress(wordLine, 1_000L)
        assertEquals(0f, atStart.overallFraction, 1e-4f)

        // Halfway through first 2-char word -> word0=0.5, overall=0.25
        val midWord0 = computeLineHighlightProgress(wordLine, 1_500L)
        assertEquals(0.25f, midWord0.overallFraction, 1e-4f)
        assertEquals(0.5f, midWord0.segments[0].progress, 1e-4f)
        assertEquals(0f, midWord0.segments[1].progress, 1e-4f)
        assertEquals(0, midWord0.segments[0].charStart)
        assertEquals(2, midWord0.segments[0].charEnd)

        // Gap between word 0 end (2000) and word 1 start (2500) -> holds cleanly at 0.5
        val inWordGap = computeLineHighlightProgress(wordLine, 2_250L)
        assertEquals(0.5f, inWordGap.overallFraction, 1e-4f)
        assertEquals(1f, inWordGap.segments[0].progress, 1e-4f)
        assertEquals(0f, inWordGap.segments[1].progress, 1e-4f)

        // Halfway through second word -> word1=0.5, overall=0.75
        val midWord1 = computeLineHighlightProgress(wordLine, 3_000L)
        assertEquals(0.75f, midWord1.overallFraction, 1e-4f)
        assertEquals(1f, midWord1.segments[0].progress, 1e-4f)
        assertEquals(0.5f, midWord1.segments[1].progress, 1e-4f)

        // At and past line end -> clamped to 1f
        assertEquals(1f, computeLineHighlightProgress(wordLine, 3_500L).overallFraction, 1e-4f)
        assertEquals(1f, computeLineHighlightProgress(wordLine, 5_000L).overallFraction, 1e-4f)

        // Zero-duration word (startMs == endMs) and negative-duration word degrade safely without NaN
        val zeroDurationWord = TimedWord(startMs = 2_000L, endMs = 2_000L, text = "瞬")
        val negativeDurationWord = TimedWord(startMs = 3_000L, endMs = 2_800L, text = "逆")
        assertEquals(0f, computeWordProgress(zeroDurationWord, 1_999L), 1e-4f)
        assertEquals(1f, computeWordProgress(zeroDurationWord, 2_000L), 1e-4f)
        assertFalse(computeWordProgress(zeroDurationWord, 2_000L).isNaN())
        assertEquals(0f, computeWordProgress(negativeDurationWord, 2_999L), 1e-4f)
        assertEquals(1f, computeWordProgress(negativeDurationWord, 3_000L), 1e-4f)
        assertFalse(computeWordProgress(negativeDurationWord, 3_000L).isNaN())

        // Empty-words fallback (LRC / QRC untimed suffix) -> line-level highlight without fake words
        val lrcLine = LyricLine(startMs = 4_000L, text = "纯行级歌词", words = Snapshot(emptyList()))
        val beforeLrc = computeLineHighlightProgress(lrcLine, 3_999L)
        assertFalse(beforeLrc.isWordTimed)
        assertEquals(0f, beforeLrc.overallFraction, 1e-4f)
        assertTrue(beforeLrc.segments.isEmpty())

        val activeLrc = computeLineHighlightProgress(lrcLine, 4_000L)
        assertFalse(activeLrc.isWordTimed)
        assertEquals(1f, activeLrc.overallFraction, 1e-4f)
    }

    @Test
    fun extrapolationCapsAt200MsWhilePlayingFreezesWhenNotPlayingAndRespectsPreviewWindow() {
        val playingFull = PlayerSnapshot(
            entryId = entryId,
            phase = PlayerPhase.Playing,
            positionMs = 10_000L,
            durationMs = 200_000L,
            availability = Availability.Full(Quality.SQ, null),
        )
        val anchorPlaying = createLyricsPlaybackAnchor(
            snapshot = playingFull,
            capturedAtMonotonicMs = 1_000L,
            revision = 1L,
        )

        // Normal forward extrapolation inside 200ms budget
        assertEquals(10_000L, computeEffectiveTrackPositionMs(anchorPlaying, 1_000L))
        assertEquals(10_080L, computeEffectiveTrackPositionMs(anchorPlaying, 1_080L))
        assertEquals(10_200L, computeEffectiveTrackPositionMs(anchorPlaying, 1_200L))
        // Capped strictly at +200ms even if snapshot is delayed or custom cap exceeds 200ms
        assertEquals(10_200L, computeEffectiveTrackPositionMs(anchorPlaying, 2_500L))
        assertEquals(
            10_200L,
            computeEffectiveTrackPositionMs(
                anchor = anchorPlaying,
                nowMonotonicMs = 2_500L,
                maxExtrapolationMs = 1_000L,
            ),
        )
        assertEquals(
            10_000L,
            computeEffectiveTrackPositionMs(
                anchor = anchorPlaying,
                nowMonotonicMs = 1_100L,
                maxExtrapolationMs = -50L,
            ),
        )
        // Monotonic clock skew earlier than capture never moves backwards
        assertEquals(10_000L, computeEffectiveTrackPositionMs(anchorPlaying, 950L))

        // Freeze strictly on Buffering, Paused, Ready, Preparing, Ended, Error, Idle
        val frozenPhases = listOf(
            PlayerPhase.Idle,
            PlayerPhase.Preparing,
            PlayerPhase.Buffering,
            PlayerPhase.Ready,
            PlayerPhase.Paused,
            PlayerPhase.Ended,
            PlayerPhase.Error,
        )
        for (phase in frozenPhases) {
            val frozenAnchor = createLyricsPlaybackAnchor(
                snapshot = playingFull.copy(phase = phase),
                capturedAtMonotonicMs = 1_000L,
                revision = 2L,
            )
            assertFalse("Phase $phase must freeze extrapolation", frozenAnchor.canExtrapolate)
            assertEquals(10_000L, computeEffectiveTrackPositionMs(frozenAnchor, 1_150L))
        }

        // Freeze while awaiting post-seek re-anchor even during Playing
        val awaitingAnchor = anchorPlaying.copy(awaitingSeekReanchor = true)
        assertFalse(awaitingAnchor.canExtrapolate)
        assertEquals(10_000L, computeEffectiveTrackPositionMs(awaitingAnchor, 1_150L))

        // Preview keeps the local clock and caps extrapolation at the window length.
        val previewSnapshot = PlayerSnapshot(
            entryId = entryId,
            phase = PlayerPhase.Playing,
            positionMs = 29_900L,
            durationMs = 30_000L,
            availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
        )
        val previewAnchor = createLyricsPlaybackAnchor(
            snapshot = previewSnapshot,
            capturedAtMonotonicMs = 5_000L,
            revision = 3L,
        )
        assertEquals(29_900L, previewAnchor.anchorTrackPositionMs)
        assertEquals(29_950L, computeEffectiveTrackPositionMs(previewAnchor, 5_050L))
        assertEquals(30_000L, computeEffectiveTrackPositionMs(previewAnchor, 5_200L))
    }

    @Test
    fun previewAnchorAndSeekShareLocalBoundsEvenWhenDurationDiffersFromGrant() {
        val preview = PlayerSnapshot(
            entryId = UUID.randomUUID(),
            phase = PlayerPhase.Playing,
            availability = Availability.Preview(45_572L, 75_751L),
        )
        for (duration in listOf(25_000L, 30_179L, 180_000L)) {
            val end = minOf(30_179L, duration)
            for (position in listOf(-1L, 0L, 1_234L, end, end + 1L, Long.MAX_VALUE)) {
                val snapshot = preview.copy(positionMs = position, durationMs = duration)
                val anchor = createLyricsPlaybackAnchor(snapshot, 0L, 1L)
                val expected = position.coerceIn(0L, end)
                assertEquals(expected, anchor.anchorTrackPositionMs)
                assertEquals(end, anchor.maxTrackPositionMs)
                assertEquals(expected, resolveSeekWindowPositionMs(position, snapshot))
                assertEquals(end, mapLyricsTransport(snapshot).durationMs)
            }
        }
        assertNull(resolveSeekWindowPositionMs(1_234L, preview))
        assertNull(mapLyricsTransport(preview).durationMs)
    }

    @Test
    fun localSeekHandlesFullTrackPreviewClampingAndDisabledStates() {
        val fullPlaying = PlayerSnapshot(
            entryId = entryId,
            phase = PlayerPhase.Playing,
            positionMs = 5_000L,
            durationMs = 180_000L,
            availability = Availability.Full(Quality.SQ, null),
        )
        assertEquals(42_500L, resolveSeekWindowPositionMs(42_500L, fullPlaying))
        assertEquals(0L, resolveSeekWindowPositionMs(-500L, fullPlaying))
        assertEquals(180_000L, resolveSeekWindowPositionMs(220_000L, fullPlaying))

        // Preview [20_000, 50_000], window duration 30_000
        val previewPlaying = PlayerSnapshot(
            entryId = entryId,
            phase = PlayerPhase.Playing,
            positionMs = 3_000L,
            durationMs = 30_000L,
            availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
        )
        assertEquals(10_000L, resolveSeekWindowPositionMs(10_000L, previewPlaying))
        assertEquals(30_000L, resolveSeekWindowPositionMs(35_000L, previewPlaying))
        assertEquals(30_000L, resolveSeekWindowPositionMs(75_000L, previewPlaying))

        // Disabled when duration unknown, zero, empty queue, or non-seekable phase
        assertNull(resolveSeekWindowPositionMs(10_000L, fullPlaying.copy(durationMs = null)))
        assertNull(resolveSeekWindowPositionMs(10_000L, fullPlaying.copy(durationMs = 0L)))
        assertNull(resolveSeekWindowPositionMs(10_000L, fullPlaying.copy(entryId = null)))
        assertNull(resolveSeekWindowPositionMs(10_000L, fullPlaying.copy(phase = PlayerPhase.Preparing)))
        assertNull(resolveSeekWindowPositionMs(10_000L, fullPlaying.copy(phase = PlayerPhase.Error)))
        assertNull(resolveSeekWindowPositionMs(10_000L, fullPlaying.copy(phase = PlayerPhase.Idle)))
        assertNull(resolveSeekWindowPositionMs(10_000L, fullPlaying.copy(phase = PlayerPhase.Ended)))
    }

    @Test
    fun viewport42PercentPaddingAndScrollOffsetCenterLinesAccurately() {
        val padding = computeLyricsViewportPaddingPx(
            viewportHeightPx = 1_000,
            estimatedLineHeightPx = 60,
            anchorFraction = ACTIVE_LINE_VIEWPORT_FRACTION,
        )
        // Center of 60px item at 420px => top at 390px, bottom padding 580 - 30 = 550px
        assertEquals(390, padding.topPx)
        assertEquals(550, padding.bottomPx)

        // Item matching estimated height -> scrollOffset 0 puts center at 390 + 30 = 420px
        assertEquals(
            0,
            computeLyricsScrollOffsetPx(
                viewportHeightPx = 1_000,
                itemHeightPx = 60,
                topPaddingPx = padding.topPx,
            ),
        )

        // Wrapped taller line (120px) -> scrollOffset +30 shifts top to 360px, center at 360 + 60 = 420px
        assertEquals(
            30,
            computeLyricsScrollOffsetPx(
                viewportHeightPx = 1_000,
                itemHeightPx = 120,
                topPaddingPx = padding.topPx,
            ),
        )

        // Zero viewport degrades cleanly to 0
        assertEquals(LyricsViewportPaddingPx(0, 0), computeLyricsViewportPaddingPx(0, 60))
        assertEquals(0, computeLyricsScrollOffsetPx(0, 60, 0))
    }

    @Test
    fun themeTokensMaintainOpaqueMutedGrayAndWcagContrastAtLeast4Point5() {
        // U3 迁移说明（§6.1）：LyricsTheme 独立蓝紫令牌已收口删除，歌词页直接消费 ElymsColors
        // （canvas / inkPrimary / inkSecondary / accentEmber / accentInk / inkInverse）。
        // 等价保留全部可读性不变量：次要文本 inkSecondary 为实心不透明且对舞台纸基对比度 >= 4.5:1，
        // 主文本与曜墨圆盘按钮对各自底色 >= 4.5:1，22sp 半粗活动行扫光色 accentEmber 达 WCAG AA 大字（>= 3.0:1）。
        val colors = ElymsColors()

        assertEquals(1f, colors.canvas.alpha, 1e-5f)
        assertEquals(1f, colors.inkPrimary.alpha, 1e-5f)
        assertEquals(1f, colors.inkSecondary.alpha, 1e-5f)
        assertEquals(1f, colors.accentEmber.alpha, 1e-5f)
        assertEquals(1f, colors.inkInverse.alpha, 1e-5f)
        assertEquals(1f, colors.accentInk.alpha, 1e-5f)

        val canvasArgb = colors.canvas.toArgb().toLong() and 0xFFFFFFFFL
        val primaryArgb = colors.inkPrimary.toArgb().toLong() and 0xFFFFFFFFL
        val secondaryArgb = colors.inkSecondary.toArgb().toLong() and 0xFFFFFFFFL
        val emberArgb = colors.accentEmber.toArgb().toLong() and 0xFFFFFFFFL
        val inverseArgb = colors.inkInverse.toArgb().toLong() and 0xFFFFFFFFL
        val accentInkArgb = colors.accentInk.toArgb().toLong() and 0xFFFFFFFFL

        val primaryContrast = wcagContrastRatio(primaryArgb, canvasArgb)
        val secondaryContrast = wcagContrastRatio(secondaryArgb, canvasArgb)
        val emberContrast = wcagContrastRatio(emberArgb, canvasArgb)
        val orbIconContrast = wcagContrastRatio(inverseArgb, accentInkArgb)

        assertTrue("InkPrimary contrast $primaryContrast < 4.5", primaryContrast >= 4.5)
        assertTrue("InkSecondary contrast $secondaryContrast < 4.5", secondaryContrast >= 4.5)
        assertTrue("AccentEmber large-text (22sp SemiBold) contrast $emberContrast < 3.0", emberContrast >= 3.0)
        assertTrue("Orb icon contrast $orbIconContrast < 4.5", orbIconContrast >= 4.5)

        // 所有 6 组 FilmAura 顶光色下，实心次要文本 inkSecondary 仍稳定满足 >= 4.5:1。
        for (aura in FilmAura.entries) {
            val auraLightArgb = aura.auraLight.toArgb().toLong() and 0xFFFFFFFFL
            val auraSecondaryContrast = wcagContrastRatio(secondaryArgb, auraLightArgb)
            assertTrue(
                "InkSecondary contrast against ${aura.name}.auraLight ($auraSecondaryContrast) < 4.5",
                auraSecondaryContrast >= 4.5,
            )
        }
    }
}
