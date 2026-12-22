package my.elyms.music.playback

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import my.elyms.music.domain.*
import my.elyms.music.playback.queue.QueueEngine
import my.elyms.music.sourceapi.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackEngineTest {
    private val first = QueueItem(7, "first")
    private val second = QueueItem(7, "second")
    private val bytes = MediaBytes { _, _ -> error("unexpected read") }
    private val full = PreparedPlayback.Plain(Availability.Full(Quality.STANDARD, null), bytes)
    private val preview = PreparedPlayback.Preview(Availability.Preview(20_000, 50_000), bytes, 0)
    private val queue = QueueEngine()
    private val saved = mutableMapOf<UUID, ResumePosition>()
    private val positions = object : PositionPort {
        override fun load(entryId: UUID) = saved[entryId]
        override fun save(entryId: UUID, position: ResumePosition?): Boolean {
            if (position == null) saved.remove(entryId) else saved[entryId] = position
            return true
        }
    }

    internal class Player : Output {
        override var positionMs = 0L
        override var durationMs: Long? = 80_000L
        lateinit var generation: ReadGeneration
        val token get() = generation.token
        var released = false
        var play = false
        var current: PreparedPlayback? = null
        var loads = 0
        val seeks = mutableListOf<Long>()

        override fun load(generation: ReadGeneration, item: QueueItem, prepared: PreparedPlayback, startMs: Long, play: Boolean) {
            this.generation = generation
            positionMs = startMs
            this.play = play
            current = prepared
            loads++
        }
        override fun playWhenReady(play: Boolean) { this.play = play }
        override fun seekTo(positionMs: Long) { seeks += positionMs }
        override fun clear() {
            if (current != null) assertTrue(generation.detached)
            current = null
        }
        override fun close() { released = true }
    }

    private val player = Player()
    private fun TestScope.create(
        action: PreviewAction = PreviewAction.STOP,
        port: PlaybackSourcePort = PlaybackSourcePort { _, _ -> full }
    ): PlaybackEngine {
        val io = StandardTestDispatcher(testScheduler)
        return PlaybackEngine(queue, port, positions, player, this, io, io, action, now = { 88L })
    }

    @Test fun transitionsManualNavigationAndPerEntryResume() = runTest {
        val gate = CompletableDeferred<Unit>()
        val engine = create { _, _ -> gate.await(); full }
        runCurrent()
        assertEquals(Phase.Idle, engine.phase)
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        engine.play()
        runCurrent()
        assertEquals(Phase.Preparing, engine.phase)
        gate.complete(Unit)
        runCurrent()
        val token = player.token
        assertEquals(Phase.Buffering, engine.phase)
        engine.ready(token)
        assertEquals(Phase.Ready, engine.phase)
        engine.playing(token, true)
        assertEquals(Phase.Playing, engine.phase)
        player.positionMs = 4_300
        engine.pause()
        runCurrent()
        assertEquals(Phase.Paused, engine.phase)
        assertEquals(ResumePosition(4_300, 88), saved[first.entryId])
        queue.setRepeatMode(RepeatMode.ONE)
        engine.next()
        runCurrent()
        assertEquals(second, queue.current())
        assertEquals(0L, player.positionMs)
        assertFalse(player.play)
        engine.ended(token)
        assertEquals(second, queue.current())
        engine.previous()
        runCurrent()
        assertEquals(4_300L, player.positionMs)
        assertEquals(first, queue.current())
        engine.close()
    }

    @Test fun repeatOneRestartsWithoutSnapshotAndOffEndsAtTail() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.setRepeatMode(RepeatMode.ONE)
        val engine = create()
        engine.play()
        runCurrent()
        player.positionMs = 7_900
        engine.checkpoint()
        engine.ended(player.token)
        runCurrent()
        assertEquals(2, player.loads)
        assertEquals(0L, player.positionMs)
        assertTrue(saved.isEmpty())
        queue.setRepeatMode(RepeatMode.OFF)
        engine.ended(player.token)
        runCurrent()
        assertEquals(second, queue.current())
        engine.ended(player.token)
        runCurrent()
        assertEquals(Phase.Ended, engine.phase)
        assertTrue(saved.isEmpty())
        engine.close()
    }

    @Test fun invalidationCancelsInflightPrepareAndForgetsRemovedEntry() = runTest {
        queue.enqueueLast(first)
        val different = QueueItem(8, "other")
        queue.enqueueLast(different)
        val engine = create { id, _ -> if (id == 7L) delay(10_000); full }
        runCurrent()
        queue.remove(first.entryId)
        runCurrent()
        assertSame(full, player.current)
        assertEquals(1, player.loads)
        engine.checkpoint()
        queue.clear()
        advanceUntilIdle()
        assertNull(player.current)
        assertTrue(saved.isEmpty())
        assertEquals(Phase.Idle, engine.phase)
        engine.close()
    }

    @Test fun previewStopsAtClipAndNeverLoopsOrCheckpoints() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        val engine = create { _, _ -> preview }
        engine.play()
        runCurrent()
        engine.seekTo(90_000)
        advanceUntilIdle()
        assertEquals(listOf(30_000L), player.seeks)
        engine.checkpoint()
        engine.ended(player.token)
        runCurrent()
        assertEquals(PreviewEnd(first.entryId, 50_000, false), engine.lastPreview)
        assertEquals(Phase.Ended, engine.phase)
        assertEquals(first, queue.current())
        assertTrue(saved.isEmpty())
        engine.close()
    }

    @Test fun previewCanAdvanceButRepeatOneDoesNotReplayIt() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        val engine = create(PreviewAction.ADVANCE) { _, _ -> preview }
        runCurrent()
        engine.ended(player.token)
        runCurrent()
        assertEquals(PreviewEnd(first.entryId, 50_000, true), engine.lastPreview)
        assertEquals(second, queue.current())
        queue.setRepeatMode(RepeatMode.ONE)
        engine.ended(player.token)
        runCurrent()
        assertEquals(Phase.Ended, engine.phase)
        assertEquals(2, player.loads)
        engine.close()
    }

    @Test fun latestSeekOnlyAndDiscardOnTrackChange() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        val engine = create()
        runCurrent()
        engine.seekTo(-1)
        engine.seekTo(120_000)
        advanceTimeBy(41)
        assertEquals(listOf(80_000L), player.seeks)
        engine.seekTo(5)
        engine.next()
        advanceUntilIdle()
        assertEquals(1, player.seeks.size)
        engine.close()
    }

    @Test fun targetLifecycleAndSyntheticFirstOutputTolerance() {
        val seek = Seek()
        val a = seek.request(-1, null)
        assertEquals(0L, a.positionMs)
        val b = seek.request(20, 10)
        assertNull(seek.consume(a))
        assertEquals(10L, seek.consume(b))
        assertNull(seek.consume(b))
        val c = seek.request(300, null)
        seek.cancel()
        assertNull(seek.consume(c))
        val random = java.util.Random(17)
        repeat(60) {
            val target = random.nextInt(300_000).toLong() + 300
            val delta = random.nextInt(401) - 200
            assertTrue(Seek.withinTolerance(target, target + delta))
        }
        assertEquals(200L, Seek.deviationMs(1_000, 800))
        assertTrue(Seek.withinTolerance(1_000, 1_200))
        assertFalse(Seek.withinTolerance(1_000, 799))
    }

    @Test fun switchSamplesLatestPositionAndRollsBackUntilReady() = runTest {
        queue.enqueueLast(first)
        val candidate = PreparedPlayback.Plain(Availability.Full(Quality.HQ, null), bytes)
        val gate = CompletableDeferred<Unit>()
        val engine = create { _, quality ->
            if (quality == Quality.HQ) { gate.await(); candidate } else full
        }
        engine.play()
        runCurrent()
        engine.ready(player.token)
        engine.playing(player.token, true)
        engine.switchQuality(Quality.HQ)
        runCurrent()
        assertSame(full, player.current)
        player.positionMs = 12_000
        gate.complete(Unit)
        runCurrent()
        assertSame(candidate, player.current)
        assertEquals(12_000L, player.positionMs)
        val bad = player.token
        engine.failed(bad, FailureKind.DECODE)
        assertSame(full, player.current)
        assertEquals(12_000L, player.positionMs)
        assertTrue(player.play)
        assertEquals(FailureKind.DECODE, engine.switchError)
        engine.ready(bad)
        assertEquals(Phase.Buffering, engine.phase)
        engine.ready(player.token)
        engine.switchQuality(Quality.HQ)
        runCurrent()
        engine.ready(player.token)
        advanceUntilIdle()
        assertSame(candidate, player.current)
        assertNull(engine.switchError)
        engine.failed(player.token, FailureKind.DECODE)
        assertEquals(Phase.Error, engine.phase)
        assertEquals(FailureKind.DECODE, engine.error)
        engine.close()
    }

    @Test fun switchTimeoutAndRejectionLeaveOldStreamRunning() = runTest {
        queue.enqueueLast(first)
        val engine = create { _, quality ->
            when (quality) {
                Quality.SQ -> PreparedPlayback.Rejected(Refusal.REGION)
                Quality.HQ -> { delay(9_000); full }
                else -> full
            }
        }
        engine.play()
        runCurrent()
        engine.ready(player.token)
        engine.switchQuality(Quality.SQ)
        runCurrent()
        assertEquals(FailureKind.REFUSED, engine.switchError)
        engine.switchQuality(Quality.HQ)
        advanceUntilIdle()
        assertEquals(FailureKind.NETWORK, engine.switchError)
        assertEquals(1, player.loads)
        assertSame(full, player.current)
        assertTrue(player.play)
        engine.close()
    }

    private fun encrypted(onRead: () -> Unit = {}): PreparedPlayback.Encrypted {
        val upstream = MediaBytes { _, _ ->
            object : ByteStream {
                override val length = 1L
                override fun read(target: ByteArray, start: Int, count: Int): Int {
                    target[start] = 1
                    onRead()
                    return 1
                }
                override fun close() = Unit
            }
        }
        return PreparedPlayback.Encrypted(Availability.Full(Quality.STANDARD, null), upstream,
            object : BlockTransformer {
                var closed = false
                override fun transform(offset: Long, block: ByteArray) { check(!closed) }
                override fun close() { closed = true }
            }, "b".repeat(64))
    }

    @Test fun stopBetweenUpstreamReadAndTransformPreservesHealthyCache() = runTest {
        queue.enqueueLast(first)
        val cache = TestCipherCache()
        val key = "v1:7:STANDARD:" + "b".repeat(64)
        cache.keys.add(key)
        lateinit var engine: PlaybackEngine
        val source = encrypted { engine.stop() }
        engine = create { _, _ -> source }
        engine.play()
        runCurrent()
        val old = player.generation
        val output = byteArrayOf(42)
        DecryptingDataSource(7, source, cache, old).open(0, null).use {
            assertThrows(StreamFailure::class.java) { it.read(output, 0, 1) }
        }
        engine.failed(old.token, FailureKind.DECRYPTION)
        assertEquals(Phase.Idle, engine.phase)
        assertNull(engine.error)
        assertArrayEquals(byteArrayOf(42), output)
        assertEquals(setOf(key), cache.keys)
        assertTrue(cache.removals.isEmpty())
        engine.close()
    }

    @Test fun lateCloseAfterNextDoesNotOverwriteSameKeyOrFailNewEntry() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        val cache = TestCipherCache()
        val engine = create { _, _ -> encrypted() }
        engine.play()
        runCurrent()
        fun open() = DecryptingDataSource(7, player.current as PreparedPlayback.Encrypted,
            cache, player.generation).open(0, null)
        val old = player.generation
        val pending = open()
        pending.read(ByteArray(1), 0, 1)
        engine.next()
        runCurrent()
        open().use { it.read(ByteArray(1), 0, 1) }
        pending.close()
        engine.failed(old.token, FailureKind.DECRYPTION)
        assertEquals(Phase.Buffering, engine.phase)
        assertNull(engine.error)
        assertEquals(listOf(player.token), cache.commits)
        assertTrue(cache.removals.isEmpty())
        assertEquals(setOf("v1:7:STANDARD:" + "b".repeat(64)), cache.keys)
        engine.close()
    }

    @Test fun rollbackReusesSessionWithFreshGeneration() = runTest {
        queue.enqueueLast(first)
        val original = encrypted()
        val candidate = PreparedPlayback.Plain(Availability.Full(Quality.HQ, null), bytes)
        val engine = create { _, tier -> if (tier == Quality.HQ) candidate else original }
        engine.play()
        runCurrent()
        val old = player.generation
        engine.ready(old.token)
        engine.switchQuality(Quality.HQ)
        runCurrent()
        val attempt = player.generation
        assertTrue(old.detached)
        engine.failed(attempt.token, FailureKind.DECODE)
        assertTrue(attempt.detached)
        assertSame(original, player.current)
        assertTrue(player.generation.readable)
        assertNotSame(old, player.generation)
        engine.close()
    }

    @Test fun stopClosesSessionAndPlayReauthorizesAtSavedPosition() = runTest {
        queue.enqueueLast(first)
        var closed = 0
        var prepared = 0
        val engine = create { _, _ ->
            prepared++
            PreparedPlayback.Encrypted(Availability.Full(Quality.STANDARD, null), bytes,
                object : BlockTransformer {
                    override fun transform(offset: Long, block: ByteArray) = Unit
                    override fun close() {
                        assertNull(player.current)
                        assertEquals(prepared == 2, player.released)
                        closed++
                    }
                }, null)
        }
        engine.play()
        runCurrent()
        player.positionMs = 891
        engine.stop()
        assertEquals(1, closed)
        assertEquals(Phase.Idle, engine.phase)
        engine.play()
        runCurrent()
        assertEquals(2, prepared)
        assertEquals(891L, player.positionMs)
        engine.close()
        assertEquals(2, closed)
    }

    @Test fun cancelledQualityRequestCannotFailNewEntry() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        val engine = create { _, quality ->
            if (quality == Quality.HQ) {
                try { delay(20_000) } finally { throw StreamFailure(FailureKind.NETWORK) }
            }
            full
        }
        engine.play()
        runCurrent()
        val old = player.token
        engine.ready(old)
        engine.switchQuality(Quality.HQ)
        runCurrent()
        engine.next()
        advanceUntilIdle()
        engine.interrupted(old)
        assertEquals(second, queue.current())
        assertNull(engine.switchError)
        assertNull(engine.error)
        assertTrue(player.play)
        engine.close()
    }

    @Test fun stalledCandidateRollsBackAndKeepsPauseIntent() = runTest {
        queue.enqueueLast(first)
        val high = PreparedPlayback.Plain(Availability.Full(Quality.HQ, null), bytes)
        val engine = create { _, quality -> if (quality == Quality.HQ) high else full }
        engine.play()
        runCurrent()
        engine.ready(player.token)
        player.positionMs = 1234
        engine.switchQuality(Quality.HQ)
        runCurrent()
        assertSame(high, player.current)
        engine.pause()
        advanceUntilIdle()
        assertSame(full, player.current)
        assertFalse(player.play)
        assertEquals(1234L, player.positionMs)
        assertEquals(FailureKind.NETWORK, engine.switchError)
        engine.close()
    }

    @Test fun failuresAreClassifiedAndNeverAutoSkip() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        for (kind in FailureKind.entries) {
            val engine = create { _, _ ->
                when (kind) {
                    FailureKind.NETWORK -> PreparedPlayback.Rejected(Refusal.NETWORK)
                    FailureKind.REFUSED -> PreparedPlayback.Rejected(Refusal.PAYMENT)
                    FailureKind.UNKNOWN -> error("synthetic")
                    else -> throw StreamFailure(kind)
                }
            }
            runCurrent()
            assertEquals(Phase.Error, engine.phase)
            assertEquals(kind, engine.error)
            assertEquals(first, queue.current())
            engine.close()
        }
    }
}
