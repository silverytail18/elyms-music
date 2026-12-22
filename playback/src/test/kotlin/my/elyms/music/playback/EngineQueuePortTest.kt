package my.elyms.music.playback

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
class EngineQueuePortTest {
    private val queue = QueueEngine()
    private val first = QueueItem(1, "one")
    private val second = QueueItem(2, "two")
    private val third = QueueItem(3, "three")
    private val bytes = MediaBytes { _, _ -> error("unexpected read") }
    private val grant = Availability.Full(Quality.HQ, null)
    private val saved = mutableMapOf<UUID, ResumePosition>()
    private val positions = object : PositionPort {
        override fun load(entryId: UUID) = saved[entryId]
        override fun save(entryId: UUID, position: ResumePosition?): Boolean {
            if (position == null) saved.remove(entryId) else saved[entryId] = position
            return true
        }
    }

    private data class Load(val item: QueueItem, val startMs: Long, val play: Boolean)

    private val player = PlaybackEngineTest.Player()
    private val loads = mutableListOf<Load>()
    private val output = object : Output by player {
        override fun load(
            generation: ReadGeneration, item: QueueItem, prepared: PreparedPlayback, startMs: Long, play: Boolean
        ) {
            player.load(generation, item, prepared, startMs, play)
            loads += Load(item, startMs, play)
        }
    }
    private lateinit var engine: PlaybackEngine

    private fun TestScope.create(
        backing: PlaybackQueue = queue,
        info: (QueueItem) -> PlayerTrackInfo? = { null },
        source: PlaybackSourcePort = PlaybackSourcePort { _, _ -> PreparedPlayback.Plain(grant, bytes) }
    ): QueuePort {
        val io = StandardTestDispatcher(testScheduler)
        engine = PlaybackEngine(backing, source, positions, output, this, io, io, preferred = Quality.HQ)
        return EngineQueuePort(engine, backing, info)
    }

    @Test fun jumpLoadsExactDuplicateWithIntentAndResumeAndOnlyOneHistoryStep() = runTest {
        val duplicate = QueueItem(first.trackId, first.mediaId)
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.enqueueLast(duplicate)
        val port = create()
        saved[duplicate.entryId] = ResumePosition(840, 1)
        engine.play()
        runCurrent()
        engine.playing(player.token, true)
        player.positionMs = 410
        assertTrue(port.jumpTo(duplicate.entryId))
        assertEquals(duplicate.entryId, port.snapshot().single { it.isCurrent }.entryId)
        assertEquals(listOf(first.entryId), queue.snapshot().history)
        runCurrent()
        assertEquals(listOf(Load(first, 0, true), Load(duplicate, 840, true)), loads)
        assertEquals(410L, saved[first.entryId]?.positionMs)
        engine.previous()
        runCurrent()
        assertEquals(Load(first, 410, true), loads.last())
        engine.close()
    }

    @Test fun emptyMissingAndAlreadySelectedDoNotChangeQueueOrOutput() = runTest {
        val port = create()
        assertFalse(port.jumpTo(first.entryId))
        assertFalse(port.remove(first.entryId))
        assertFalse(port.move(0, 0))
        runCurrent()
        assertTrue(loads.isEmpty())
        queue.enqueueLast(first)
        runCurrent()
        val before = queue.snapshot()
        val generation = player.generation
        assertFalse(port.jumpTo(second.entryId))
        assertFalse(port.remove(second.entryId))
        assertTrue(port.jumpTo(first.entryId))
        runCurrent()
        assertEquals(before, queue.snapshot())
        assertSame(generation, player.generation)
        assertFalse(generation.detached)
        assertEquals(1, loads.size)
        engine.close()
    }

