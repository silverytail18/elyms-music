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

    @Test fun invalidRestoreResetsEverything() {
        val queue = QueueEngine()
        queue.enqueueLast(songs.first())
        val good = queue.snapshot()
        for (bad in listOf(
            good.copy(version = 0), good.copy(currentEntryId = null),
            good.copy(history = Snapshot(listOf(UUID.randomUUID()))),
            good.copy(order = Snapshot(emptyList())),
            good.copy(items = Snapshot(listOf(songs.first(), songs.first())))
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
