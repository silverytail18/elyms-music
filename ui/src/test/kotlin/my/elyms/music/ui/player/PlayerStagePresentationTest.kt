@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.graphics.toArgb
import java.util.UUID
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.Availability
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.QueueEntryView
import my.elyms.music.domain.Snapshot
import my.elyms.music.ui.lyrics.FakeLyricsPort
import my.elyms.music.ui.lyrics.LyricsTrackMode
import my.elyms.music.ui.lyrics.LyricsUiController
import my.elyms.music.ui.lyrics.lyricLineDepthAlpha
import my.elyms.music.ui.lyrics.lyricLineScale
import my.elyms.music.ui.lyrics.lyricsModeFromIndex
import my.elyms.music.ui.lyrics.lyricsModeIndex
import my.elyms.music.ui.lyrics.wcagContrastRatio
import my.elyms.music.ui.queue.FakeQueuePort
import my.elyms.music.ui.queue.PendingRemovalUiState
import my.elyms.music.ui.queue.QueueContentState
import my.elyms.music.ui.queue.QueuePortCommand
import my.elyms.music.ui.queue.QueueUiController
import my.elyms.music.ui.queue.QueueUiState
import my.elyms.music.ui.queue.mapQueueUiState
import my.elyms.music.ui.queue.toDrawerActionsState
import my.elyms.music.ui.theme.ElymsColors
import my.elyms.music.ui.theme.ElymsMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStagePresentationTest {

    private val entry1 = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val entry2 = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val entry3 = UUID.fromString("33333333-3333-3333-3333-333333333333")

    private val track42 = PlayerTrackInfo(
        trackId = 42L,
        mediaId = "m_42",
        title = "松风与微雨",
        artist = "林屿",
        album = "雨夜胶片集",
        coverKey = "cover_42",
    )

    @Test
    fun sharedStageCoverKeyMatchesSpecFormatAndStaysStableAcrossMiniPlayerAndLyrics() {
        assertEquals("cover_42", sharedStageCoverKey(trackId = 42L, entryId = entry1))
        // 同曲目在不同队列项中共享同一 cover_${track.id} 键，保证三端锚点稳定配对。
        assertEquals(
            sharedStageCoverKey(trackId = 42L, entryId = entry1),
            sharedStageCoverKey(trackId = 42L, entryId = entry2),
        )
        assertNotEquals(
            sharedStageCoverKey(trackId = 42L, entryId = entry1),
            sharedStageCoverKey(trackId = 99L, entryId = entry1),
        )

        val mini = mapPlayerUiState(
            PlayerSnapshot(entryId = entry1, trackInfo = track42, phase = PlayerPhase.Playing),
        ).toMiniPlayerBarUiState()
        assertEquals("cover_42", mini.sharedCoverKey)
        assertEquals(42L, mini.trackId)

        // 元数据缺失时以 entryId 兜底，绝不退化为空字符串碰撞。
        val missingMetaKey = sharedStageCoverKey(trackId = null, entryId = entry1)
        assertEquals("cover_$entry1", missingMetaKey)
        assertNotEquals(missingMetaKey, sharedStageCoverKey(trackId = null, entryId = entry2))
        assertEquals("cover_none", sharedStageCoverKey(trackId = null, entryId = null))
    }

    @Test
    fun queueDrawerEmptyStateDisablesClearAndModeChipsAndGatesFeaturedButton() {
        val empty = mapQueueUiState(
            queueEntries = emptyList(),
            playerSnapshot = PlayerSnapshot(),
            isStarted = true,
        )
        val emptyActions = empty.toDrawerActionsState(hasFeaturedAction = true)
        assertFalse(emptyActions.canClear)
        assertFalse(emptyActions.canToggleRepeat)
        assertFalse(emptyActions.canToggleShuffle)
        assertTrue(emptyActions.showLoadFeaturedAction)
        assertFalse(empty.toDrawerActionsState(hasFeaturedAction = false).showLoadFeaturedAction)

        // 末曲滑删尚在撤销窗口内：保持空态禁用清空/模式，但不以「载入精选队列」覆盖撤销引导。
        val pendingUndoEmpty = mapQueueUiState(
            queueEntries = listOf(QueueEntryView(entry1, track42, isCurrent = true)),
            playerSnapshot = PlayerSnapshot(entryId = entry1),
            isStarted = true,
            pendingRemoval = PendingRemovalUiState(
                entryId = entry1,
                title = track42.title.takeIf { it.isNotBlank() } ?: UNKNOWN_TRACK_TITLE,
                artist = track42.artist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST_NAME,
                originalIndex = 0,
                deadlineMs = 5_000L,
            ),
        )
        val pendingActions = pendingUndoEmpty.toDrawerActionsState(hasFeaturedAction = true)
        assertFalse(pendingActions.canClear)
        assertFalse(pendingActions.canToggleRepeat)
        assertFalse(pendingActions.canToggleShuffle)
        assertFalse(pendingActions.showLoadFeaturedAction)

        // 有曲目时全部操作启用，不显示空态引导按钮。
        val populated = mapQueueUiState(
            queueEntries = listOf(QueueEntryView(entry1, track42, isCurrent = true)),
            playerSnapshot = PlayerSnapshot(entryId = entry1, phase = PlayerPhase.Playing),
            isStarted = true,
        )
        val populatedActions = populated.toDrawerActionsState(hasFeaturedAction = true)
        assertTrue(populatedActions.canClear)
        assertTrue(populatedActions.canToggleRepeat)
        assertTrue(populatedActions.canToggleShuffle)
        assertFalse(populatedActions.showLoadFeaturedAction)

        // Loading / Error 状态同样保持禁用。
        val loadingActions = QueueUiState(contentState = QueueContentState.Loading()).toDrawerActionsState(true)
        assertFalse(loadingActions.canClear)
        assertFalse(loadingActions.canToggleRepeat)
        assertFalse(loadingActions.canToggleShuffle)
        assertFalse(loadingActions.showLoadFeaturedAction)
    }

    @Test
    fun clearQueueRemovesNonCurrentEntriesFirstThenCurrentViaExistingQueuePort() {
        val queuePort = FakeQueuePort(
            Snapshot(
                listOf(
                    QueueEntryView(entry1, track42, isCurrent = false),
                    QueueEntryView(entry2, track42, isCurrent = true),
                    QueueEntryView(entry3, track42, isCurrent = false),
                ),
            ),
        )
        queuePort.removeHandler = { id ->
            val remaining = queuePort.snapshot().filterNot { it.entryId == id }
            queuePort.emit(Snapshot(remaining))
            true
        }
        val playerPort = FakePlayerPort(PlayerSnapshot(entryId = entry2, trackInfo = track42, phase = PlayerPhase.Playing))
        val controller = QueueUiController(queuePort, playerPort)
        controller.start()

        assertTrue(controller.clearQueue())
        assertEquals(
            listOf(
                QueuePortCommand.Remove(entry1),
                QueuePortCommand.Remove(entry3),
                QueuePortCommand.Remove(entry2),
            ),
            queuePort.recordedCommands,
        )
        assertTrue(controller.state.value.contentState is QueueContentState.Empty)
        assertFalse(controller.clearQueue())
        controller.close()
    }

    @Test
    fun lyricsSegmentedModeAndDepthScaleMappingMatchSpec() {
        assertEquals(0, lyricsModeIndex(LyricsTrackMode.ORIGINAL))
        assertEquals(1, lyricsModeIndex(LyricsTrackMode.TRANSLATION))
        assertEquals(2, lyricsModeIndex(LyricsTrackMode.ROMANIZATION))

        assertEquals(LyricsTrackMode.ORIGINAL, lyricsModeFromIndex(0))
        assertEquals(LyricsTrackMode.TRANSLATION, lyricsModeFromIndex(1))
        assertEquals(LyricsTrackMode.ROMANIZATION, lyricsModeFromIndex(2))
        assertEquals(LyricsTrackMode.ORIGINAL, lyricsModeFromIndex(-1))
        assertEquals(LyricsTrackMode.ORIGINAL, lyricsModeFromIndex(99))

        // 三档景深透明：活动行 100% / 邻行 40% / 远行 24%；前奏无活动行时统一 40%。
        assertEquals(1f, lyricLineDepthAlpha(lineIndex = 3, activeLineIndex = 3), 1e-4f)
        assertEquals(0.40f, lyricLineDepthAlpha(lineIndex = 2, activeLineIndex = 3), 1e-4f)
        assertEquals(0.40f, lyricLineDepthAlpha(lineIndex = 4, activeLineIndex = 3), 1e-4f)
        assertEquals(0.24f, lyricLineDepthAlpha(lineIndex = 1, activeLineIndex = 3), 1e-4f)
        assertEquals(0.24f, lyricLineDepthAlpha(lineIndex = 5, activeLineIndex = 3), 1e-4f)
        assertEquals(0.40f, lyricLineDepthAlpha(lineIndex = 0, activeLineIndex = -1), 1e-4f)

        // GPU 缩放呼吸：活动行 1.0× / 非活动行 0.82×。
        assertEquals(1f, lyricLineScale(isActive = true), 1e-4f)
        assertEquals(0.82f, lyricLineScale(isActive = false), 1e-4f)
    }

    @Test
    fun lyricsHairlineSeekToFractionRespectsPreviewClampingAndSeekability() = runTest {
        val playerPort = FakePlayerPort(
            PlayerSnapshot(
                entryId = entry1,
                trackInfo = track42,
                phase = PlayerPhase.Playing,
                positionMs = 5_000L,
                durationMs = 30_000L,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
            ),
        )
        val controller = LyricsUiController(
            playerPort = playerPort,
            lyricsPort = FakeLyricsPort(),
            coroutineScope = backgroundScope,
        )
        controller.start()

        assertTrue(controller.seekToFraction(0.5f))
        assertEquals(listOf(PlayerPortCommand.SeekTo(15_000L)), playerPort.recordedCommands)

        // 越界比例钳制到窗口边界 [0, 30_000]。
        assertTrue(controller.seekToFraction(1.5f))
        assertEquals(PlayerPortCommand.SeekTo(30_000L), playerPort.recordedCommands.last())

        // 不可 seek 阶段返回 false 且不发命令。
        playerPort.emit(
            PlayerSnapshot(
                entryId = entry1,
                trackInfo = track42,
                phase = PlayerPhase.Preparing,
                durationMs = null,
                availability = Availability.Full(Quality.SQ, null),
            ),
        )
        val countBefore = playerPort.recordedCommands.size
        assertFalse(controller.seekToFraction(0.25f))
        assertEquals(countBefore, playerPort.recordedCommands.size)
        controller.close()
    }

    @Test
    fun pullDismissPhysicsDockCompensationAndReducedMotionMatchSpec() {
        // 6dp 触发阈值、120dp 内 1:1、>120dp 施加 0.42× 阻尼。
        assertEquals(0f, applyPullDampingDp(-10f), 1e-4f)
        assertEquals(0f, applyPullDampingDp(6f), 1e-4f)
        assertEquals(60f, applyPullDampingDp(66f), 1e-4f)
        assertEquals(120f, applyPullDampingDp(126f), 1e-4f)
        assertEquals(162f, applyPullDampingDp(226f), 1e-4f)

        // 释手判定：>105dp 或 vy > 0.55 dp/ms。
        assertFalse(shouldDismissPlayerOnPullRelease(105f, 0.55f))
        assertTrue(shouldDismissPlayerOnPullRelease(105.1f, 0f))
        assertTrue(shouldDismissPlayerOnPullRelease(20f, 0.56f))

        // 视觉微缩与圆角：0→(1.0, 0dp)，满拉→(0.94, 28dp)。
        val rest = computePullVisualTransform(0f)
        assertEquals(1f, rest.scale, 1e-4f)
        assertEquals(0f, rest.cornerRadiusDp, 1e-4f)
        val full = computePullVisualTransform(280f)
        assertEquals(0.94f, full.scale, 1e-4f)
        assertEquals(28f, full.cornerRadiusDp, 1e-4f)

        // 反向 FLIP 底座 16dp 下移量补偿。
        assertEquals(1000f, compensateDockDropOffsetPx(1000f, 48f, isDockHidden = false), 1e-4f)
        assertEquals(952f, compensateDockDropOffsetPx(1000f, 48f, isDockHidden = true), 1e-4f)

        // 转景时序与减弱动画（<= 10ms 线性瞬切）。
        assertEquals(ElymsMotion.T4, stageMotionTiming(StageTransitionMode.ExpandToPlayer, false).durationMs)
        assertEquals(ElymsMotion.emphasizedDecel, stageMotionTiming(StageTransitionMode.ExpandToPlayer, false).easing)
        assertEquals(ElymsMotion.T3, stageMotionTiming(StageTransitionMode.CollapseToMini, false).durationMs)
        assertEquals(ElymsMotion.standardFluid, stageMotionTiming(StageTransitionMode.CollapseToMini, false).easing)
        assertEquals(ElymsMotion.T3, stageMotionTiming(StageTransitionMode.ToggleLyrics, false).durationMs)

        for (mode in StageTransitionMode.entries) {
            val reduced = stageMotionTiming(mode, reducedMotion = true)
            assertTrue("Reduced motion duration ${reduced.durationMs} > 10ms", reduced.durationMs <= 10)
            assertEquals(LinearEasing, reduced.easing)
        }
    }

    @Test
    fun folioLyricsActualTokenContrastValuesStayWithinVerifiedBounds() {
        val colors = ElymsColors()
        val canvas = colors.canvas.toArgb().toLong() and 0xFFFFFFFFL
        val primary = colors.inkPrimary.toArgb().toLong() and 0xFFFFFFFFL
        val secondary = colors.inkSecondary.toArgb().toLong() and 0xFFFFFFFFL
        val ember = colors.accentEmber.toArgb().toLong() and 0xFFFFFFFFL

        assertTrue(wcagContrastRatio(primary, canvas) >= 15.0)
        assertTrue(wcagContrastRatio(secondary, canvas) >= 5.5)
        assertTrue(wcagContrastRatio(ember, canvas) >= 4.4)
    }
}
