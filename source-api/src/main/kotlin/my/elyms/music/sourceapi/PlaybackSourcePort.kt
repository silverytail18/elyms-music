package my.elyms.music.sourceapi

import java.io.IOException
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal

/** 复用 domain 的 STANDARD / HQ / SQ。每次 prepare 都重新核验权益。 */
fun interface PlaybackSourcePort {
    suspend fun prepare(trackId: Long, quality: Quality): PreparedPlayback
}

/** 阻塞读取。length 为 null 表示到对象末尾，每次打开返回独立游标。 */
fun interface MediaBytes {
    fun open(offset: Long, length: Long?): ByteStream
}

interface ByteStream : AutoCloseable {
    val length: Long
    fun read(target: ByteArray, start: Int, count: Int): Int
}

enum class FailureKind { NETWORK, REFUSED, DECRYPTION, DECODE, UNKNOWN }

class StreamFailure(val kind: FailureKind) : IOException(kind.name)

/** 已绑定单会话。同步串行、绝对偏移、非空整块。失败块不可使用。
 * close 等待在途变换并销毁会话，可重复调用。重开字节流不销毁会话。
 */
interface BlockTransformer : AutoCloseable {
    fun transform(offset: Long, block: ByteArray)
    override fun close()
}

sealed class PreparedPlayback : AutoCloseable {
    override fun close() = Unit

    class Plain(val grant: Availability.Full, val bytes: MediaBytes) : PreparedPlayback()

    class Encrypted(
        val grant: Availability.Full,
        val bytes: MediaBytes,
        val transformer: BlockTransformer,
        /** 经授权且对象可核验时为版本摘要。null 禁用磁盘读写。 */
        val cacheVersion: String?
    ) : PreparedPlayback() {
        override fun close() = transformer.close()
    }

    /** clipStartMs 为文件内起点。官方独立片段从 0 开始，整曲时间轴用 window。 */
    class Preview(
        val window: Availability.Preview,
        val bytes: MediaBytes,
        val clipStartMs: Long
    ) : PreparedPlayback() {
        init {
            require(window.startMs >= 0 && window.endMs > window.startMs)
            require(clipStartMs == 0L || clipStartMs == window.startMs)
            require(window.endMs <= Long.MAX_VALUE / 1000)
        }
        val durationMs = window.endMs - window.startMs
    }

    class Rejected(val reason: Refusal) : PreparedPlayback()
}
