// SPDX-License-Identifier: GPL-3.0-or-later
package my.elyms.music.rustbridge.fake

import my.elyms.music.rustbridge.BridgeError
import my.elyms.music.rustbridge.BridgeFailure
import my.elyms.music.rustbridge.MaterialHandle
import my.elyms.music.rustbridge.SessionBridge
import my.elyms.music.rustbridge.SessionHandle

/** FAKE，仅在 JVM 测试源集中回显原块。标记数组只用于观察生命周期。 */
internal class FakeSessionBridge(
    private val available: Boolean = true,
    private val failProcessing: Boolean = false,
    private val onCleared: (ByteArray) -> Unit = {},
) : SessionBridge {
    private val sessions = mutableMapOf<SessionHandle, ByteArray>()

    @Synchronized
    override fun createSession(material: MaterialHandle): SessionHandle {
        if (!available) throw BridgeFailure(BridgeError.UNAVAILABLE)
        return SessionHandle().also { sessions[it] = byteArrayOf(1) }
    }

    @Synchronized
    override fun decryptInPlace(session: SessionHandle?, offset: Long, block: ByteArray) {
        if (session == null || session !in sessions) throw BridgeFailure(BridgeError.INVALID_SESSION)
        if (block.isEmpty() || offset < 0 || offset > Long.MAX_VALUE - block.size) {
            throw BridgeFailure(BridgeError.INVALID_INPUT)
        }
        if (failProcessing) throw BridgeFailure(BridgeError.PROCESSING_FAILED)
    }

    @Synchronized
    override fun destroySession(session: SessionHandle?) {
        if (session == null) return
        val marker = sessions.remove(session) ?: return
        marker.fill(0)
        onCleared(marker)
    }
}
