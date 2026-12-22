package my.elyms.music.playback

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import my.elyms.music.domain.*
import my.elyms.music.playback.queue.QueueEngine
import my.elyms.music.sourceapi.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackHistoryTest {
    private val account = AccountScope("local", 3)
    private val queue = QueueEngine()
    private val first = QueueItem(1, "first")
    private val second = QueueItem(2, "second")
    private val player = PlaybackEngineTest.Player()
    private val bytes = MediaBytes { _, _ -> error("unexpected read") }
    private val entries = mutableListOf<HistoryEntry>()
    private var attempts = 0
    private var fail = false
    private var now = 123L
    private lateinit var history: PlaybackHistory
    private val port = object : HistoryPort {
        override fun record(scope: AccountScope, entry: HistoryEntry): Boolean {
            assertEquals(account, scope)
            attempts++
            if (fail) throw IOException()
            entries.add(entry)
            return true
        }

        override fun snapshot(scope: AccountScope): HistorySnapshot = error("unexpected read")
        override fun observe(scope: AccountScope, listener: (HistorySnapshot) -> Unit): AutoCloseable =
            error("unexpected observe")

        override fun clear(scope: AccountScope): Boolean {
            entries.clear()
            return true
        }
    }

    private val positions = object : PositionPort {
        override fun load(entryId: UUID): ResumePosition? = null
        override fun save(entryId: UUID, position: ResumePosition?) = true
    }

    private fun full(quality: Quality) = PreparedPlayback.Plain(Availability.Full(quality, null), bytes)

    private fun TestScope.create(
        source: PlaybackSourcePort = PlaybackSourcePort { _, tier -> full(tier) }
    ): PlaybackEngine {
        val io = StandardTestDispatcher(testScheduler)
        history = PlaybackHistory(account, port, io) {
            // 第二首故意命中旧元数据，必须改用自己的稳定标识。
            PlayerTrackInfo(first.trackId, first.mediaId, "第一首", "歌手", "专辑", "art-1")
        }
        queue.enqueueLast(first)
        return PlaybackEngine(queue, source, positions, player, this, io, io, history = history, now = { now })
    }

    @Test fun fullStartCapturesTimeAndMetadataEvenWhenShortSongEndsBeforeWrite() = runTest {
        val engine = create()
        engine.play()
        runCurrent()
        engine.ready(player.token)
        runCurrent()
        assertTrue(entries.isEmpty())
        engine.playing(player.token, true)
        now = 999L
        engine.ended(player.token)
        engine.close()
        runCurrent()
        val entry = entries.single()
        assertNotEquals(first.entryId, entry.entryId)
        assertEquals(HistoryEntry(1, "first", "第一首", 123, "歌手", "专辑", "art-1", entry.entryId), entry)
    }

    @Test fun previewRejectionAndFailedLoadDoNotRecord() = runTest {
        var attempt = 0
        val engine = create { _, _ ->
            when (++attempt) {
                1 -> PreparedPlayback.Preview(Availability.Preview(100, 300), bytes, 0)
                2 -> PreparedPlayback.Rejected(Refusal.REGION)
                else -> full(Quality.STANDARD)
            }
        }
        engine.play()
        runCurrent()
        engine.playing(player.token, true)
        assertEquals(Phase.Playing, engine.phase)
        engine.ended(player.token)
        engine.play()
        runCurrent()
        assertEquals(Phase.Error, engine.phase)
        engine.playing(player.token, true)
        engine.play()
        runCurrent()
        engine.failed(player.token, FailureKind.DECODE)
        engine.playing(player.token, true)
        runCurrent()
        assertEquals(0, attempts)
        engine.close()
    }

    @Test fun preparationBufferingPauseSeekAndOutputFlapsShareOneStart() = runTest {
        val gate = CompletableDeferred<Unit>()
        val engine = create { _, tier -> gate.await(); full(tier) }
        runCurrent()
        assertEquals(Phase.Preparing, engine.phase)
        gate.complete(Unit)
        runCurrent()
        val id = player.token
        assertEquals(Phase.Buffering, engine.phase)
        engine.playing(id, true) // 无播放意图
        engine.ready(id)
        runCurrent()
        assertTrue(entries.isEmpty())
        engine.play()
        engine.playing(id, true)
        engine.pause()
        engine.play()
        engine.playing(id, true)
        engine.seekTo(900)
        advanceUntilIdle()
        assertEquals(listOf(900L), player.seeks)
        repeat(3) {
            engine.playing(id, false)
            engine.buffering(id)
            engine.ready(id)
            engine.playing(id, true)
        }
        runCurrent()
        assertEquals(1, attempts)
        engine.close()
    }

    @Test fun repeatedPreparationWithoutOutputDoesNotConsumeTheFirstStart() = runTest {
        val engine = create { _, tier ->
            kotlinx.coroutines.delay(10)
            full(tier)
        }
        repeat(3) {
            engine.play()
            runCurrent()
            assertEquals(Phase.Preparing, engine.phase)
            advanceUntilIdle()
            assertEquals(Phase.Buffering, engine.phase)
            engine.stop()
            engine.playing(player.token, true)
        }
        assertEquals(0, attempts)
        engine.play()
        advanceUntilIdle()
        engine.playing(player.token, true)
        engine.buffering(player.token)
        engine.playing(player.token, true)
        runCurrent()
        assertEquals(1, attempts)
        engine.close()
    }

    @Test fun navigationAndRepeatOneRearmEvenForSameQueueIdAndIgnoreLateCallbacks() = runTest {
        val engine = create()
        queue.enqueueLast(second)
        engine.play()
        runCurrent()
        val old = player.token
        engine.playing(old, true)
        engine.next()
        runCurrent()
        engine.playing(old, true)
        runCurrent()
        assertEquals(1, attempts)
        engine.playing(player.token, true)
        engine.previous()
        runCurrent()
        engine.playing(player.token, true)
        queue.setRepeatMode(RepeatMode.ONE)
        engine.ended(player.token)
        runCurrent()
        engine.playing(player.token, true)
        runCurrent()
        assertEquals(listOf(1L, 2L, 1L, 1L), entries.map { it.trackId })
        assertEquals(4, entries.distinctBy { it.entryId }.size)
        assertEquals("second", entries[1].title)
        assertNull(entries[1].coverKey)
        engine.close()
    }

    @Test fun encryptedFullAndQualityRollbackDoNotDoubleCount() = runTest {
        val engine = create { _, tier ->
            if (tier == Quality.HQ) full(tier)
            else PreparedPlayback.Encrypted(Availability.Full(tier, null), bytes,
                object : BlockTransformer {
                    override fun transform(offset: Long, block: ByteArray) = Unit
                    override fun close() = Unit
                }, null)
        }
        engine.play()
        runCurrent()
        engine.ready(player.token)
        engine.playing(player.token, true)
        engine.switchQuality(Quality.HQ)
        runCurrent()
        assertEquals(1, attempts)
        engine.failed(player.token, FailureKind.NETWORK)
        engine.ready(player.token)
        engine.playing(player.token, true)
        engine.switchQuality(Quality.HQ)
        runCurrent()
        engine.ready(player.token)
        engine.playing(player.token, true)
        runCurrent()
        assertEquals(1, attempts)
        engine.close()
    }

    @Test fun clearDiscardsPendingWritesButAllowsLaterStarts() = runTest {
        val engine = create()
        queue.enqueueLast(second)
        engine.play()
        runCurrent()
        engine.playing(player.token, true)
        assertTrue(history.clear(account))
        runCurrent()
        assertEquals(0, attempts)
        engine.next()
        runCurrent()
        engine.playing(player.token, true)
        runCurrent()
        assertEquals(2L, entries.single().trackId)
        engine.close()
    }

    @Test fun throwingStoreDoesNotBreakPlaybackOrCancelNextWrite() = runTest {
        val engine = create()
        queue.enqueueLast(second)
        engine.play()
        runCurrent()
        fail = true
        engine.playing(player.token, true)
        assertEquals(0, attempts)
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(Phase.Playing, engine.phase)
        assertNull(engine.error)
        engine.playing(player.token, true)
        engine.next()
        runCurrent()
        fail = false
        engine.playing(player.token, true)
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(2L, entries.single().trackId)
        assertEquals(Phase.Playing, engine.phase)
        engine.close()
    }
}
