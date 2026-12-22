package my.elyms.music.playback

import androidx.media3.common.Player as MediaPlayer
import java.lang.reflect.Proxy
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

    // 只允许读取播放器状态，任何直达底层的控制调用都应当使测试失败。
    private fun controls(engine: PlaybackEngine, supported: Set<Int> = emptySet()): MediaPlayer {
        val type = MediaPlayer::class.java
        val delegate = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "getCurrentPosition" -> player.positionMs
                "getCurrentMediaItemIndex" -> 0
                "getSeekBackIncrement" -> 3_500L
                "getSeekForwardIncrement" -> 8_250L
                "isCommandAvailable" -> args!![0] as Int in supported
                else -> error("unexpected player call: ${method.name}")
            }
        } as MediaPlayer
        return SessionPlayer(delegate, engine)
    }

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

    @Test fun sessionRelativeSeeksUsePlayerStepsAndEngineCoalescing() = runTest {
        queue.enqueueLast(first)
        val engine = create()
        runCurrent()
        val controls = controls(engine)
        player.positionMs = 10_000
        controls.seekBack()
        advanceTimeBy(39)
        assertTrue(player.seeks.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf(6_500L), player.seeks)
        player.positionMs = 12_000
        controls.seekBack()
        controls.seekForward()
        advanceUntilIdle()
        assertEquals(listOf(6_500L, 20_250L), player.seeks)
        engine.close()
    }

    @Test fun sessionSeekBoundsAndDefaultPositionUseCurrentPreviewWindow() = runTest {
        queue.enqueueLast(first)
        val engine = create { _, _ -> preview }
        runCurrent()
        val controls = controls(engine)
        player.positionMs = 1_000
        controls.seekBack()
        advanceUntilIdle()
        player.positionMs = 28_000
        controls.seekForward()
        advanceUntilIdle()
        controls.seekToDefaultPosition()
        advanceUntilIdle()
        controls.seekToDefaultPosition(0)
        advanceUntilIdle()
        controls.seekToDefaultPosition(1)
        advanceUntilIdle()
        assertEquals(listOf(0L, 30_000L, 0L, 0L), player.seeks)
        engine.close()
    }

    @Test fun sessionSeekUpdatesSwitchCheckpointAndRollbackPosition() = runTest {
        queue.enqueueLast(first)
        val candidate = PreparedPlayback.Plain(Availability.Full(Quality.HQ, null), bytes)
        val engine = create { _, tier -> if (tier == Quality.HQ) candidate else full }
        engine.play()
        runCurrent()
        engine.ready(player.token)
        player.positionMs = 10_000
        engine.switchQuality(Quality.HQ)
        runCurrent()
        controls(engine).seekForward()
        advanceTimeBy(41)
        engine.checkpoint()
        runCurrent()
        assertEquals(ResumePosition(18_250, 88), saved[first.entryId])
        engine.failed(player.token, FailureKind.NETWORK)
        assertSame(full, player.current)
        assertEquals(18_250L, player.positionMs)
        engine.close()
    }

    @Test fun sessionPrepareDoesNotLoadOrReachPlayer() = runTest {
        val engine = create()
        controls(engine).prepare()
        advanceUntilIdle()
        assertEquals(Phase.Idle, engine.phase)
        assertEquals(0, player.loads)
        engine.close()
    }

    @Test fun sessionCommandSetAndIndividualQueriesAgreeForSeekableAndIdlePlayers() = runTest {
        val engine = create()
        val hidden = setOf(MediaPlayer.COMMAND_PREPARE, MediaPlayer.COMMAND_SEEK_TO_MEDIA_ITEM,
            MediaPlayer.COMMAND_SET_MEDIA_ITEM, MediaPlayer.COMMAND_CHANGE_MEDIA_ITEMS,
            MediaPlayer.COMMAND_SET_REPEAT_MODE, MediaPlayer.COMMAND_SET_SHUFFLE_MODE)
        val navigation = setOf(MediaPlayer.COMMAND_SEEK_TO_NEXT, MediaPlayer.COMMAND_SEEK_TO_PREVIOUS)
        val seek = setOf(MediaPlayer.COMMAND_SEEK_BACK, MediaPlayer.COMMAND_SEEK_FORWARD,
            MediaPlayer.COMMAND_SEEK_TO_DEFAULT_POSITION, MediaPlayer.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        for (enabled in listOf(emptySet(), seek)) {
            val supported = hidden + enabled + MediaPlayer.COMMAND_PLAY_PAUSE
            val controls = controls(engine, supported)
            // 和 getAvailableCommands 共用集合变换，不在本地 JVM 创建 Android SparseBooleanArray。
            val advertised = supported.toMutableSet()
            SessionCommands.adjust({ advertised.remove(it) }, { advertised.add(it) })
            assertEquals(navigation + enabled + MediaPlayer.COMMAND_PLAY_PAUSE, advertised)
            for (command in supported + navigation + seek) {
                assertEquals(command in advertised, controls.isCommandAvailable(command))
            }
        }
        engine.close()
    }

    @Test fun sessionCommandEventsAreFilteredAndListenersDetachIndependently() = runTest {
        val engine = create()
        val listeners = mutableListOf<MediaPlayer.Listener>()
        var commands = MediaPlayer.Commands.Builder()
            .add(MediaPlayer.COMMAND_PREPARE)
            .add(MediaPlayer.COMMAND_SEEK_TO_MEDIA_ITEM)
            .add(MediaPlayer.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            .build()
        val type = MediaPlayer::class.java
        val delegate = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "addListener" -> listeners.add(args!![0] as MediaPlayer.Listener)
                "removeListener" -> listeners.remove(args!![0] as MediaPlayer.Listener)
                "getAvailableCommands" -> commands
                else -> error("unexpected player call: ${method.name}")
            }
        } as MediaPlayer
        val session = SessionPlayer(delegate, engine)
        class Recorder : MediaPlayer.Listener {
            val changes = mutableListOf<MediaPlayer.Commands>()
            val states = mutableListOf<Int>()
            override fun onAvailableCommandsChanged(availableCommands: MediaPlayer.Commands) {
                changes += availableCommands
            }
            override fun onPlaybackStateChanged(playbackState: Int) { states += playbackState }
        }
        val a = Recorder()
        val b = Recorder()
        session.addListener(a)
        session.addListener(a)
        session.addListener(b)
        assertEquals(2, listeners.size)
        listeners.forEach {
            it.onAvailableCommandsChanged(commands)
            it.onPlaybackStateChanged(MediaPlayer.STATE_READY)
        }
        for (recorder in listOf(a, b)) {
            val received = recorder.changes.single()
            assertFalse(received.contains(MediaPlayer.COMMAND_PREPARE))
            assertFalse(received.contains(MediaPlayer.COMMAND_SEEK_TO_MEDIA_ITEM))
            assertTrue(received.contains(MediaPlayer.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
            assertTrue(received.contains(MediaPlayer.COMMAND_SEEK_TO_NEXT))
            assertTrue(received.contains(MediaPlayer.COMMAND_SEEK_TO_PREVIOUS))
            assertEquals(session.availableCommands, received)
            assertEquals(listOf(MediaPlayer.STATE_READY), recorder.states)
        }

        session.removeListener(a)
        session.removeListener(a)
        commands = MediaPlayer.Commands.EMPTY
        listeners.single().onAvailableCommandsChanged(commands)
        assertEquals(1, a.changes.size)
        assertEquals(2, b.changes.size)
        assertEquals(session.availableCommands, b.changes.last())
        assertFalse(b.changes.last().contains(MediaPlayer.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        session.removeListener(b)
        assertTrue(listeners.isEmpty())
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
