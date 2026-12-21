package my.elyms.music.rustbridge

/** 仅桥内持有的能力对象。禁止序列化、记录或向 UI、domain 传递。 */
internal class MaterialHandle
internal class SessionHandle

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
     * 空、外来或已销毁的句柄报告 INVALID_SESSION，参数越界报告 INVALID_INPUT。
     * PROCESSING_FAILED 后丢弃本块并销毁会话，禁止把失败缓冲区交给下游。
     */
    fun decryptInPlace(session: SessionHandle?, offset: Long, block: ByteArray)

    /**
     * 等待在途调用结束，撤销句柄并在返回前清零、释放会话持有的全部副本。
     * 空、外来或重复销毁均为空操作。调用方须在 finally 中执行。
     */
    fun destroySession(session: SessionHandle?)
}

/**
 * JNI 声明占位。只在显式探测时尝试加载，库存在也不代表 ABI 或许可已验收。
 * 本轮不暴露可调用的原生入口，不自动切换到测试实现。
 */
internal object JniPlaceholder {
    enum class Availability { UNAVAILABLE, LOADED_BUT_DISABLED }

    val availability: Availability by lazy {
        try {
            System.loadLibrary("elyms_bridge")
            Availability.LOADED_BUT_DISABLED
        } catch (_: UnsatisfiedLinkError) {
            Availability.UNAVAILABLE
        } catch (_: SecurityException) {
            Availability.UNAVAILABLE
        }
    }

    private external fun createSession(material: MaterialHandle): SessionHandle
    private external fun decryptInPlace(session: SessionHandle, offset: Long, block: ByteArray)
    private external fun destroySession(session: SessionHandle)
}
