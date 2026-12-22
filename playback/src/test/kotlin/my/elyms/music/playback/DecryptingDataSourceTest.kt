package my.elyms.music.playback

import java.io.ByteArrayOutputStream
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Quality
import my.elyms.music.sourceapi.*
import org.junit.Assert.*
import org.junit.Test

class DecryptingDataSourceTest {
    private val cipher = ByteArray(37) { (it * 3).toByte() }
    private val source = MediaBytes { start, size ->
        object : ByteStream {
            override val length = minOf(size ?: Long.MAX_VALUE, cipher.size - start)
            var position = start.toInt()
            override fun read(target: ByteArray, start: Int, count: Int): Int {
                val n = minOf(count, 5, cipher.size - position)
                if (n == 0) return -1
                cipher.copyInto(target, start, position, position + n)
                position += n
                return n
            }
            override fun close() = Unit
        }
    }

    private val captured = ByteArrayOutputStream()
    private val cache = object : CipherCache {
        override val keys = mutableSetOf<String>()
        override fun remove(key: String) { keys.remove(key) }
        override fun wrap(key: String, upstream: MediaBytes): MediaBytes = MediaBytes { start, length ->
            assertFalse(keys.any { it.startsWith("v1:9:SQ:") && it != key })
            val input = upstream.open(start, length)
            object : ByteStream by input {
                override fun read(target: ByteArray, start: Int, count: Int): Int =
                    input.read(target, start, count).also { if (it > 0) captured.write(target, start, it) }
                override fun close() {
                    keys.add(key) // 模拟写入尾块
                    input.close()
                }
            }
        }
    }

    private val offsets = mutableListOf<Long>()
    private var closed = false
    private var failBlock = false
    private lateinit var lastBlock: ByteArray
    private val transformer = object : BlockTransformer {
        override fun transform(offset: Long, block: ByteArray) {
            offsets += offset
            lastBlock = block
            block.indices.forEach { block[it] = (block[it] + 1).toByte() }
            if (failBlock) error("synthetic failure")
        }
        override fun close() { closed = true }
    }

    private fun reader(version: String? = "b".repeat(64)) = DecryptingDataSource(9,
        PreparedPlayback.Encrypted(Availability.Full(Quality.SQ, null), source, transformer, version), cache)

    @Test fun ciphertextOnlyAndSeekReopensAtAbsoluteOffset() {
        val output = ByteArray(cipher.size)
        val reader = reader()
        reader.open(0, null).use { stream ->
            var pos = 0
            while (pos < output.size) pos += stream.read(output, pos, output.size - pos)
            assertEquals(-1, stream.read(output, 0, 1))
        }
        assertArrayEquals(cipher, captured.toByteArray())
        assertArrayEquals(ByteArray(cipher.size) { (cipher[it] + 1).toByte() }, output)
        assertEquals(listOf(0L, 5L, 10L, 15L, 20L, 25L, 30L, 35L), offsets)
        assertTrue(lastBlock.all { it == 0.toByte() })
        reader.open(7, null).use { assertEquals(5, it.read(output, 2, 6)) }
        assertEquals(7L, offsets.last())
        assertEquals((cipher[7] + 1).toByte(), output[2])
        assertFalse(closed)
    }

    @Test fun failureNeverCopiesAndEvictsAfterClosingSink() {
        val output = ByteArray(8) { 77 }
        val reader = reader()
        failBlock = true
        reader.open(1, null).use { input ->
            val error = assertThrows(StreamFailure::class.java) { input.read(output, 1, 7) }
            assertEquals(FailureKind.DECRYPTION, error.kind)
            assertNull(error.cause)
        }
        assertTrue(closed)
        assertTrue(lastBlock.all { it == 0.toByte() })
        assertArrayEquals(ByteArray(8) { 77 }, output)
        assertTrue(cache.keys.isEmpty())
        assertThrows(StreamFailure::class.java) { reader.open(0, null) }
    }

    @Test fun invalidateOnlyOlderVersionsOfSameTierBeforeOpening() {
        val old = "a".repeat(64)
        val keep = setOf("v1:8:SQ:$old", "v1:9:HQ:$old")
        cache.keys.addAll(keep + "v1:9:SQ:$old")
        reader().open(0, null).close()
        assertEquals(keep + ("v1:9:SQ:" + "b".repeat(64)), cache.keys)
        reader(null).open(0, null).use { it.read(ByteArray(4), 0, 4) }
        assertEquals(0, captured.size())
        assertEquals(2L shl 30, CachePolicy().maxBytes)
        assertEquals(4L shl 30, CachePolicy(4L shl 30).maxBytes)
        assertThrows(IllegalArgumentException::class.java) { CachePolicy(CachePolicy.MAX_BYTES + 1) }
    }
}
