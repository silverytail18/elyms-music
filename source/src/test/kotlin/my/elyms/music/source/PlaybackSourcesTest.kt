package my.elyms.music.source

import java.lang.reflect.Modifier
import java.net.URI
import java.util.ServiceLoader
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import my.elyms.music.data.account.AccountRuntime
import my.elyms.music.data.protocol.PlaybackApi
import my.elyms.music.data.protocol.PlaybackSourceProvider
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.rustbridge.RustBlockTransformerFactory
import my.elyms.music.sourceapi.BlockTransformer
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.PlaybackSourcePort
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
        return PlaybackSources.createForTest({ _, _ -> Resolution(grant, ticket) }, binder, { bytes }, disk)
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

    @Test fun publicSurfaceHidesSessionBinderAndRawPlaybackApi() {
        // 1. PlaybackSources 仅暴露无参匿名构造，宿主无法注入接受原始字节的回调或传入 PlaybackApi
        val publicCtors = PlaybackSources::class.java.constructors.filter {
            Modifier.isPublic(it.modifiers) && !it.isSynthetic
        }
        assertEquals(1, publicCtors.size)
        assertEquals(0, publicCtors.single().parameterCount)
        assertNotNull(PlaybackSources())

        // 2. AccountRuntime 不再向宿主返回 PlaybackApi 或 JsonObject，仅返回不透明 PlaybackSourcePort
        val publicMethods = AccountRuntime::class.java.methods.filter { Modifier.isPublic(it.modifiers) }
        assertTrue(publicMethods.none { it.returnType == PlaybackApi::class.java })
        assertTrue(publicMethods.none { it.returnType == JsonObject::class.java })
        val sourcesMethod = publicMethods.single {
            it.name == "sources" && it.parameterTypes.contentEquals(arrayOf(AccountScope::class.java))
        }
        assertEquals(PlaybackSourcePort::class.java, sourcesMethod.returnType)

        // 3. ServiceLoader 正确解析受控取源提供者
        val providers = ServiceLoader.load(
            PlaybackSourceProvider::class.java,
            PlaybackSourceProvider::class.java.classLoader
        ).toList()
        assertTrue(providers.any { it is ControlledPlaybackSourceProvider })
    }

    @Test fun controlledRustBridgeFailsClosedWithoutNativeLibraryAndReleasesOnTransformFailure() = runTest {
        // 1. 接入生产 RustBlockTransformerFactory：缺少原生库时加密曲严格失败关闭，不降级明文
        val productionBridgeSources = resolver(
            grant = full,
            encrypted = true,
            binder = SessionBinder(RustBlockTransformerFactory()::bind)
        )
        val bridgeErr = runCatching { productionBridgeSources.prepare(1, Quality.SQ) }.exceptionOrNull()
        assertTrue(bridgeErr is StreamFailure)
        assertEquals(FailureKind.DECRYPTION, (bridgeErr as StreamFailure).kind)
        assertNull(bridgeErr.cause)

        // 2. 合成取源结果：验证绑定、变换、变换失败后关闭与幂等释放
        var closeCount = 0
        var failTransform = false
        val delegate = object : BlockTransformer {
            override fun transform(offset: Long, block: ByteArray) {
                if (failTransform) throw IllegalStateException("internal bridge fault")
                for (i in block.indices) block[i] = (block[i].toInt() xor 0x5A).toByte()
            }
            override fun close() { closeCount++ }
        }
        val syntheticSources = resolver(grant = full, encrypted = true, disk = true) { material ->
            assertTrue(material.isNotEmpty())
            delegate
        }
        val encrypted = syntheticSources.prepare(1, Quality.SQ) as PreparedPlayback.Encrypted
        val buf = byteArrayOf(0x01, 0x02)
        encrypted.transformer.transform(0L, buf)
        assertArrayEquals(byteArrayOf(0x5B, 0x58), buf)

        // 变换期间底层失败 -> 自动关闭并脱敏映射为 StreamFailure(DECRYPTION)，后续调用拒收
        failTransform = true
        val transformErr = runCatching { encrypted.transformer.transform(0L, byteArrayOf(0x03)) }.exceptionOrNull()
        assertTrue(transformErr is StreamFailure)
        assertEquals(FailureKind.DECRYPTION, (transformErr as StreamFailure).kind)
        assertNull(transformErr.cause)
        assertEquals(1, closeCount)

        // 重复关闭幂等，且无法再变换
        encrypted.close()
        encrypted.close()
        assertEquals(1, closeCount)
        assertThrows(StreamFailure::class.java) { encrypted.transformer.transform(0L, byteArrayOf(0x04)) }
    }
}
