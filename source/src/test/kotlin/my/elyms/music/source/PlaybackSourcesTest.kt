package my.elyms.music.source

import java.net.URI
import kotlinx.coroutines.test.runTest
import my.elyms.music.data.protocol.PlaybackApi
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.sourceapi.BlockTransformer
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.PreparedPlayback
import my.elyms.music.sourceapi.StreamFailure
import org.junit.Assert.*
import org.junit.Test

class PlaybackSourcesTest {
    private val full = Availability.Full(Quality.STANDARD, null)
    private val bytes = object : VersionedBytes {
        override fun verifyVersion() = "a".repeat(64)
        override fun open(offset: Long, length: Long?) = error("no network")
    }

    private fun resolver(
        grant: Availability,
        file: String = "ordinary",
        encrypted: Boolean = false,
        disk: Boolean = false,
        binder: SessionBinder = SessionBinder { error("synthetic failure") }
    ): PlaybackSources {
        val ticket = Ticket(URI("https://example.invalid/$file"), "fixture",
            if (encrypted) "synthetic" else null, null)
        return PlaybackSources({ _, _ -> Resolution(grant, ticket) }, binder, { bytes }, disk)
    }

    @Test fun preserveClassificationAndTranslatePreviewCoordinates() = runTest {
        val fullResult = resolver(full).prepare(1, Quality.STANDARD) as PreparedPlayback.Plain
        assertSame(bytes, fullResult.bytes)
        val preview = Availability.Preview(35, 100)
        for ((file, start) in listOf("RS02clip" to 0L, "ordinary" to 35L)) {
            val result = resolver(preview, file).prepare(1, Quality.HQ) as PreparedPlayback.Preview
            assertEquals(65L, result.durationMs)
            assertEquals(start, result.clipStartMs)
            assertEquals(preview, result.window)
        }
        val stopped = resolver(Availability.Blocked(Refusal.REGION)).prepare(1, Quality.SQ)
        assertEquals(Refusal.REGION, (stopped as PreparedPlayback.Rejected).reason)
    }

    @Test fun bindOnceWipeMaterialAndRequireCacheGrant() = runTest {
        lateinit var borrowed: ByteArray
        var closed = false
        val session = object : BlockTransformer {
            override fun transform(offset: Long, block: ByteArray) = Unit
            override fun close() { closed = true }
        }
        for (allow in listOf(false, true)) {
            closed = false
            val port = resolver(full, encrypted = true, disk = allow) {
                borrowed = it
                assertTrue(it.any { b -> b != 0.toByte() })
                session
            }
            val bound = port.prepare(1, Quality.SQ) as PreparedPlayback.Encrypted
            assertTrue(borrowed.all { it == 0.toByte() })
            bound.transformer.transform(0, byteArrayOf(1))
            assertEquals(if (allow) bytes.verifyVersion() else null, bound.cacheVersion)
            bound.close()
            bound.close()
            assertTrue(closed)
            assertThrows(StreamFailure::class.java) { bound.transformer.transform(0, byteArrayOf(1)) }
        }
    }

    @Test fun noPlainFallbackOrUnderlyingError() = runTest {
        val failure = runCatching { resolver(full, encrypted = true).prepare(1, Quality.SQ) }
            .exceptionOrNull() as StreamFailure
        assertEquals(FailureKind.DECRYPTION, failure.kind)
        assertNull(failure.cause)
        assertFalse(failure.toString().contains("synthetic"))
    }

    @Test fun rangeBoundsIncludeTotalAndExactEnd() {
        assertEquals(8L, validateRange(206, "bytes 2-4/8", 3, 2, 3))
        assertEquals(8L, validateRange(206, "bytes 6-7/8", 2, 6, 5))
        assertEquals(8L, validateRange(200, null, 8, 0, null))
        for ((code, range) in listOf(200 to null, 416 to null, 206 to "bytes 0-2/8",
            206 to "bytes 2-3/8", 206 to "bytes 2-4/4", 206 to "bytes 2-4/*")) {
            assertThrows(IllegalArgumentException::class.java) { validateRange(code, range, 3, 2, 3) }
        }
    }

    @Test fun publicFactoryAcceptsApiAndSessionBinder() {
        val binder = SessionBinder { throw StreamFailure(FailureKind.DECRYPTION) }
        val sources = PlaybackSources(PlaybackApi(), binder)
        assertNotNull(sources)
        assertNotNull(PlaybackSources())
    }
}
