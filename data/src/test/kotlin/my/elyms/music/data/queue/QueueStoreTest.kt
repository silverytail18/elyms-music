package my.elyms.music.data.queue

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.zip.CRC32
import my.elyms.music.domain.QueueItem
import my.elyms.music.domain.QueueSnapshot
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QueueStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val a = QueueItem(1, "song")
    private val b = QueueItem(1, "song")
    private val saved = QueueSnapshot(
        items = Snapshot(listOf(a, b)), currentEntryId = b.entryId,
        repeatMode = RepeatMode.ONE, shuffle = true, seed = Long.MIN_VALUE,
        order = Snapshot(listOf(b.entryId, a.entryId)), history = Snapshot(listOf(a.entryId))
    )

    @Test fun atomicReplacementAndRejectedSaveKeepWholeImages() {
        val file = temp.root.resolve("private/queue")
        val store = QueueStore(file)
        assertEquals(QueueRead(), store.load())
        assertNull(store.save(saved))
        assertEquals(QueueRead(saved), QueueStore(file).load())
        assertEquals(QueueError.INVALID, store.save(saved.copy(currentEntryId = null)))
        assertEquals(QueueError.VERSION, store.save(saved.copy(version = 2)))
        assertEquals(QueueRead(saved), store.load())
        assertNull(store.save(QueueSnapshot()))
        assertEquals(QueueRead(), QueueStore(file).load())
        assertEquals(1, file.parentFile!!.list()!!.size)
    }

    @Test fun saveRejectsHistoryEndingAtCurrentEntry() {
        val store = QueueStore(temp.newFile())
        assertNull(store.save(saved))
        val invalid = saved.copy(history = Snapshot(listOf(b.entryId, a.entryId)), currentEntryId = a.entryId)
        assertEquals(QueueError.INVALID, store.save(invalid))
        assertEquals(QueueRead(saved), store.load())
    }

    @Test fun loadAccepts1024HistoryEntriesAndRejects1025WithValidChecksum() {
        val file = temp.newFile()
        val store = QueueStore(file)
        val history = List(1024) { if (it % 2 == 0) b.entryId else a.entryId }
        val full = saved.copy(history = Snapshot(history))
        assertNull(store.save(full))
        assertEquals(QueueRead(full), store.load())

        // v1 ends with a four-byte count and 16 bytes per UUID. Prepend one older entry.
        val bytes = file.readBytes()
        val offset = bytes.size - 4 - history.size * 16
        val oversized = ByteBuffer.allocate(bytes.size + 16)
        oversized.put(bytes, 0, offset)
        oversized.putInt(1025)
        oversized.putLong(a.entryId.mostSignificantBits)
        oversized.putLong(a.entryId.leastSignificantBits)
        oversized.put(bytes, offset + 4, history.size * 16)
        val crc = CRC32().apply { update(oversized.array(), 12, oversized.capacity() - 12) }
        oversized.putInt(8, crc.value.toInt())
        file.writeBytes(oversized.array())
        assertEquals(QueueRead(error = QueueError.CORRUPT), store.load())
    }

    @Test fun badVersionTruncationAndBitFlipNeverPartiallyRestore() {
        val file = temp.newFile()
        val store = QueueStore(file)
        assertEquals(QueueRead(error = QueueError.CORRUPT), store.load())
        assertNull(store.save(saved))
        val bytes = file.readBytes()
        RandomAccessFile(file, "rw").use { it.seek(4L); it.writeInt(2) }
        assertEquals(QueueRead(error = QueueError.VERSION), store.load())
        file.writeBytes(bytes.copyOf(bytes.size - 1))
        assertEquals(QueueRead(error = QueueError.CORRUPT), store.load())
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertEquals(QueueRead(error = QueueError.CORRUPT), store.load())
    }

    @Test fun failedReplacePreservesDestinationAndCleansTemp() {
        val directory = temp.newFolder()
        val marker = directory.resolve("marker").apply { createNewFile() }
        assertEquals(QueueError.IO, QueueStore(directory).save(saved))
        assertTrue(marker.exists())
        assertEquals(1, temp.root.list()!!.size)
    }

    @Test fun identifiersAndDiagnostics() {
        assertFalse(a.toString().contains(a.mediaId))
        assertFalse(saved.toString().contains(a.entryId.toString()))
        for (invalid in listOf("", "a/b", "a?b", "a=b", "a:b", "a".repeat(129))) {
            assertTrue(runCatching { QueueItem(1, invalid) }.isFailure)
        }
    }
}
