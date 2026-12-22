package my.elyms.music.playback

import my.elyms.music.sourceapi.ByteStream
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.MediaBytes
import my.elyms.music.sourceapi.PreparedPlayback
import my.elyms.music.sourceapi.StreamFailure

class CachePolicy(val maxBytes: Long = DEFAULT_BYTES) {
    init { require(maxBytes in 1..MAX_BYTES) }

    companion object {
        const val DEFAULT_BYTES = 2L shl 30
        const val MAX_BYTES = 4L shl 30
    }
}

internal interface CipherCache {
    val keys: Set<String>
    fun remove(key: String)
    fun wrap(key: String, upstream: MediaBytes): MediaBytes
}

/** 每个 PreparedPlayback 一个实例，seek 重开只替换字节游标。 */
internal class DecryptingDataSource(
    trackId: Long,
    private val source: PreparedPlayback.Encrypted,
    private val cache: CipherCache
) : MediaBytes {
    private val prefix = "v1:$trackId:${source.grant.requested.name}:"
    private val key = source.cacheVersion?.let {
        require(it.matches(Regex("[0-9a-f]{64}")))
        prefix + it
    }
    @Volatile private var failed = false

    override fun open(offset: Long, length: Long?): ByteStream {
        if (failed) throw StreamFailure(FailureKind.DECRYPTION)
        val ciphertext = if (key == null) source.bytes else {
            cache.keys.filter { it.startsWith(prefix) && it != key }.forEach(cache::remove)
            cache.wrap(key, source.bytes)
        }
        val input = ciphertext.open(offset, length)
        return object : ByteStream {
            override val length = input.length
            private var position = offset
            private var closed = false

            override fun read(target: ByteArray, start: Int, count: Int): Int {
                if (failed || closed) throw StreamFailure(FailureKind.DECRYPTION)
                if (count == 0) return 0
                val scratch = ByteArray(minOf(count, 64 * 1024))
                val size = input.read(scratch, 0, scratch.size)
                if (size <= 0) return size
                val block = if (size == scratch.size) scratch else scratch.copyOf(size)
                try {
                    try {
                        source.transformer.transform(position, block)
                    } catch (_: Exception) {
                        failed = true
                        // CacheDataSink 在 close 时仍可能提交最后一个片段，先关闭再删除。
                        runCatching { close() }
                        runCatching { source.close() }
                        if (key != null) runCatching { cache.remove(key) }
                        throw StreamFailure(FailureKind.DECRYPTION)
                    }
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