    @Test fun pausedJumpKeepsPreferredQualityAndPreviewGuard() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        val window = Availability.Preview(10_000, 30_000)
        saved[second.entryId] = ResumePosition(9_000, 1)
        val requested = mutableListOf<Quality>()
        val port = create { id, quality ->
            requested += quality
            if (id == second.trackId) PreparedPlayback.Preview(window, bytes, 0)
            else PreparedPlayback.Plain(grant, bytes)
        }
        engine.play()
        runCurrent()
        engine.pause()
        assertTrue(port.jumpTo(second.entryId))
        runCurrent()
        assertEquals(listOf(Quality.HQ, Quality.HQ), requested)
        assertEquals(Load(second, 0, false), loads.last())
        engine.ready(player.token)
        assertEquals(Phase.Paused, engine.phase)
        assertEquals(window, port.snapshot().last().availability)
        engine.seekTo(90_000)
        advanceTimeBy(41)
        assertEquals(listOf(20_000L), player.seeks)
        engine.close()
    }

    @Test fun moveEditsFinalIndicesAndShuffleRetainsPlayOrderWithoutReload() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.enqueueLast(third)
        val port = create()
        runCurrent()
        assertFalse(port.move(-1, 1))
        assertFalse(port.move(0, 3))
        assertTrue(port.move(1, 1))
        assertTrue(port.move(0, 2))
        val edited = listOf(second.entryId, third.entryId, first.entryId)
        assertEquals(edited, port.snapshot().map { it.entryId })
        assertEquals(edited, queue.snapshot().order)
        queue.setShuffle(true, 12)
        val order = queue.snapshot().order
        assertTrue(port.move(1, 0))
        assertEquals(listOf(third.entryId, second.entryId, first.entryId), port.snapshot().map { it.entryId })
        assertEquals(first.entryId, port.snapshot().single { it.isCurrent }.entryId)
        assertEquals(order, queue.snapshot().order)
        assertTrue(port.remove(second.entryId))
        runCurrent()
        assertEquals(listOf(Load(first, 0, false)), loads)
        engine.close()
    }

    @Test fun removeFollowsShuffledSuccessorThenTailPredecessorEvenWithRepeatAll() = runTest {
        val fourth = QueueItem(4, "four")
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.enqueueLast(third)
        queue.enqueueLast(fourth)
        queue.setRepeatMode(RepeatMode.ALL)
        val order = Snapshot(listOf(first.entryId, third.entryId, fourth.entryId, second.entryId))
        assertTrue(queue.restore(queue.snapshot().copy(shuffle = true, order = order)))
        val port = create()
        engine.play()
        runCurrent()
        engine.pause()
        runCurrent()
        assertTrue(first.entryId in saved)
        engine.play()
        assertTrue(port.remove(first.entryId))
        runCurrent()
        assertFalse(first.entryId in saved)
        assertEquals(Load(third, 0, true), loads.last())
        assertTrue(port.jumpTo(second.entryId))
        runCurrent()
        engine.pause()
        assertTrue(port.remove(second.entryId))
        runCurrent()
        assertEquals(Load(fourth, 0, false), loads.last())
        assertEquals(listOf(first, third, second, fourth), loads.map { it.item })
        engine.close()
    }

    @Test fun removingLastEntryClearsOutputAndIntentBeforeAnotherEnqueue() = runTest {
        queue.enqueueLast(third)
        queue.setRepeatMode(RepeatMode.ALL)
        queue.setShuffle(true, 91)
        val port = create()
        engine.play()
        runCurrent()
        assertTrue(port.remove(third.entryId))
        assertTrue(port.snapshot().isEmpty())
        assertEquals(Phase.Idle, engine.phase)
        assertNull(player.current)
        assertTrue(player.generation.detached)
        assertTrue(queue.snapshot().shuffle)
        assertEquals(RepeatMode.ALL, queue.snapshot().repeatMode)
        queue.enqueueLast(first)
        runCurrent()
        assertEquals(listOf(Load(third, 0, true), Load(first, 0, false)), loads)
        engine.close()
    }

    @Test fun rapidJumpCancelsPendingSourceAndKeepsLatestPause() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.enqueueLast(third)
        val gate = CompletableDeferred<Unit>()
        val port = create { id, _ ->
            if (id == second.trackId) gate.await()
            PreparedPlayback.Plain(grant, bytes)
        }
        engine.play()
        runCurrent()
        val staleToken = player.token
        assertTrue(port.jumpTo(second.entryId))
        runCurrent()
        assertEquals(Phase.Preparing, engine.phase)
        engine.pause()
        assertTrue(port.jumpTo(third.entryId))
        gate.complete(Unit)
        runCurrent()
        engine.failed(staleToken, FailureKind.NETWORK)
        assertEquals(listOf(Load(first, 0, true), Load(third, 0, false)), loads)
        assertEquals(grant, port.snapshot().last().availability)
        assertNull(port.snapshot().last().error)
        engine.close()
    }

    @Test fun rejectedJumpAndFailedSuccessorKeepCommittedSelection() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.enqueueLast(third)
        val port = create { id, _ ->
            when (id) {
                second.trackId -> PreparedPlayback.Rejected(Refusal.REGION)
                third.trackId -> throw StreamFailure(FailureKind.NETWORK)
                else -> PreparedPlayback.Plain(grant, bytes)
            }
        }
        engine.play()
        runCurrent()
        assertTrue(port.jumpTo(second.entryId))
        runCurrent()
        val rejected = port.snapshot().single { it.isCurrent }
        assertEquals(second.entryId, rejected.entryId)
        assertEquals(Availability.Blocked(Refusal.REGION), rejected.availability)
        assertEquals(PlayerError.REFUSED, rejected.error)
        assertEquals(listOf(first.entryId), queue.snapshot().history)
        assertNull(player.current)
        assertTrue(port.remove(second.entryId))
        runCurrent()
        assertEquals(listOf(first.entryId, third.entryId), port.snapshot().map { it.entryId })
        assertEquals(third.entryId, queue.current()?.entryId)
        assertEquals(PlayerError.NETWORK, port.snapshot().last().error)
        assertEquals(Phase.Error, engine.phase)
        assertEquals(listOf(first), loads.map { it.item })
        engine.close()
    }

    @Test fun observeDeduplicatesAndFollowsAsyncAvailabilityUntilClosed() = runTest {
        val gate = CompletableDeferred<Unit>()
        val port = create { _, _ -> gate.await(); PreparedPlayback.Plain(grant, bytes) }
        val frames = mutableListOf<Snapshot<QueueEntryView>>()
        val subscription = port.observe { frames += it }
        assertTrue(frames.single().isEmpty())
        queue.enqueueLast(first)
        runCurrent()
        assertEquals(2, frames.size)
        assertEquals(Availability.Blocked(Refusal.UNCONFIRMED), frames.last().single().availability)
        queue.setRepeatMode(RepeatMode.ONE)
        queue.setShuffle(true, 9)
        gate.complete(Unit)
        advanceTimeBy(201)
        assertEquals(3, frames.size)
        assertEquals(grant, frames.last().single().availability)
        engine.ready(player.token)
        player.positionMs = 420
        advanceTimeBy(401)
        assertEquals(3, frames.size)
        engine.failed(player.token, FailureKind.DECODE)
        advanceTimeBy(201)
        assertEquals(PlayerError.DECODE, frames.last().single().error)
        assertEquals(4, frames.size)
        queue.enqueueLast(second)
        subscription.close()
        queue.clear()
        advanceTimeBy(401)
        assertEquals(4, frames.size)
        engine.close()
    }

    @Test fun metadataIsCheckedAndOldErrorNeverLeaksAcrossEntries() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.enqueueLast(third)
        val info = PlayerTrackInfo(first.trackId, first.mediaId, "第一首", coverKey = "cover_1")
        val port = create(info = {
            when (it) {
                first -> info
                second -> info.copy(trackId = second.trackId)
                else -> error("missing")
            }
        })
        runCurrent()
        engine.failed(player.token, FailureKind.DECODE)
        assertEquals(listOf(info, null, null), port.snapshot().map { it.trackInfo })
        queue.remove(first.entryId)
        val next = port.snapshot().single { it.isCurrent }
        assertEquals(second.entryId, next.entryId)
        assertNull(next.error)
        assertEquals(Availability.Blocked(Refusal.UNCONFIRMED), next.availability)
        engine.close()
    }

    @Test fun serialPlaybackQueueAdapterPreservesOrderSeedAndBoundedHistory() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        queue.setShuffle(true, 91)
        val history = Snapshot(List(QueueSnapshot.HISTORY_LIMIT) { second.entryId })
        assertTrue(queue.restore(queue.snapshot().copy(history = history)))
        val before = queue.snapshot()
        val port = create(backing = object : PlaybackQueue by queue {})
        runCurrent()
        assertFalse(port.jumpTo(third.entryId))
        assertTrue(port.jumpTo(second.entryId))
        runCurrent()
        val expected = before.copy(
            currentEntryId = second.entryId, history = Snapshot(history.drop(1) + first.entryId)
        )
        assertEquals(expected, queue.snapshot())
        assertEquals(listOf(first, second), loads.map { it.item })
        engine.close()
    }
}
