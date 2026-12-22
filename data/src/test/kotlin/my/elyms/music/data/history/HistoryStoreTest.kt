package my.elyms.music.data.history

import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = AccountScope("local/one", 1)
    private val first = HistoryEntry(7, "song", "曲名", 100, "歌手", "专辑", "art_1")
    private val second = HistoryEntry(8, "other", "另一首", 200)
    private val replay = HistoryEntry(7, "new_media", "新曲名", 200, album = "")

    @Test fun roundTripPreservesDetailAndGroupsByTrackWithNewestMetadata() {
        val store = HistoryStore(temp.root, scope)
        assertEquals(HistorySnapshot(scope), store.snapshot(scope))
        for (entry in listOf(second, first, replay, first)) assertTrue(store.record(scope, entry))
        val frame = HistoryStore(temp.root, scope).snapshot(scope)
        assertEquals(listOf(replay, second, first), frame.entries)
        assertEquals(listOf(HistoryTrack(replay, 2), HistoryTrack(second, 1)), frame.byTrack)
        assertEquals(200L, frame.byTrack.first().lastPlayedAtMs)
        assertEquals(1, temp.root.listFiles()!!.size)
        assertFalse(temp.root.listFiles()!!.single().name.contains("local"))
    }

    @Test fun capacityDropsOldestTimeAndCountsOnlyRetainedRows() {
        val store = HistoryStore(temp.root, scope, limit = 2)
        for (entry in listOf(first, second, replay)) assertTrue(store.record(scope, entry))
        val frame = HistoryStore(temp.root, scope, limit = 2).snapshot(scope)
        assertEquals(listOf(replay, second), frame.entries)
        assertEquals(listOf(1, 1), frame.byTrack.map { it.count })
    }

    @Test fun badChecksumTruncationAndUnknownVersionRecoverOnNextRecord() {
        val store = HistoryStore(temp.root, scope)
        assertTrue(store.record(scope, first))
        val file = temp.root.listFiles()!!.single()
        val original = file.readBytes()
        val flipped = original.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        val changed = original.clone().apply { this[7] = 2 }
        for (bad in listOf(flipped, changed, original.copyOf(7))) {
            file.writeBytes(bad)
            assertTrue(store.snapshot(scope).entries.isEmpty())
            assertTrue(store.record(scope, second))
            assertEquals(listOf(second), store.snapshot(scope).entries)
        }
    }

    @Test fun clearDeletesImageAndOrphanTempAndAllowsFreshWrites() {
        val store = HistoryStore(temp.root, scope)
        assertTrue(store.record(scope, first))
        val name = temp.root.listFiles()!!.single().nameWithoutExtension
        temp.root.resolve("$name.tmp").writeText("incomplete")
        assertTrue(store.clear(scope))
        assertTrue(temp.root.listFiles()!!.isEmpty())
        assertTrue(store.snapshot(scope).entries.isEmpty())
        assertTrue(store.clear(scope))
        assertTrue(store.record(scope, second))
        assertEquals(listOf(second), store.snapshot(scope).entries)
    }

    @Test fun partitionsIsolateBothAccountAndGenerationAndRevokeLateWrites() {
        val store = HistoryStore(temp.root, scope)
        assertTrue(store.record(scope, first))
        val other = scope.copy(accountKey = "other")
        val next = scope.copy(generation = 2)
        for (foreign in listOf(other, next)) {
            assertEquals(HistorySnapshot(foreign), store.snapshot(foreign))
            assertFalse(store.record(foreign, second))
            assertFalse(store.clear(foreign))
            val isolated = HistoryStore(temp.root, foreign)
            assertTrue(isolated.snapshot(foreign).entries.isEmpty())
            assertTrue(isolated.record(foreign, second))
        }
        assertEquals(listOf(first), store.snapshot(scope).entries)
        assertTrue(store.destroy())
        assertFalse(store.record(scope, replay))
        assertTrue(store.snapshot(scope).entries.isEmpty())
        assertTrue(HistoryStore(temp.root, scope).snapshot(scope).entries.isEmpty())
        assertEquals(2, temp.root.listFiles()!!.size)
        for (foreign in listOf(other, next)) {
            assertEquals(listOf(second), HistoryStore(temp.root, foreign).snapshot(foreign).entries)
        }
    }

    @Test fun copiedPartitionIsRejectedEvenWithValidChecksum() {
        val store = HistoryStore(temp.root, scope)
        assertTrue(store.record(scope, first))
        val original = temp.root.listFiles()!!.single()
        val next = scope.copy(generation = 2)
        val fresh = HistoryStore(temp.root, next)
        assertTrue(fresh.record(next, second))
        val target = temp.root.listFiles()!!.single { it != original }
        original.copyTo(target, overwrite = true)
        assertTrue(fresh.snapshot(next).entries.isEmpty())
    }

    @Test fun observeOrdersReentrantWritesSkipsDuplicatesAndStopsAfterClose() {
        val store = HistoryStore(temp.root, scope)
        val seen = mutableListOf<HistorySnapshot>()
        val trigger = store.observe(scope) {
            if (it.entries == listOf(first)) store.record(scope, second)
        }
        val subscription = store.observe(scope) { seen.add(it) }
        assertEquals(listOf(HistorySnapshot(scope)), seen)
        assertTrue(store.record(scope, first))
        assertTrue(store.record(scope, second))
        assertTrue(store.clear(scope))
        assertTrue(store.clear(scope))
        subscription.close()
        trigger.close()
        assertTrue(store.record(scope, replay))
        assertEquals(listOf(emptyList(), listOf(first), listOf(second, first), emptyList()), seen.map { it.entries })
    }

    @Test fun failedWriteKeepsPreviousFileAndDoesNotPublish() {
        val store = HistoryStore(temp.root, scope)
        assertTrue(store.record(scope, first))
        val name = temp.root.listFiles()!!.single().nameWithoutExtension
        temp.root.resolve("$name.tmp").mkdir()
        val frames = mutableListOf<HistorySnapshot>()
        val subscription = store.observe(scope) { frames.add(it) }
        assertFalse(store.record(scope, second))
        assertEquals(1, frames.size)
        assertEquals(listOf(first), store.snapshot(scope).entries)
        subscription.close()
    }

    @Test fun identifiersAndDiagnosticsStayLocal() {
        for (invalid in listOf("", "a/b", "a?b", "a=b", "a:b", "a".repeat(129))) {
            assertThrows(IllegalArgumentException::class.java) { first.copy(mediaId = invalid) }
            assertThrows(IllegalArgumentException::class.java) { first.copy(coverKey = invalid) }
        }
        assertFalse(first.toString().contains(first.title))
        assertFalse(HistorySnapshot(scope, Snapshot(listOf(first))).toString().contains(scope.accountKey))
    }
}
