package my.elyms.music.source

import java.util.concurrent.CancellationException
import my.elyms.music.data.protocol.PlaybackApi
import my.elyms.music.data.protocol.PlaybackSourceProvider
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Quality
import my.elyms.music.domain.Refusal
import my.elyms.music.rustbridge.RustBlockTransformerFactory
import my.elyms.music.sourceapi.BlockTransformer
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.MediaBytes
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.sourceapi.PreparedPlayback
import my.elyms.music.sourceapi.StreamFailure

/** 仅在取源模块内可见的受控会话绑定能力。适配者同步借用材料，返回已独立拥有解密会话的能力。 */
internal fun interface SessionBinder {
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

class PlaybackSources private constructor(
    private val resolve: suspend (Long, Quality) -> Resolution,
    private val sessions: SessionBinder,
    private val transport: (Ticket) -> VersionedBytes,
    private val allowDisk: Boolean = false
) : PlaybackSourcePort {
    // 无参匿名构造：未装配解密桥时失败关闭，不回退到普通流。
    constructor() : this(PlaybackResolver()::resolve,
        SessionBinder { throw StreamFailure(FailureKind.DECRYPTION) }, ::HttpBytes)

    internal companion object {
        @JvmSynthetic
        internal fun createForTest(
            resolve: suspend (Long, Quality) -> Resolution,
            sessions: SessionBinder,
            transport: (Ticket) -> VersionedBytes,
            allowDisk: Boolean = false
        ): PlaybackSources = PlaybackSources(resolve, sessions, transport, allowDisk)

        @JvmSynthetic
        internal fun createControlled(
            api: PlaybackApi,
            allowDisk: Boolean = false
        ): PlaybackSources = PlaybackSources(
            resolve = PlaybackResolver(api)::resolve,
            sessions = SessionBinder(RustBlockTransformerFactory()::bind),
            transport = ::HttpBytes,
            allowDisk = allowDisk
        )
    }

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

/**
 * 供 `:data` 的 `AccountRuntime` 经 ServiceLoader 装载的受控取源提供者。
 * 原始取址响应解析与解密材料消费完全收口在 `:source` 与 `:rust-bridge` 边界内，
 * 宿主不能注入读取材料的回调，也无法取得原始取址 JSON；桥不可用时严格失败关闭。
 */
class ControlledPlaybackSourceProvider : PlaybackSourceProvider {
    override fun create(api: PlaybackApi, allowDisk: Boolean): PlaybackSourcePort =
        PlaybackSources.createControlled(api, allowDisk)
}
