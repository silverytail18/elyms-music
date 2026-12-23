// SPDX-License-Identifier: GPL-3.0-or-later
package my.elyms.music.rustbridge

import my.elyms.music.sourceapi.BlockTransformer
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.StreamFailure

/** 仅桥内持有的能力对象。禁止序列化、记录或向 UI、domain 传递。 */
internal class MaterialHandle private constructor(
    private var bytes: ByteArray?,
) {
    private val lock = Any()

    /** 空句柄占位，供契约测试使用；真实材料请通过 [fromBytes] 构造并在用毕调用 [clear]。 */
    constructor() : this(null)

    internal fun copyBytesOrNull(): ByteArray? = synchronized(lock) {
        bytes?.copyOf()
    }

    internal fun clear() = synchronized(lock) {
        bytes?.fill(0)
        bytes = null
    }

    override fun toString(): String = "MaterialHandle"

    companion object {
        /** 复制调用方字节；调用方仍负责清零源数组并在用毕调用 [clear]。 */
        fun fromBytes(material: ByteArray): MaterialHandle = MaterialHandle(material.copyOf())
    }
}

internal class SessionHandle {
    override fun toString(): String = "SessionHandle"
}

internal enum class BridgeError {
    UNAVAILABLE, INVALID_INPUT, INVALID_SESSION, PROCESSING_FAILED,
}

internal class BridgeFailure(val reason: BridgeError) : Exception(reason.name)

/**
 * 仅供模块内部使用。实现须串行化同一会话上的调用，包括销毁。不同会话可并发。
 * 调用方在同步调用期间独占缓冲区，消费完毕或失败后负责清零，禁止持久化。
 * 错误只暴露 [BridgeError]，不附原始异常、地址、材料或缓冲区内容。
 */
internal interface SessionBridge {
    /**
     * 借用不透明材料句柄。其所有者负责撤销和清零原材料。
     * 成功返回仅对本实例有效的新会话，失败时实现须清零已分配的临时副本。
     * 当前没有真实材料提供者。库缺失或门禁未放行时报告 UNAVAILABLE。
     */
    fun createSession(material: MaterialHandle): SessionHandle

    /**
     * 按非负绝对字节偏移处理整个非空块，不保存游标。区间末端不得溢出 Long。
     * 空、外来、已撤销或已销毁的句柄报告 INVALID_SESSION，参数越界报告 INVALID_INPUT。
     * PROCESSING_FAILED 后丢弃本块并销毁会话，禁止把失败缓冲区交给下游。
     */
    fun decryptInPlace(session: SessionHandle?, offset: Long, block: ByteArray)

    /**
     * 等待在途调用结束，立即禁止该句柄继续处理，并在正常返回前清零、释放会话持有的全部副本。
     * 若底层释放失败，须以 [BridgeFailure] 告知调用方并保留重试清理能力；仅在确认释放后，重复销毁才为空操作。
     * 空或外来句柄为空操作。调用方须在 finally 中执行。
     */
    fun destroySession(session: SessionHandle?)
}

/**
 * 供宿主组合根向 `:source` 注入的最小受控解密会话工厂。
 * 同步借用调用方材料构造独立拥有的 [BlockTransformer]，内部立即清零临时副本；
 * 不向外暴露原生句柄、桥内部错误或原始密钥材料，原生库缺失或失败时严格失败关闭。
 */
class RustBlockTransformerFactory internal constructor(
    private val bridge: SessionBridge,
) {
    constructor() : this(RustSessionBridge())

    fun bind(material: ByteArray): BlockTransformer {
        if (material.isEmpty()) throw StreamFailure(FailureKind.DECRYPTION)
        val handle = MaterialHandle.fromBytes(material)
        val session = try {
            bridge.createSession(handle)
        } catch (_: BridgeFailure) {
            throw StreamFailure(FailureKind.DECRYPTION)
        } catch (_: Exception) {
            throw StreamFailure(FailureKind.DECRYPTION)
        } finally {
            handle.clear()
        }
        return BridgedBlockTransformer(bridge, session)
    }
}

private class BridgedBlockTransformer(
    private val bridge: SessionBridge,
    private var session: SessionHandle?,
) : BlockTransformer {
    @Synchronized
    override fun transform(offset: Long, block: ByteArray) {
        val current = session ?: throw StreamFailure(FailureKind.DECRYPTION)
        try {
            bridge.decryptInPlace(current, offset, block)
        } catch (failure: BridgeFailure) {
            block.fill(0)
            if (failure.reason == BridgeError.PROCESSING_FAILED) {
                close()
            }
            throw StreamFailure(FailureKind.DECRYPTION)
        } catch (_: Exception) {
            block.fill(0)
            close()
            throw StreamFailure(FailureKind.DECRYPTION)
        }
    }

    @Synchronized
    override fun close() {
        val current = session ?: return
        try {
            bridge.destroySession(current)
            session = null
        } catch (_: BridgeFailure) {
            // 释放失败保留句柄以便重试；不向调用方泄露桥内部异常。
        } catch (_: Exception) {
            // 同上。
        }
    }
}
