package my.elyms.music.playback.queue

import java.util.UUID
import java.util.concurrent.Executors
import my.elyms.music.domain.QueueItem
import my.elyms.music.domain.QueueSnapshot
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot
import org.junit.Assert.*
import org.junit.Test

class QueueEngineTest {
    private val songs = (1L..10L).map { QueueItem(it, "m$it") }

    @Test fun operationMatrix() {
        for (mode in RepeatMode.values()) for (shuffle in listOf(false, true)) {
            val queue = QueueEngine()
            val seen = mutableListOf<QueueSnapshot>()
            val subscription = queue.observe { seen.add(it) }
            with(queue) {
                assertNull(current())
                assertNull(moveNext(true))
                assertNull(movePrevious())
                songs.forEach { assertTrue(enqueueLast(it)) }
                setRepeatMode(mode)
                setShuffle(shuffle, 42)
                val initial = snapshot()
                val first = songs.first()
                val duplicate = QueueItem(first.trackId, first.mediaId)
                assertTrue(enqueueNext(duplicate))
                assertFalse(enqueueNext(duplicate))
                assertFalse(enqueueLast(first))
                assertEquals(first, current())
                assertEquals(duplicate, peekNext(false))
                val auto = if (mode == RepeatMode.ONE) first else duplicate
                assertEquals(auto, peekNext())
                assertEquals(first, current())
                assertEquals(auto, moveNext(true))
                if (mode == RepeatMode.ONE) assertEquals(duplicate, moveNext(false))
                assertEquals(first, movePrevious())
                assertNull(movePrevious())
                assertEquals(duplicate, moveNext(false))
                assertTrue(move(1, 10))
                assertEquals(duplicate, current())
                assertEquals(duplicate, snapshot().items.last())
                assertEquals(duplicate.entryId, snapshot().order[if (shuffle) 1 else 10])
                val saved = snapshot()
                assertTrue(move(10, 10))
                assertFalse(move(-1, 0))
                assertFalse(move(0, 11))
                assertEquals(saved, snapshot())
                clear()
                assertNull(current())
                assertTrue(restore(saved))
                assertEquals(saved, snapshot())
                assertEquals(duplicate, current())
                assertEquals(first, movePrevious())
                assertTrue(remove(duplicate.entryId))
                assertFalse(remove(duplicate.entryId))
                assertEquals(initial, snapshot())
                val order = initial.order
                for (id in order.drop(1)) assertEquals(id, moveNext(false)?.entryId)
                val tail = snapshot()
                assertEquals(if (mode == RepeatMode.ALL) first else null, moveNext(false))
                assertTrue(restore(tail))
                assertEquals(when (mode) {
                    RepeatMode.ALL -> first
                    RepeatMode.ONE -> current()
                    RepeatMode.OFF -> null
                }, moveNext(true))
                assertTrue(restore(tail))
                assertTrue(remove(order.last()))
                assertEquals(order[8], current()?.entryId)
                assertEquals(order[7], movePrevious()?.entryId)
                assertTrue(remove(order[7]))
                assertEquals(order[8], current()?.entryId)
                snapshot().order.forEach { assertTrue(remove(it)) }
                assertEquals(QueueSnapshot(repeatMode = mode, shuffle = shuffle, seed = 42), snapshot())
                assertNull(current())
                assertTrue(enqueueNext(first))
                assertEquals(first, current())
                assertTrue(remove(first.entryId))
                assertEquals(snapshot(), seen.last())
                subscription.close()
                val count = seen.size
                enqueueLast(first)
                assertEquals(count, seen.size)
            }
            assertEquals(QueueSnapshot(), seen.first())
            assertTrue(seen.all { it.isValid() })
        }
    }

    @Test fun deterministicPermutationAndRealHistoryAcrossReshuffle() {
        fun seeded() = QueueEngine().apply {
            songs.forEach { enqueueLast(it) }
            setShuffle(true, 123)
        }
        val queue = seeded()
        val shuffled = queue.snapshot()
        assertEquals(shuffled, seeded().snapshot())
        assertNotEquals(songs.map { it.entryId }, shuffled.order)
        val second = queue.moveNext(false)
        queue.moveNext(false)
        queue.setShuffle(true, 987)
        assertEquals(second, queue.movePrevious())
        queue.setShuffle(false, 987)
        assertEquals(songs.map { it.entryId }, queue.snapshot().order)
        assertEquals(songs.first(), queue.movePrevious())
    }

    @Test fun emptyQueueOperations() {
        with(QueueEngine()) {
            assertNull(peekNext(true))
            assertNull(peekNext(false))
            assertNull(moveNext(false))
            assertFalse(remove(UUID.randomUUID()))
            assertFalse(move(0, 0))
            setShuffle(true, 42)
            val empty = QueueSnapshot(shuffle = true, seed = 42)
            assertEquals(empty, snapshot())
            clear()
            assertEquals(empty, snapshot())
        }
    }

