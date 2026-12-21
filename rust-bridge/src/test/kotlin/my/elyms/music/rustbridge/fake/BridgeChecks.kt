package my.elyms.music.rustbridge.fake

import my.elyms.music.rustbridge.BridgeError
import my.elyms.music.rustbridge.BridgeFailure
import my.elyms.music.rustbridge.MaterialHandle

private fun expect(reason: BridgeError, action: () -> Unit) {
    try {
        action()
        error("Expected $reason")
    } catch (failure: BridgeFailure) {
        check(failure.reason == reason)
    }
}

fun main() {
    val material = MaterialHandle()
    expect(BridgeError.UNAVAILABLE) { FakeSessionBridge(available = false).createSession(material) }
    var cleared = 0
    val bridge = FakeSessionBridge { marker ->
        check(marker.contentEquals(byteArrayOf(0)))
        cleared++
    }
    val block = byteArrayOf(3, 1)
    expect(BridgeError.INVALID_SESSION) { bridge.decryptInPlace(null, 0, block) }
    bridge.destroySession(null)
    val first = bridge.createSession(material)
    val second = bridge.createSession(material)
    val other = FakeSessionBridge()
    expect(BridgeError.INVALID_SESSION) { other.decryptInPlace(first, 0, block) }
    other.destroySession(first)
    expect(BridgeError.INVALID_INPUT) { bridge.decryptInPlace(first, -1, block) }
    expect(BridgeError.INVALID_INPUT) { bridge.decryptInPlace(first, Long.MAX_VALUE, block) }
    expect(BridgeError.INVALID_INPUT) { bridge.decryptInPlace(first, 0, byteArrayOf()) }
    bridge.decryptInPlace(first, Long.MAX_VALUE - block.size, block)
    bridge.decryptInPlace(first, 0, block)
    check(block.contentEquals(byteArrayOf(3, 1)))
    bridge.destroySession(first)
    bridge.destroySession(first)
    check(cleared == 1)
    expect(BridgeError.INVALID_SESSION) { bridge.decryptInPlace(first, 0, block) }
    bridge.decryptInPlace(second, 0, block)
    bridge.destroySession(second)
    check(cleared == 2)

    val failing = FakeSessionBridge(failProcessing = true)
    val session = failing.createSession(material)
    try {
        expect(BridgeError.PROCESSING_FAILED) { failing.decryptInPlace(session, 0, block) }
    } finally {
        block.fill(0)
        failing.destroySession(session)
    }
}
