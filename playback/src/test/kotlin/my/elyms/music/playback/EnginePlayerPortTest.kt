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
class EnginePlayerPortTest {
    private val queue = QueueEngine()
    private val first = QueueItem(1, "one")
    private val second = QueueItem(2, "two")
    private val output = PlaybackEngineTest.Player()
    private val bytes = MediaBytes { _, _ -> error("unexpected read") }
    private val full = PreparedPlayback.Plain(Availability.Full(Quality.HQ, null), bytes)
    private val positions = object : PositionPort {
        override fun load(entryId: UUID): ResumePosition? = null
        override fun save(entryId: UUID, position: ResumePosition?) = true
    }
    private lateinit var engine: PlaybackEngine

    private fun TestScope.create(source: PlaybackSourcePort = PlaybackSourcePort { _, _ -> full }): PlayerPort {
        val io = StandardTestDispatcher(testScheduler)
        engine = PlaybackEngine(queue, source, positions, output, this, io, io)
        return EnginePlayerPort(engine, queue, this) {
            if (it == first) PlayerTrackInfo(it.trackId, it.mediaId, "第一首", coverKey = "art_1") else null
        }
    }

    @Test fun commandsReachOutputAndQueue() = runTest {
        queue.enqueueLast(first)
        queue.enqueueLast(second)
        val port = create()
        port.play()
        runCurrent()
        assertTrue(output.play)
        assertEquals(1, output.loads)
        port.pause()
        assertFalse(output.play)
        assertEquals(PlayerPhase.Paused, port.snapshot().phase)
        port.play()
        assertTrue(output.play)
        port.seekTo(90_000)
        advanceTimeBy(41)
        assertEquals(listOf(80_000L), output.seeks)
        port.setRepeatMode(RepeatMode.ONE)
        port.setShuffle(true)
        val shuffled = queue.snapshot()
        port.setShuffle(true)
        assertEquals(shuffled, queue.snapshot())
        assertTrue(port.snapshot().shuffle)
        assertEquals(RepeatMode.ONE, port.snapshot().repeatMode)
        port.next()
        runCurrent()
        assertEquals(second.entryId, port.snapshot().entryId)
        assertNull(port.snapshot().trackInfo)
        assertEquals(2, output.loads)
        port.previous()
        runCurrent()
        assertEquals(first.entryId, port.snapshot().entryId)
        assertEquals(3, output.loads)
        port.setShuffle(false)
        assertFalse(queue.snapshot().shuffle)
        engine.close()
    }

    @Test fun observesRealSamplesOnlyUntilClosed() = runTest {
        val gate = CompletableDeferred<Unit>()
        val port = create { _, _ -> gate.await(); full }
        val frames = mutableListOf<PlayerSnapshot>()
        val subscription = port.observe { frames += it }
        assertEquals(listOf(PlayerSnapshot()), frames)
        runCurrent()
        queue.enqueueLast(first)
        port.play()
        runCurrent()
        assertEquals(PlayerPhase.Preparing, frames.last().phase)
        assertEquals("art_1", frames.last().trackInfo?.coverKey)
        gate.complete(Unit)
        runCurrent()
        assertEquals(PlayerPhase.Buffering, port.snapshot().phase)
        engine.ready(output.token)
        assertEquals(PlayerPhase.Ready, port.snapshot().phase)
        engine.playing(output.token, true)
        output.positionMs = 321
        advanceTimeBy(199)
        assertEquals(2, frames.size)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(frames.last().isPlaying)
        assertEquals(321L, frames.last().positionMs)
        assertEquals(Quality.HQ, frames.last().quality)
        queue.enqueueLast(second)
        advanceTimeBy(601)
        assertEquals(3, frames.size)
        output.positionMs = 751
        advanceTimeBy(200)
        assertEquals(751L, frames.last().positionMs)
        queue.remove(first.entryId)
        assertEquals(PlayerPhase.Preparing, port.snapshot().phase)
        assertEquals(0L, port.snapshot().positionMs)
        assertNull(port.snapshot().durationMs)
        subscription.close()
        queue.clear()
        advanceTimeBy(600)
        assertEquals(4, frames.size)
        assertEquals(PlayerSnapshot(), port.snapshot())
        engine.close()
    }

    @Test fun previewUsesClipTimeAndOfficialWindow() = runTest {
        val window = Availability.Preview(20_000, 50_000)
        queue.enqueueLast(first)
        val port = create { _, _ -> PreparedPlayback.Preview(window, bytes, 0) }
        runCurrent()
        output.positionMs = 345
        val sample = port.snapshot()
        assertEquals(window, sample.availability)
        assertEquals(30_000L, sample.durationMs)
        assertEquals(345L, sample.positionMs)
        assertNull(sample.quality)
        port.seekTo(50_000)
        advanceTimeBy(41)
        assertEquals(listOf(30_000L), output.seeks)
        engine.ended(output.token)
        assertEquals(PlayerPhase.Ended, port.snapshot().phase)
        engine.close()
    }

    @Test fun errorsAreClassifiedAndClearedOnReplay() = runTest {
        queue.enqueueLast(first)
        output.durationMs = null
        val port = create()
        for ((kind, expected) in listOf(
            FailureKind.NETWORK to PlayerError.NETWORK,
            FailureKind.REFUSED to PlayerError.REFUSED,
            FailureKind.DECRYPTION to PlayerError.DECRYPTION,
            FailureKind.DECODE to PlayerError.DECODE,
            FailureKind.UNKNOWN to PlayerError.UNKNOWN
        )) {
            port.play()
            runCurrent()
            assertNull(port.snapshot().error)
            assertNull(port.snapshot().durationMs)
            engine.failed(output.token, kind)
            assertEquals(PlayerPhase.Error, port.snapshot().phase)
            assertEquals(expected, port.snapshot().error)
            assertEquals(kind == FailureKind.NETWORK, expected.retryable)
        }
        engine.close()
    }

    @Test fun refusalKeepsReason() = runTest {
        queue.enqueueLast(first)
        val port = create { _, _ -> PreparedPlayback.Rejected(Refusal.REGION) }
        runCurrent()
        assertEquals(Availability.Blocked(Refusal.REGION), port.snapshot().availability)
        assertEquals(PlayerError.REFUSED, port.snapshot().error)
        engine.close()
    }

    @Test(expected = IllegalArgumentException::class)
    fun coverRejectsAddress() {
        PlayerTrackInfo(1, "one", "第一首", coverKey = "https://example.invalid/art")
    }
}
