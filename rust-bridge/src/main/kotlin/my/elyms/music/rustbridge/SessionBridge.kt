// SPDX-License-Identifier: GPL-3.0-or-later
package my.elyms.music.rustbridge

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
