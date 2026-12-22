@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.ui.history

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryEntry
import my.elyms.music.domain.HistorySnapshot
import my.elyms.music.domain.QueueItem
import my.elyms.music.domain.Snapshot
import my.elyms.music.ui.player.FakePlayerPort
import my.elyms.music.ui.player.PlayerPortCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryUiControllerTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val scopeA1 = AccountScope("account-a", 1L)
    private val scopeA2 = AccountScope("account-a", 2L)
    private val nowMs = ZonedDateTime.of(2026, 12, 22, 14, 20, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun emptyHistoryStartsInLoadingThenMapsToEmptyState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val port = FakeHistoryPort()
        val controller = HistoryUiController(
            historyPort = port,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )

        assertTrue(controller.state.value.content is HistoryContentState.Loading)
        assertFalse(controller.state.value.canRequestClear)

        controller.start()
        assertEquals(1, port.activeObserverCount(scopeA1))
        val empty = controller.state.value.content as HistoryContentState.Empty
        assertEquals(scopeA1, empty.scope)
        assertEquals(HistoryContentState.DEFAULT_EMPTY_TITLE, empty.title)
        assertFalse(controller.requestClear())
        assertFalse(controller.state.value.isClearDialogVisible)

        controller.close()
        assertEquals(0, port.activeObserverCount(scopeA1))
    }

    @Test
    fun aggregatedListReflectsLiveRecordsAndLatestMetadata() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val port = FakeHistoryPort()
        val controller = HistoryUiController(
            historyPort = port,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )
        controller.start()

        assertTrue(
            port.record(
                scopeA1,
                HistoryEntry(
                    trackId = 101L,
                    mediaId = "m_101",
                    title = "旧标题",
                    playedAtMs = nowMs - 10_000L,
                    artist = "歌手甲",
                ),
            ),
        )
        assertTrue(
            port.record(
                scopeA1,
                HistoryEntry(
                    trackId = 202L,
                    mediaId = "m_202",
                    title = "插播曲目",
                    playedAtMs = nowMs - 5_000L,
                    artist = "歌手乙",
                ),
            ),
        )
        assertTrue(
            port.record(
                scopeA1,
                HistoryEntry(
                    trackId = 101L,
                    mediaId = "m_101_sq",
                    title = "新标题",
                    playedAtMs = nowMs,
                    artist = "歌手甲",
                ),
            ),
        )

        val content = controller.state.value.content as HistoryContentState.Content
        assertEquals(3, content.totalPlayRecords)
        assertEquals(listOf(101L, 202L), content.items.map { it.trackId })
        assertEquals("新标题", content.items[0].title)
        assertEquals(2, content.items[0].playCount)
        assertEquals("播放 2 次", content.items[0].playCountLabel)
        assertEquals("今天 14:20", content.items[0].lastPlayedLabel)
        assertEquals(1, content.items[1].playCount)

        controller.close()
    }

    @Test
    fun replayTrackOnEmptyQueueEnqueuesAndCallsPlayWithoutNext() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val historyPort = FakeHistoryPort().apply {
            setSnapshot(
                HistorySnapshot(
                    scope = scopeA1,
                    entries = Snapshot(
                        listOf(
                            HistoryEntry(
                                trackId = 777L,
                                mediaId = "media_777",
                                title = "目标重播曲目",
                                playedAtMs = nowMs,
                            ),
                        ),
                    ),
                ),
            )
        }
        val queue = FakePlaybackQueue()
        val playerPort = FakePlayerPort.sampleEmpty()
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            replayCommand = QueuePlayerHistoryReplayCommand(queue, playerPort),
            ioDispatcher = dispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )
        controller.start()

        assertTrue(controller.replayTrack(777L))
        assertEquals(1, queue.recordedEnqueueNext.size)
        assertEquals(777L, queue.recordedEnqueueNext.single().trackId)
        assertEquals("media_777", queue.recordedEnqueueNext.single().mediaId)
        assertEquals(listOf(PlayerPortCommand.Play), playerPort.recordedCommands)
        assertNull(controller.state.value.feedbackMessage)

        // Unknown trackId dispatches nothing.
        assertFalse(controller.replayTrack(999L))
        assertEquals(1, queue.recordedEnqueueNext.size)
        assertEquals(listOf(PlayerPortCommand.Play), playerPort.recordedCommands)

        controller.close()
    }

    @Test
    fun replayTrackOnNonEmptyQueueEnqueuesNextAdvancesAndPlays() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val historyPort = FakeHistoryPort().apply {
            setSnapshot(
                HistorySnapshot(
                    scope = scopeA1,
                    entries = Snapshot(
                        listOf(
                            HistoryEntry(
                                trackId = 888L,
                                mediaId = "media_888",
                                title = "历史曲目",
                                playedAtMs = nowMs,
                            ),
                        ),
                    ),
                ),
            )
        }
        val queue = FakePlaybackQueue(
            initialItems = listOf(QueueItem(trackId = 10L, mediaId = "playing_now")),
        )
        val playerPort = FakePlayerPort.samplePlaying()
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            replayCommand = QueuePlayerHistoryReplayCommand(queue, playerPort),
            ioDispatcher = dispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )
        controller.start()

        assertTrue(controller.replayTrack(888L))
        assertEquals(1, queue.recordedEnqueueNext.size)
        assertEquals(888L, queue.recordedEnqueueNext.single().trackId)
        assertEquals("media_888", queue.recordedEnqueueNext.single().mediaId)
        assertEquals(
            listOf(PlayerPortCommand.Next, PlayerPortCommand.Play),
            playerPort.recordedCommands,
        )

        // When enqueueNext fails, no player commands are dispatched and safe error copy is shown.
        playerPort.clearRecordedCommands()
        queue.enqueueNextShouldSucceed = false
        assertFalse(controller.replayTrack(888L))
        assertTrue(playerPort.recordedCommands.isEmpty())
        assertEquals(
            HistoryUiController.SAFE_REPLAY_ERROR_MESSAGE,
            controller.state.value.feedbackMessage,
        )

        controller.close()
    }

    @Test
    fun clearHistoryRequiresConfirmationAndTransitionsToEmptyAfterConfirm() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val historyPort = FakeHistoryPort.sample(scope = scopeA1, nowMs = nowMs)
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )
        controller.start()

        assertTrue(controller.state.value.content is HistoryContentState.Content)
        assertTrue(controller.state.value.canRequestClear)

        // Calling confirmClear before requestClear must NOT invoke HistoryPort.clear.
        assertFalse(controller.confirmClear())
        assertEquals(0, historyPort.clearCallCount)

        // Requesting clear opens confirmation dialog without calling clear.
        assertTrue(controller.requestClear())
        assertTrue(controller.state.value.isClearDialogVisible)
        assertEquals(0, historyPort.clearCallCount)

        // Cancelling dismisses dialog without calling clear and keeps content intact.
        controller.cancelClear()
        assertFalse(controller.state.value.isClearDialogVisible)
        assertEquals(0, historyPort.clearCallCount)
        assertTrue(controller.state.value.content is HistoryContentState.Content)

        // Confirming invokes HistoryPort.clear once and transitions immediately to Empty.
        assertTrue(controller.requestClear())
        assertTrue(controller.confirmClear())
        assertEquals(1, historyPort.clearCallCount)
        assertEquals(listOf(scopeA1), historyPort.clearedScopes)
        assertFalse(controller.state.value.isClearDialogVisible)
        assertTrue(controller.state.value.content is HistoryContentState.Empty)
        assertNull(controller.state.value.feedbackMessage)

        controller.close()
    }

    @Test
    fun clearFailurePreservesSnapshotAndShowsSafeCopyWithoutLeakingException() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val historyPort = FakeHistoryPort.sample(scope = scopeA1, nowMs = nowMs).apply {
            clearShouldSucceed = false
        }
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )
        controller.start()

        assertTrue(controller.requestClear())
        assertFalse(controller.confirmClear())
        assertEquals(1, historyPort.clearCallCount)
        assertFalse(controller.state.value.isClearDialogVisible)
        assertTrue(controller.state.value.content is HistoryContentState.Content)
        assertEquals(
            HistoryUiController.SAFE_CLEAR_ERROR_MESSAGE,
            controller.state.value.feedbackMessage,
        )

        // Exception path must also preserve content and never echo raw exception text.
        historyPort.clearError = IllegalStateException("secret_token=abc path=/data/user/0/history")
        assertTrue(controller.requestClear())
        assertFalse(controller.confirmClear())
        assertEquals(2, historyPort.clearCallCount)
        assertTrue(controller.state.value.content is HistoryContentState.Content)
        val message = controller.state.value.feedbackMessage!!
        assertEquals(HistoryUiController.SAFE_CLEAR_ERROR_MESSAGE, message)
        assertFalse(message.contains("secret_token"))
        assertFalse(message.contains("/data/user/0"))

        controller.dismissFeedback()
        assertNull(controller.state.value.feedbackMessage)
        controller.close()
    }

    @Test
    fun scopeChangeClosesOldSubscriptionAndIsolatesNewGeneration() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val historyPort = FakeHistoryPort().apply {
            setSnapshot(
                HistorySnapshot(
                    scope = scopeA1,
                    entries = Snapshot(
                        listOf(
                            HistoryEntry(
                                trackId = 1L,
                                mediaId = "gen1_song",
                                title = "一代历史歌曲",
                                playedAtMs = nowMs,
                            ),
                        ),
                    ),
                ),
            )
            setSnapshot(
                HistorySnapshot(
                    scope = scopeA2,
                    entries = Snapshot(
                        listOf(
                            HistoryEntry(
                                trackId = 2L,
                                mediaId = "gen2_song",
                                title = "二代历史歌曲",
                                playedAtMs = nowMs,
                            ),
                        ),
                    ),
                ),
            )
        }
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )
        controller.start()
        assertEquals(1, historyPort.activeObserverCount(scopeA1))
        assertTrue(controller.requestClear())

        controller.onScopeChanged(scopeA2)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertTrue(controller.state.value.content is HistoryContentState.Loading)
        assertFalse(controller.state.value.isClearDialogVisible)

        controller.start()
        assertEquals(1, historyPort.activeObserverCount(scopeA2))
        val gen2Content = controller.state.value.content as HistoryContentState.Content
        assertEquals(listOf(2L), gen2Content.items.map { it.trackId })
        assertEquals("二代历史歌曲", gen2Content.items.single().title)

        controller.close()
        assertEquals(0, historyPort.activeObserverCount())
    }
}