    @Test fun singleItemReplayDoesNotPublishOrPushHistory() {
        val song = songs.first()
        for (mode in RepeatMode.values()) with(QueueEngine()) {
            enqueueLast(song)
            setRepeatMode(mode)
            val initial = snapshot()
            val seen = mutableListOf<QueueSnapshot>()
            observe { seen.add(it) }
            assertTrue(move(0, 0))
            for (auto in listOf(false, true)) {
                val replay = mode == RepeatMode.ALL || (mode == RepeatMode.ONE && auto)
                val expected = if (replay) song else null
                assertEquals(expected, peekNext(auto))
                assertEquals(expected, moveNext(auto))
            }
            assertEquals(initial, snapshot())
            assertTrue(snapshot().history.isEmpty())
            assertEquals(listOf(initial), seen)
            setShuffle(true, 42)
            assertEquals(initial.copy(shuffle = true, seed = 42), snapshot())
        }
    }

    @Test fun historyKeepsOnlyLast1024Transitions() {
        val queue = QueueEngine()
        songs.forEach { queue.enqueueLast(it) }
        queue.setRepeatMode(RepeatMode.ALL)
        val departed = List(1025) { index -> songs[index % songs.size] }
        repeat(1024) { queue.moveNext(false) }
        assertEquals(departed.take(1024).map { it.entryId }, queue.snapshot().history)
        assertTrue(queue.snapshot().isValid())
        queue.moveNext(false)
        val full = departed.map { it.entryId }
        assertEquals(full.drop(1), queue.snapshot().history)
        assertFalse(queue.snapshot().copy(history = Snapshot(full)).isValid())
        for (song in departed.drop(1).asReversed()) assertEquals(song, queue.movePrevious())
        assertNull(queue.movePrevious())
    }

    @Test fun rejectsHistoryEndingAtCurrentEntry() {
        val queue = QueueEngine()
        queue.enqueueLast(songs[0])
        queue.enqueueLast(songs[1])
        val invalid = queue.snapshot().copy(history = Snapshot(listOf(songs[1].entryId, songs[0].entryId)))
        assertFalse(invalid.isValid())
        assertFalse(queue.restore(invalid))
        assertEquals(QueueSnapshot(), queue.snapshot())
    }

    @Test fun assertionErrorDoesNotStallNotifications() {
        val queue = QueueEngine()
        val faulty = mutableListOf<Int>()
        val seen = mutableListOf<Int>()
        val failure = AssertionError("boom")
        queue.observe {
            faulty.add(it.items.size)
            if (it.items.size == 1) throw failure
        }
        queue.observe { seen.add(it.items.size) }
        assertSame(failure, runCatching { queue.enqueueLast(songs[0]) }.exceptionOrNull())
        assertEquals(listOf(0, 1), seen)
        queue.enqueueLast(songs[1])
        val late = mutableListOf<Int>()
        queue.observe { late.add(it.items.size) }
        queue.clear()
        assertEquals(listOf(0, 1), faulty)
        assertEquals(listOf(0, 1, 2, 0), seen)
        assertEquals(listOf(2, 0), late)
    }

    @Test fun invalidRestoreResetsEverything() {
        val queue = QueueEngine()
        queue.enqueueLast(songs.first())
        queue.enqueueLast(songs[1])
        val good = queue.snapshot()
        for (bad in listOf(
            good.copy(version = 0), good.copy(currentEntryId = null),
            good.copy(history = Snapshot(listOf(UUID.randomUUID()))),
            good.copy(order = Snapshot(emptyList())),
            good.copy(items = Snapshot(listOf(songs.first(), songs.first()))),
            good.copy(order = Snapshot(good.order.reversed())),
            good.copy(shuffle = true, order = Snapshot(List(2) { songs.first().entryId })),
            QueueSnapshot(currentEntryId = songs.first().entryId),
            QueueSnapshot(history = Snapshot(listOf(songs.first().entryId)))
        )) {
            assertTrue(queue.restore(good))
            assertFalse(queue.restore(bad))
            assertEquals(QueueSnapshot(), queue.snapshot())
        }
    }

    @Test fun reentrantAndConcurrentChangesPublishInOrder() {
        val queue = QueueEngine()
        val sizes = mutableListOf<Int>()
        queue.observe { sizes.add(it.items.size) }
        queue.observe { if (it.items.size == 1) queue.enqueueLast(songs[1]) }
        queue.observe { if (it.items.isNotEmpty()) error("consumer failed") }
        queue.enqueueLast(songs.first())
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = songs.drop(2).map { item -> pool.submit<Boolean> { queue.enqueueLast(item) } }
            tasks.forEach { assertTrue(it.get()) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals((0..10).toList(), sizes)
        assertEquals(songs.toSet(), queue.snapshot().items.toSet())
    }
}
