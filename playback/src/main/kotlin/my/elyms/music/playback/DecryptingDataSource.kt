package my.elyms.music.playback

import my.elyms.music.domain.SettingsPort
import my.elyms.music.sourceapi.ByteStream
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.MediaBytes
import my.elyms.music.sourceapi.PreparedPlayback
import my.elyms.music.sourceapi.StreamFailure

class CachePolicy(val maxBytes: Long = DEFAULT_BYTES) {
    init { require(maxBytes in 1..MAX_BYTES) }

    companion object {
        const val DEFAULT_BYTES = SettingsPort.DEFAULT_BYTES
        const val MAX_BYTES = SettingsPort.MAX_BYTES
    }
}

internal interface CipherCache {
    val keys: Set<String>
    fun remove(key: String)
    fun wrap(key: String, upstream: MediaBytes, generation: ReadGeneration): MediaBytes
}

/** 每次装载独立，回滚复用会话也必须换代。退场只等待在途的单块变换。 */
internal class ReadGeneration(val token: Long) {
    @Volatile var detached = false
        private set
    @Volatile private var failed = false
    val readable get() = !detached && !failed

    @Synchronized
    fun detach() { detached = true }

    fun checkReadable() {
        if (!readable) throw StreamFailure(FailureKind.DECRYPTION)
    }

    @Synchronized
    fun transform(source: PreparedPlayback.Encrypted, position: Long, block: ByteArray): Boolean {
        checkReadable() // 读上游期间可能已退场，此时不能调用或销毁回滚复用的会话。
        return try {
            source.transformer.transform(position, block)
            true
        } catch (_: Exception) {
            failed = true
            runCatching { source.close() }
            false
        }
    }
}

/** 每次装载一个实例，seek 重开只替换字节游标。 */
internal class DecryptingDataSource(
    trackId: Long,
    private val source: PreparedPlayback.Encrypted,
    private val cache: CipherCache,
    private val generation: ReadGeneration
) : MediaBytes {
    private val prefix = "v1:$trackId:${source.grant.requested.name}:"
    private val key = source.cacheVersion?.let {
        require(it.matches(Regex("[0-9a-f]{64}")))
        prefix + it
    }
    override fun open(offset: Long, length: Long?): ByteStream {
        generation.checkReadable()
        val ciphertext = if (key == null) source.bytes else {
            // 和同一缓存的提交、删除互斥，网络 open/read 和会话变换均在锁外。
            synchronized(cache) {
                generation.checkReadable()
                cache.keys.filter { it.startsWith(prefix) && it != key }.forEach {
                    generation.checkReadable()
                    cache.remove(it)
                }
            }
            cache.wrap(key, source.bytes, generation)
        }
        val input = ciphertext.open(offset, length)
        return object : ByteStream {
            override val length = input.length
            private var position = offset
            private var closed = false

            override fun read(target: ByteArray, start: Int, count: Int): Int {
                if (closed) throw StreamFailure(FailureKind.DECRYPTION)
                generation.checkReadable()
                if (count == 0) return 0
                val scratch = ByteArray(minOf(count, 64 * 1024))
                val size = input.read(scratch, 0, scratch.size)
                if (size <= 0) return size
                val block = if (size == scratch.size) scratch else scratch.copyOf(size)
                try {
                    if (!generation.transform(source, position, block)) {
                        // 关闭写入端可能跨代，不能凭变换失败时的判断删除重播后的同键。
                        runCatching { close() }
                        if (key != null) synchronized(cache) {
                            if (!generation.detached) runCatching { cache.remove(key) }
                        }
                        throw StreamFailure(FailureKind.DECRYPTION)
                    }
                    generation.checkReadable()
                    block.copyInto(target, start)
                    position += size
                    return size
                } finally {
                    block.fill(0)
                }
            }

            override fun close() {
                if (!closed) {
                    closed = true
                    input.close()
                }
            }
        }
    }
}
