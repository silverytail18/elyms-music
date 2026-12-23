package my.elyms.music.playback

import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import my.elyms.music.domain.*
import my.elyms.music.playback.queue.QueueEngine
import my.elyms.music.sourceapi.*
import my.elyms.music.ui.catalog.*
import my.elyms.music.ui.history.*
import my.elyms.music.ui.login.*
import my.elyms.music.ui.lyrics.*
import my.elyms.music.ui.player.PlayerUiController
import my.elyms.music.ui.player.toMiniPlayerBarUiState
import my.elyms.music.ui.queue.QueueContentState
import my.elyms.music.ui.queue.QueueUiController
import org.junit.Assert.*
import org.junit.Test

/** 使用服务同款引擎和两个适配器。仅替换账号、网络、输出和文件边界。 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssemblyIntegrationTest {
    @Test fun loginCatalogPlaybackLyricsQueueAndHistoryReplay() = runTest {
        val login = FakeQrLoginPort(clockElapsedMs = { currentTime })
        val account = object : AccountPort {
            override suspend fun current() = if (login.snapshot.state == QrLoginState.Committed)
                AccountSnapshot(AccountScope("demo", 3), "合成账号") else null
            override suspend fun logout(expected: AccountScope) = error("未请求退出")
        }
        assertNull(account.current())
        login.programScenario(FakeQrLoginScenario.Success)
        val loginDispatcher = QrLoginCommandDispatcher(login)
        assertTrue(loginDispatcher.start(login.snapshot))
        assertEquals(QrLoginState.ChallengeReady, login.advance().state)
        repeat(5) { login.advance() }
        assertEquals(QrLoginState.CandidateConfirm, login.snapshot.state)
        assertTrue(loginDispatcher.confirmCandidate(login.snapshot))
        assertEquals(QrLoginState.Committed, login.snapshot.state)
        val scope = checkNotNull(account.current()).scope
        val catalog = CatalogUiController(FakeCatalogPort.sample(scope), scope)
        catalog.loadPlaylists()
        catalog.loadLiked()
        catalog.openPlaylistDetail(checkNotNull(catalog.findPlaylist(scope, 101)))
        val tracks = catalog.state.value.playlistDetailState as CatalogListUiState.Content<CatalogRowItem>
        assertEquals(scope, tracks.scope)
        val row = tracks.items.first()
        assertEquals(301L, row.id)
        val info = PlayerTrackInfo(row.id, row.id.toString(), row.title)
        val lookup: (QueueItem) -> PlayerTrackInfo? = { item -> info.takeIf { it.trackId == item.trackId } }
        val io = StandardTestDispatcher(testScheduler)
        val store = FakeHistoryPort()
        val history = PlaybackHistory(scope, store, io, lookup)
        val queue = QueueEngine()
        val output = PlaybackEngineTest.Player()
        val requests = mutableListOf<Pair<Long, Quality>>()
        val sources = PlaybackSourcePort { id, quality ->
            requests += id to quality
            PreparedPlayback.Plain(Availability.Full(quality, null), MediaBytes { _, _ -> error("不读媒体") })
        }
        val positions = object : PositionPort {
            override fun load(entryId: UUID): ResumePosition? = null
            override fun save(entryId: UUID, position: ResumePosition?) = true
        }
        val engine = PlaybackEngine(queue, sources, positions, output, backgroundScope, io, io,
            history = history, now = { currentTime })
        val player = EnginePlayerPort(engine, lookup)
        val queuePort = EngineQueuePort(engine, queue, lookup)
        val play = QueuePlayerHistoryReplayCommand(queue, player)
        val lyricData = FakeLyricsPort().apply {
            setResult(scope, row.id, LyricsResult.Available(FakeLyricsPort.sampleDocument(scope, row.id)))
        }
        val lyrics = LyricsUiController(player, lyricData, backgroundScope, scope)
        val list = QueueUiController(queuePort, player)
        val historyUi = HistoryUiController(history, scope, play, io)
        val mini = PlayerUiController(player)
        val expanded = PlayerUiController(player)
        try {
            historyUi.start()
            mini.start()
            expanded.start()
            list.start()
            lyrics.start()
            assertFalse(mini.state.value.toMiniPlayerBarUiState().visible)
            assertTrue(play.replay(row.id, info.mediaId))
            runCurrent()
            val first = checkNotNull(queue.current())
            assertEquals(listOf(row.id to Quality.STANDARD), requests)
            assertEquals(1, output.loads)
            assertTrue(output.play)
            val token = output.token
            engine.ready(token)
            runCurrent()
            assertTrue(history.snapshot(scope).entries.isEmpty())
            engine.playing(token, true)
            engine.playing(token, true)
            advanceTimeBy(201)
            runCurrent()
            val bar = mini.state.value.toMiniPlayerBarUiState()
            assertTrue(bar.visible && bar.isPlaying)
            assertEquals(row.title, bar.title)
            assertEquals(first.entryId, bar.entryId)
            assertEquals(bar.entryId, expanded.state.value.entryId)
            assertEquals(PlayerPhase.Playing, expanded.state.value.phase)
            assertEquals(first.entryId, (lyrics.state.value.body as LyricsBodyState.Available).entryId)
            assertEquals(listOf(LyricsPortRequest(scope, row.id)), lyricData.recordedRequests)
            assertEquals(first.entryId, (list.state.value.contentState as QueueContentState.Content)
                .items.single { it.isActivelyPlaying }.entryId)
            assertEquals(row.title, history.snapshot(scope).entries.single().title)

            // 从暂停态重播，只有 next 没有 play 会使第二次装载保持暂停。
            player.pause()
            assertTrue(historyUi.replayTrack(row.id))
            runCurrent()
            val second = checkNotNull(queue.current())
            assertNotEquals(first.entryId, second.entryId)
            assertEquals(listOf(first, second), queue.snapshot().items)
            assertEquals(listOf(first.entryId), queue.snapshot().history)
            assertEquals(listOf(row.id, row.id), requests.map { it.first })
            assertEquals(2, output.loads)
            assertTrue(output.play)
            engine.playing(token, true)
            runCurrent()
            assertEquals(1, history.snapshot(scope).entries.size)
            engine.playing(output.token, true)
            advanceTimeBy(201)
            runCurrent()
            val records = history.snapshot(scope).entries
            assertEquals(2, records.size)
            assertNotEquals(records.first().entryId, records.last().entryId)
            assertEquals(2, (historyUi.state.value.content as HistoryContentState.Content)
                .items.single().playCount)
            assertEquals(second.entryId, lyrics.state.value.entryId)
            assertEquals(2, lyricData.recordedRequests.size)
            assertEquals(second.entryId, queuePort.snapshot().single { it.isCurrent }.entryId)
            assertTrue(history.snapshot(scope.copy(generation = 4)).entries.isEmpty())
        } finally {
            historyUi.close()
            lyrics.close()
            list.close()
            expanded.close()
            mini.close()
            engine.close()
        }
        assertEquals(0, store.activeObserverCount())
    }
}
