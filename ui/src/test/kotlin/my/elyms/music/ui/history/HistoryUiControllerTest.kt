@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.ui.history

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryEntry
import my.elyms.music.domain.HistoryPort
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

    /**
     * Manual FIFO [CoroutineDispatcher] for IO-side phase control inside [runTest].
     *
     * Unlike a second [StandardTestDispatcher] backed by a separate `TestCoroutineScheduler`,
     * a plain [CoroutineDispatcher] does not trigger `kotlinx-coroutines-test` scheduler
     * consistency checks when `withContext(ioDispatcher)` switches out of `runTest`.
     */
    private class ManualIoDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        val pendingTaskCount: Int
            get() = queue.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runNext() {
            check(queue.isNotEmpty()) { "Expected a queued IO task, but queue was empty" }
            queue.removeFirst().run()
        }
    }

    @Test
    fun leaveDuringStartAfterObserveRegistrationClosesSubscriptionWithoutLeak() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val historyPort = FakeHistoryPort.sample(scope = scopeA1, nowMs = nowMs)
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )

        val startJob = launch { controller.start() }

        // 阶段 1（主调度器 runCurrent）：start() 推进至 withContext(ioDispatcher)，向 IO 队列投递注册任务。
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertFalse(startJob.isCompleted)

        // 阶段 2（ManualIoDispatcher runNext）：IO 执行 observe()、接管句柄并交付首帧，主调度器尚未恢复 start()。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertEquals(1, historyPort.activeObserverCount(scopeA1))
        assertTrue(controller.state.value.content is HistoryContentState.Content)
        assertFalse(startJob.isCompleted)

        // 阶段 3（竞争注入，主调度器恢复前）：模拟离页取消 startJob 并 close()，订阅数应立即归零。
        startJob.cancel()
        controller.close()
        assertEquals(0, historyPort.activeObserverCount(scopeA1))

        // 阶段 4（主调度器 runCurrent）：start() 恢复并完成取消收尾，订阅数保持为零且无残留 IO 任务。
        runCurrent()
        assertTrue(startJob.isCompleted)
        assertTrue(startJob.isCancelled)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertEquals(0, ioDispatcher.pendingTaskCount)
    }

    @Test
    fun cancelAndScopeChangeBeforeStartResumesClosesOldGenerationWithoutLeak() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val historyPort = FakeHistoryPort().apply {
            setSnapshot(
                HistorySnapshot(
                    scope = scopeA1,
                    entries = Snapshot(
                        listOf(
                            HistoryEntry(
                                trackId = 11L,
                                mediaId = "gen1_song",
                                title = "一代曲目",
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
                                trackId = 22L,
                                mediaId = "gen2_song",
                                title = "二代曲目",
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
            ioDispatcher = ioDispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )

        val gen1StartJob = launch { controller.start() }

        // 阶段 1（主调度器 runCurrent）：一代 start() 投递 observe(scopeA1) 至 IO 队列。
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertFalse(gen1StartJob.isCompleted)

        // 阶段 2（ManualIoDispatcher runNext）：一代在 IO 完成注册并交付首帧，主调度器尚未恢复 gen1StartJob。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertEquals(1, historyPort.activeObserverCount(scopeA1))
        assertFalse(gen1StartJob.isCompleted)

        // 阶段 3（竞争注入，主调度器恢复前）：取消一代 start() 并切换至二代 scopeA2，旧代订阅应立即归零。
        gen1StartJob.cancel()
        controller.onScopeChanged(scopeA2)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertTrue(controller.state.value.content is HistoryContentState.Loading)

        val gen2StartJob = launch { controller.start() }

        // 阶段 4（主调度器 runCurrent）：一代取消恢复完成，二代 start() 投递 observe(scopeA2) 至 IO 队列。
        runCurrent()
        assertTrue(gen1StartJob.isCompleted)
        assertTrue(gen1StartJob.isCancelled)
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertEquals(0, historyPort.activeObserverCount(scopeA2))
        assertFalse(gen2StartJob.isCompleted)

        // 阶段 5（ManualIoDispatcher runNext）：二代在 IO 完成 observe(scopeA2) 注册并交付二代首帧。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertEquals(1, historyPort.activeObserverCount(scopeA2))
        assertFalse(gen2StartJob.isCompleted)

        // 阶段 6（主调度器 runCurrent）：二代 start() 在主调度器恢复完成，核对最终帧与订阅隔离。
        runCurrent()
        assertTrue(gen2StartJob.isCompleted)
        assertFalse(gen2StartJob.isCancelled)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertEquals(1, historyPort.activeObserverCount(scopeA2))
        assertNull(controller.state.value.feedbackMessage)
        val gen2Content = controller.state.value.content as HistoryContentState.Content
        assertEquals(1, gen2Content.totalPlayRecords)
        assertEquals(listOf(22L), gen2Content.items.map { it.trackId })
        assertEquals(listOf("gen2_song"), gen2Content.items.map { it.mediaId })
        assertEquals(listOf("二代曲目"), gen2Content.items.map { it.title })
        assertEquals(listOf(1), gen2Content.items.map { it.playCount })
        assertEquals(0, ioDispatcher.pendingTaskCount)

        controller.close()
        assertEquals(0, historyPort.activeObserverCount())
    }

    @Test
    fun cancelAndCloseInsideObserveCallbackReleasesHandleImmediatelyInIoBlock() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val delegate = FakeHistoryPort.sample(scope = scopeA1, nowMs = nowMs)
        var callbackEntered = false
        var observerCountInsideCallback = -1
        var onAfterRegister: (() -> Unit)? = null
        val interceptingPort = object : HistoryPort by delegate {
            override fun observe(
                scope: AccountScope,
                listener: (HistorySnapshot) -> Unit,
            ): AutoCloseable {
                val handle = delegate.observe(scope, listener)
                callbackEntered = true
                observerCountInsideCallback = delegate.activeObserverCount(scope)
                onAfterRegister?.invoke()
                return handle
            }
        }
        val controller = HistoryUiController(
            historyPort = interceptingPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )

        val startJob = launch { controller.start() }
        onAfterRegister = {
            startJob.cancel()
            controller.close()
        }

        // 阶段 1（主调度器 runCurrent）：start() 投递 observe() 至 IO 队列，拦截回调尚未执行。
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertFalse(callbackEntered)
        assertEquals(0, delegate.activeObserverCount(scopeA1))
        assertFalse(startJob.isCompleted)

        // 阶段 2（ManualIoDispatcher runNext）：IO 执行 observe()，在返回前触发 cancel()+close()；
        // 控制器必须在 IO 块内立即关闭刚拿到的句柄，此时调用方尚未在主调度器恢复。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertTrue(callbackEntered)
        assertEquals(1, observerCountInsideCallback)
        assertEquals(0, delegate.activeObserverCount(scopeA1))
        assertFalse(startJob.isCompleted)

        // 阶段 3（主调度器 runCurrent）：start() 在主调度器以取消异常完成，订阅数保持为零。
        runCurrent()
        assertTrue(startJob.isCompleted)
        assertTrue(startJob.isCancelled)
        assertEquals(0, delegate.activeObserverCount(scopeA1))
        assertEquals(0, ioDispatcher.pendingTaskCount)
    }

    @Test
    fun cancelOnlyBeforeStartResumesClosesSubscriptionViaCancellationCatch() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val historyPort = FakeHistoryPort.sample(scope = scopeA1, nowMs = nowMs)
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )

        val startJob = launch { controller.start() }

        // 阶段 1（主调度器 runCurrent）：start() 投递 observe() 至 IO 队列。
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertFalse(startJob.isCompleted)

        // 阶段 2（ManualIoDispatcher runNext）：IO 完成 observe() 并由本代接管句柄，主调度器尚未恢复 start()。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertEquals(1, historyPort.activeObserverCount(scopeA1))
        assertFalse(startJob.isCompleted)

        // 阶段 3（竞争注入，主调度器恢复前）：仅 cancel startJob，不调用 stop()/close()/onScopeChanged()。
        // 此时主调度器尚未恢复，句柄仍挂在本代上。
        startJob.cancel()
        assertEquals(1, historyPort.activeObserverCount(scopeA1))
        assertFalse(startJob.isCompleted)

        // 阶段 4（主调度器 runCurrent）：withContext 以 CancellationException 恢复，
        // start() 的取消捕获分支应摘除并关闭句柄，使订阅数归零。
        runCurrent()
        assertTrue(startJob.isCompleted)
        assertTrue(startJob.isCancelled)
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
        assertEquals(0, ioDispatcher.pendingTaskCount)

        // 阶段 5（验证可恢复重订阅）：再次启动 start() 应可正常建立新代订阅，不残留旧句柄。
        val retryStartJob = launch { controller.start() }
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(retryStartJob.isCompleted)
        assertFalse(retryStartJob.isCancelled)
        assertEquals(1, historyPort.activeObserverCount(scopeA1))
        assertTrue(controller.state.value.content is HistoryContentState.Content)

        controller.close()
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
    }

    @Test
    fun clearSuccessDoesNotOverwriteNewRecordArrivingBeforeConfirmResumes() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val historyPort = FakeHistoryPort.sample(scope = scopeA1, nowMs = nowMs)
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )

        // 阶段 1（主 runCurrent -> IO runNext -> 主 runCurrent）：完成初始订阅建立。
        val startJob = launch { controller.start() }
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(startJob.isCompleted)
        assertEquals(1, historyPort.activeObserverCount(scopeA1))
        assertTrue(controller.state.value.content is HistoryContentState.Content)

        assertTrue(controller.requestClear())
        assertTrue(controller.state.value.isClearDialogVisible)

        var clearResult: Boolean? = null
        val confirmJob = launch {
            clearResult = controller.confirmClear()
        }

        // 阶段 2（主调度器 runCurrent）：confirmClear() 进入 Clearing 态并投递 clear() 至 IO 队列。
        runCurrent()
        assertTrue(controller.state.value.isClearing)
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertEquals(0, historyPort.clearCallCount)
        assertFalse(confirmJob.isCompleted)

        // 阶段 3（ManualIoDispatcher runNext）：IO 执行 clear() 并推送空帧，confirmClear() 尚未在主调度器恢复。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertEquals(1, historyPort.clearCallCount)
        assertTrue(controller.state.value.content is HistoryContentState.Empty)
        assertFalse(confirmJob.isCompleted)

        // 阶段 4（竞争注入，主调度器恢复前）：新曲目起播并经由订阅回调写入。
        assertTrue(
            historyPort.record(
                scopeA1,
                HistoryEntry(
                    trackId = 9001L,
                    mediaId = "media_9001",
                    title = "清空后新起播曲目",
                    playedAtMs = nowMs,
                    artist = "新歌手",
                ),
            ),
        )
        assertTrue(controller.state.value.content is HistoryContentState.Content)

        // 阶段 5（主调度器 runCurrent）：confirmClear() 恢复，应关闭确认框并保留新曲目，不再强制回空。
        runCurrent()
        assertTrue(confirmJob.isCompleted)
        assertEquals(true, clearResult)
        assertEquals(1, historyPort.clearCallCount)
        assertEquals(listOf(scopeA1), historyPort.clearedScopes)
        assertFalse(controller.state.value.isClearDialogVisible)
        assertFalse(controller.state.value.isClearing)
        assertNull(controller.state.value.feedbackMessage)

        val finalContent = controller.state.value.content as HistoryContentState.Content
        assertEquals(1, finalContent.totalPlayRecords)
        assertEquals(listOf(9001L), finalContent.items.map { it.trackId })
        assertEquals(listOf("media_9001"), finalContent.items.map { it.mediaId })
        assertEquals(listOf("清空后新起播曲目"), finalContent.items.map { it.title })
        assertEquals(listOf("新歌手"), finalContent.items.map { it.artist })
        assertEquals(listOf(1), finalContent.items.map { it.playCount })
        assertTrue(controller.state.value.canRequestClear)
        assertEquals(0, ioDispatcher.pendingTaskCount)

        controller.close()
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
    }

    @Test
    fun clearFailureReloadDoesNotOverwriteNewerObserverFrame() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val historyPort = FakeHistoryPort.sample(scope = scopeA1, nowMs = nowMs).apply {
            clearShouldSucceed = false
        }
        val controller = HistoryUiController(
            historyPort = historyPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
            nowMsProvider = { nowMs },
            zoneId = zone,
        )

        // 阶段 1（主 runCurrent -> IO runNext -> 主 runCurrent）：完成初始订阅建立（旧记录 1001x2、1002x1）。
        val startJob = launch { controller.start() }
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(startJob.isCompleted)
        assertEquals(1, historyPort.activeObserverCount(scopeA1))

        assertTrue(controller.requestClear())
        var clearResult: Boolean? = null
        val confirmJob = launch {
            clearResult = controller.confirmClear()
        }

        // 阶段 2（主调度器 runCurrent）：confirmClear() 进入 Clearing 态并投递 clear() 至 IO 队列。
        runCurrent()
        assertTrue(controller.state.value.isClearing)
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertEquals(0, historyPort.clearCallCount)
        assertFalse(confirmJob.isCompleted)

        // 阶段 3（ManualIoDispatcher runNext）：IO 执行 clear() 返回 false（保留旧记录），主调度器尚未恢复。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertEquals(1, historyPort.clearCallCount)
        assertFalse(confirmJob.isCompleted)

        // 阶段 4（主调度器 runCurrent）：confirmClear() 感知失败后记录重读前版本，向 IO 队列投递 snapshot() 重读。
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        assertFalse(confirmJob.isCompleted)

        // 阶段 5（ManualIoDispatcher runNext）：IO 执行 snapshot() 读回旧快照（仅含 1001、1002），主调度器尚未恢复。
        ioDispatcher.runNext()
        assertEquals(0, ioDispatcher.pendingTaskCount)
        assertFalse(confirmJob.isCompleted)

        // 阶段 6（竞争注入，主调度器恢复前）：新曲目 9002 经由订阅回调到达，界面进入包含新旧记录的最新帧。
        assertTrue(
            historyPort.record(
                scopeA1,
                HistoryEntry(
                    trackId = 9002L,
                    mediaId = "media_9002",
                    title = "重读期间新曲目",
                    playedAtMs = nowMs,
                    artist = "新歌手",
                ),
            ),
        )

        // 阶段 7（主调度器 runCurrent）：confirmClear() 恢复，展示安全失败提示，且保留包含新旧记录的完整最新帧。
        runCurrent()
        assertTrue(confirmJob.isCompleted)
        assertEquals(false, clearResult)
        assertEquals(1, historyPort.clearCallCount)
        assertEquals(listOf(scopeA1), historyPort.clearedScopes)
        assertFalse(controller.state.value.isClearDialogVisible)
        assertFalse(controller.state.value.isClearing)
        assertEquals(
            HistoryUiController.SAFE_CLEAR_ERROR_MESSAGE,
            controller.state.value.feedbackMessage,
        )

        val finalContent = controller.state.value.content as HistoryContentState.Content
        assertEquals(4, finalContent.totalPlayRecords)
        assertEquals(listOf(9002L, 1001L, 1002L), finalContent.items.map { it.trackId })
        assertEquals(
            listOf("media_9002", "demo_media_1001", "demo_media_1002"),
            finalContent.items.map { it.mediaId },
        )
        assertEquals(
            listOf("重读期间新曲目", "星海航线", "清晨电车"),
            finalContent.items.map { it.title },
        )
        assertEquals(
            listOf("新歌手", "示例歌手甲", "示例歌手乙"),
            finalContent.items.map { it.artist },
        )
        assertEquals(listOf(1, 2, 1), finalContent.items.map { it.playCount })
        assertEquals(0, ioDispatcher.pendingTaskCount)

        controller.close()
        assertEquals(0, historyPort.activeObserverCount(scopeA1))
    }
}
