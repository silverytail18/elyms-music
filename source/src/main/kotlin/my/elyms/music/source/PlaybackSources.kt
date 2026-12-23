package my.elyms.music.source

import java.util.concurrent.CancellationException
import my.elyms.music.data.protocol.PlaybackApi
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.sourceapi.BlockTransformer
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.MediaBytes
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.sourceapi.PreparedPlayback
import my.elyms.music.sourceapi.StreamFailure

/** 受控会话绑定能力。适配者同步借用材料，返回已独立拥有解密会话的能力。 */
fun interface SessionBinder {
    fun bind(material: ByteArray): BlockTransformer
}

/** 同一绑定可供多次 Range 打开。即使底层失败，后续调用也不能复用失效会话。 */
private class BoundSession(private var delegate: BlockTransformer?) : BlockTransformer {
    @Synchronized
    override fun transform(offset: Long, block: ByteArray) {
        try {
            require(block.isNotEmpty() && offset >= 0 && offset <= Long.MAX_VALUE - block.size)
            checkNotNull(delegate).transform(offset, block)
        } catch (_: Exception) {
            close()
            throw StreamFailure(FailureKind.DECRYPTION)
        }
    }

    @Synchronized
    override fun close() {
        val session = delegate ?: return
        delegate = null
        try { session.close() } catch (_: Exception) { /* 不外传桥异常 */ }
    }
}

internal interface VersionedBytes : MediaBytes {
    fun verifyVersion(): String?
}

class PlaybackSources internal constructor(
    private val resolve: suspend (Long, Quality) -> Resolution,
    private val sessions: SessionBinder,
    private val transport: (Ticket) -> VersionedBytes,
    private val allowDisk: Boolean = false
) : PlaybackSourcePort {
    // 无参匿名构造：未装配解密桥时失败关闭，不回退到普通流。
    constructor() : this(PlaybackResolver()::resolve,
        SessionBinder { throw StreamFailure(FailureKind.DECRYPTION) }, ::HttpBytes)

    /** 接受同代授权 [PlaybackApi] 与受控 [SessionBinder] 的生产装配入口。 */
    constructor(
        api: PlaybackApi,
        sessions: SessionBinder,
        allowDisk: Boolean = false
    ) : this(PlaybackResolver(api)::resolve, sessions, ::HttpBytes, allowDisk)

    override suspend fun prepare(trackId: Long, quality: Quality): PreparedPlayback = try {
        val result = resolve(trackId, quality)
        when (val grant = result.availability) {
            is Availability.Blocked -> PreparedPlayback.Rejected(grant.reason)
            is Availability.Preview -> {
                val ticket = checkNotNull(result.ticket)
                if (ticket.ekey != null) PreparedPlayback.Rejected(Refusal.UNCONFIRMED)
                else PreparedPlayback.Preview(grant, transport(ticket),
                    if (ticket.uri.path.substringAfterLast('/').startsWith("RS02")) 0 else grant.startMs)
            }
            is Availability.Full -> {
                val ticket = checkNotNull(result.ticket)
                val bytes = transport(ticket)
                val key = ticket.ekey
                if (key == null) PreparedPlayback.Plain(grant, bytes)
                else {
                    val version = if (allowDisk) bytes.verifyVersion() else null
                    val material = key.encodeToByteArray()
                    val session = try {
                        BoundSession(sessions.bind(material))
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        throw StreamFailure(FailureKind.DECRYPTION)
                    } finally {
                        material.fill(0)
                    }
                    PreparedPlayback.Encrypted(grant, bytes, session, version)
                }
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: StreamFailure) {
        throw StreamFailure(failure.kind)
    } catch (_: Exception) {
        PreparedPlayback.Rejected(Refusal.UNCONFIRMED)
    }
}
