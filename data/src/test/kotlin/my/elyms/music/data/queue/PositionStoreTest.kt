package my.elyms.music.data.queue

import java.util.UUID
import my.elyms.music.domain.ResumePosition
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PositionStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun replaceReopenIsolateAndDelete() {
        val store = PositionStore(temp.root)
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        assertNull(store.load(first))
        assertTrue(store.save(first, ResumePosition(1, 2)))
        assertTrue(store.save(second, ResumePosition(3, 4)))
        assertTrue(store.save(first, ResumePosition(99, 100)))
        assertEquals(ResumePosition(99, 100), PositionStore(temp.root).load(first))
        assertTrue(store.save(first, null))
        assertNull(store.load(first))
        assertEquals(ResumePosition(3, 4), store.load(second))
        assertEquals(1, temp.root.listFiles()!!.size)
    }

    @Test fun corruptTruncatedOrWrongEntryCannotRestore() {
        val store = PositionStore(temp.root)
        val id = UUID.randomUUID()
        assertTrue(store.save(id, ResumePosition(50, 100)))
        val file = temp.root.listFiles()!!.single()
        val bytes = file.readBytes()
        val other = UUID.randomUUID()
        temp.root.resolve("$other.pos").writeBytes(bytes)
        assertNull(store.load(other))
        file.writeBytes(bytes.copyOf(10))
        assertNull(store.load(id))
        bytes[25] = 1
        file.writeBytes(bytes)
        assertNull(store.load(id))
        assertFalse(PositionStore(file).save(id, ResumePosition(1, 2)))
    }
}
