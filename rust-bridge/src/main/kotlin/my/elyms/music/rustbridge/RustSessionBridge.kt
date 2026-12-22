// SPDX-License-Identifier: GPL-3.0-or-later
package my.elyms.music.rustbridge

/** 仅供桥内抽象原生调用，便于 JVM 单元测试覆盖状态码映射、清零与并发语义。 */
internal interface NativeBridgeOps {
    val isAvailable: Boolean
    fun create(material: ByteArray): Long
    fun process(id: Long, offset: Long, block: ByteArray): Long
    fun destroy(id: Long): Long
}

/**
 * 原生库 `libelyms_bridge.so` 的 JNI 绑定。
 * 方法名与 `rust-bridge/native/elyms-bridge/src/lib.rs` 导出符号严格配对：
 * - `Java_my_elyms_music_rustbridge_NativeBindings_create`
 * - `Java_my_elyms_music_rustbridge_NativeBindings_process`
 * - `Java_my_elyms_music_rustbridge_NativeBindings_destroy`
 *
 * 注意：三个 `external fun` 保持默认可见性（外层 `object` 为 `internal`），
 * 避免 Kotlin `internal` 名称修饰破坏 JNI 符号匹配。
 */
internal object NativeBindings {
    const val STATUS_OK: Long = 0L
    const val STATUS_INVALID_INPUT: Long = -1L
    const val STATUS_INVALID_SESSION: Long = -2L
    const val STATUS_PROCESSING_FAILED: Long = -3L

    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary("elyms_bridge")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    external fun create(material: ByteArray): Long
    external fun process(id: Long, offset: Long, block: ByteArray): Long
    external fun destroy(id: Long): Long
}

private object JniNativeBridgeOps : NativeBridgeOps {
    override val isAvailable: Boolean
        get() = NativeBindings.isAvailable

    override fun create(material: ByteArray): Long = NativeBindings.create(material)

    override fun process(id: Long, offset: Long, block: ByteArray): Long =
        NativeBindings.process(id, offset, block)

    override fun destroy(id: Long): Long = NativeBindings.destroy(id)
}

/**
 * 基于 `libelyms_bridge` 的生产 [SessionBridge] 实现。
 *
 * - 库缺失或加载失败时不崩溃，在 [createSession] 报告 [BridgeError.UNAVAILABLE]。
 * - 同会话操作（含 [destroySession]）按会话粒度串行；不同会话可并发。
 * - 锁顺序固定为 `slot -> tableLock`，避免死锁。
 * - 所有错误收敛为 [BridgeFailure]，不暴露原始异常、原生句柄号、材料或缓冲区内容。
 */
internal class RustSessionBridge(
    private val backend: NativeBridgeOps = JniNativeBridgeOps,
) : SessionBridge {
    private enum class SlotState {
        ACTIVE,
        REVOKED,
        RELEASED,
    }

    private class SessionSlot(val id: Long) {
        var state: SlotState = SlotState.ACTIVE
    }

    private val tableLock = Any()
    private val sessions = HashMap<SessionHandle, SessionSlot>()

    private fun lookup(session: SessionHandle): SessionSlot? = synchronized(tableLock) {
        sessions[session]
    }

    override fun createSession(material: MaterialHandle): SessionHandle {
        if (!backend.isAvailable) {
            throw BridgeFailure(BridgeError.UNAVAILABLE)
        }
        val copy = material.copyBytesOrNull() ?: throw BridgeFailure(BridgeError.INVALID_INPUT)
        try {
            if (copy.isEmpty()) {
                throw BridgeFailure(BridgeError.INVALID_INPUT)
            }
            val result = try {
                backend.create(copy)
            } catch (_: UnsatisfiedLinkError) {
                throw BridgeFailure(BridgeError.UNAVAILABLE)
            } catch (_: SecurityException) {
                throw BridgeFailure(BridgeError.UNAVAILABLE)
            } catch (failure: BridgeFailure) {
                throw failure
            } catch (_: RuntimeException) {
                throw BridgeFailure(BridgeError.PROCESSING_FAILED)
            }
            if (result <= 0L) {
                throw BridgeFailure(mapErrorStatus(result))
            }
            val handle = SessionHandle()
            synchronized(tableLock) {
                sessions[handle] = SessionSlot(result)
            }
            return handle
        } finally {
            copy.fill(0)
        }
    }

    override fun decryptInPlace(session: SessionHandle?, offset: Long, block: ByteArray) {
        if (session == null) {
            throw BridgeFailure(BridgeError.INVALID_SESSION)
        }
        val slot = lookup(session) ?: throw BridgeFailure(BridgeError.INVALID_SESSION)
        synchronized(slot) {
            if (slot.state != SlotState.ACTIVE) {
                throw BridgeFailure(BridgeError.INVALID_SESSION)
            }
            if (block.isEmpty() || offset < 0L || offset > Long.MAX_VALUE - block.size) {
                throw BridgeFailure(BridgeError.INVALID_INPUT)
            }
            val status = try {
                backend.process(slot.id, offset, block)
            } catch (_: UnsatisfiedLinkError) {
                throw BridgeFailure(BridgeError.UNAVAILABLE)
            } catch (_: SecurityException) {
                throw BridgeFailure(BridgeError.UNAVAILABLE)
            } catch (failure: BridgeFailure) {
                throw failure
            } catch (_: RuntimeException) {
                throw BridgeFailure(BridgeError.PROCESSING_FAILED)
            }
            if (status != NativeBindings.STATUS_OK) {
                throw BridgeFailure(mapErrorStatus(status))
            }
        }
    }

    override fun destroySession(session: SessionHandle?) {
        if (session == null) return
        val slot = lookup(session) ?: return
        synchronized(slot) {
            if (slot.state == SlotState.RELEASED) return
            slot.state = SlotState.REVOKED
            val status = try {
                backend.destroy(slot.id)
            } catch (_: LinkageError) {
                throw BridgeFailure(BridgeError.UNAVAILABLE)
            } catch (_: SecurityException) {
                throw BridgeFailure(BridgeError.UNAVAILABLE)
            } catch (failure: BridgeFailure) {
                throw failure
            } catch (_: RuntimeException) {
                throw BridgeFailure(BridgeError.PROCESSING_FAILED)
            }
            if (status != NativeBindings.STATUS_OK) {
                throw BridgeFailure(mapErrorStatus(status))
            }
            slot.state = SlotState.RELEASED
            synchronized(tableLock) {
                sessions.remove(session)
            }
        }
    }

    private companion object {
        fun mapErrorStatus(status: Long): BridgeError = when (status) {
            NativeBindings.STATUS_INVALID_INPUT -> BridgeError.INVALID_INPUT
            NativeBindings.STATUS_INVALID_SESSION -> BridgeError.INVALID_SESSION
            NativeBindings.STATUS_PROCESSING_FAILED -> BridgeError.PROCESSING_FAILED
            else -> BridgeError.PROCESSING_FAILED
        }
    }
}
