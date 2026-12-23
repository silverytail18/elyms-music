// SPDX-License-Identifier: GPL-3.0-or-later
package my.elyms.music.rustbridge.fake

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import my.elyms.music.rustbridge.BridgeError
import my.elyms.music.rustbridge.BridgeFailure
import my.elyms.music.rustbridge.MaterialHandle
import my.elyms.music.rustbridge.NativeBindings
import my.elyms.music.rustbridge.NativeBridgeOps
import my.elyms.music.rustbridge.RustBlockTransformerFactory
import my.elyms.music.rustbridge.RustSessionBridge
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.StreamFailure

private fun expect(reason: BridgeError, action: () -> Unit) {
    try {
        action()
        error("Expected $reason")
    } catch (failure: BridgeFailure) {
        check(failure.reason == reason) { "Expected $reason, got ${failure.reason}" }
        check(failure.cause == null) { "BridgeFailure must not attach raw cause" }
        check(failure.message == reason.name) { "BridgeFailure message must match enum name" }
    }
}

private class StubNativeBridgeOps(
    override var isAvailable: Boolean = true,
    var onCreate: (ByteArray) -> Long = { 1L },
    var onProcess: (Long, Long, ByteArray) -> Long = { _, _, _ -> NativeBindings.STATUS_OK },
    var onDestroy: (Long) -> Long = { NativeBindings.STATUS_OK },
) : NativeBridgeOps {
    val createCalls = AtomicInteger(0)
    val processCalls = AtomicInteger(0)
    val destroyCalls = AtomicInteger(0)

    override fun create(material: ByteArray): Long {
        createCalls.incrementAndGet()
        return onCreate(material)
    }

    override fun process(id: Long, offset: Long, block: ByteArray): Long {
        processCalls.incrementAndGet()
        return onProcess(id, offset, block)
    }

    override fun destroy(id: Long): Long {
        destroyCalls.incrementAndGet()
        return onDestroy(id)
    }
}

private fun checkFakeContract() {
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

private fun checkRustBridgeMissingLibrary() {
    // JVM 单元测试环境未注入 libelyms_bridge，必须优雅报告 UNAVAILABLE 且不崩溃。
    check(!NativeBindings.isAvailable) { "Expected libelyms_bridge to be absent on JVM unit tests" }

    val production = RustSessionBridge()
    val emptyMaterial = MaterialHandle()
    val syntheticMaterial = MaterialHandle.fromBytes(byteArrayOf(7, 11, 13, 17))
    try {
        expect(BridgeError.UNAVAILABLE) { production.createSession(emptyMaterial) }
        expect(BridgeError.UNAVAILABLE) { production.createSession(syntheticMaterial) }

        val block = byteArrayOf(1, 2)
        expect(BridgeError.INVALID_SESSION) { production.decryptInPlace(null, 0, block) }
        production.destroySession(null)

        val foreignBridge = FakeSessionBridge()
        val foreignSession = foreignBridge.createSession(emptyMaterial)
        try {
            expect(BridgeError.INVALID_SESSION) {
                production.decryptInPlace(foreignSession, 0, block)
            }
            production.destroySession(foreignSession)
        } finally {
            foreignBridge.destroySession(foreignSession)
        }
    } finally {
        syntheticMaterial.clear()
    }
}

private fun checkRustBridgeStatusMappingAndZeroize() {
    // 1. 不可用时不调用底层 create
    val unavailableOps = StubNativeBridgeOps(isAvailable = false)
    val unavailableBridge = RustSessionBridge(unavailableOps)
    val mat = MaterialHandle.fromBytes(byteArrayOf(5, 9, 13))
    expect(BridgeError.UNAVAILABLE) { unavailableBridge.createSession(mat) }
    check(unavailableOps.createCalls.get() == 0)

    // 2. create 状态码映射、异常收敛与临时副本清零（成功与失败均须清零）
    val captured = AtomicReference<ByteArray?>()
    val nextId = AtomicInteger(0)
    val ops = StubNativeBridgeOps(
        onCreate = { copy ->
            captured.set(copy)
            nextId.incrementAndGet().toLong()
        },
        onProcess = { _, offset, block ->
            for (i in block.indices) {
                block[i] = (block[i].toInt() xor ((offset + i) and 0xFFL).toInt()).toByte()
            }
            NativeBindings.STATUS_OK
        },
    )
    val bridge = RustSessionBridge(ops)

    // 空材料（无参或空数组）在调用 native 前即报 INVALID_INPUT
    expect(BridgeError.INVALID_INPUT) { bridge.createSession(MaterialHandle()) }
    val zeroLen = MaterialHandle.fromBytes(ByteArray(0))
    expect(BridgeError.INVALID_INPUT) { bridge.createSession(zeroLen) }
    check(ops.createCalls.get() == 0)

    // 成功路径：临时副本在 createSession 返回前已清零，句柄不泄漏内容
    val s1 = bridge.createSession(mat)
    check(captured.get()!!.all { it == 0.toByte() }) { "Temporary material copy must be zeroized" }
    check(mat.toString() == "MaterialHandle")
    check(s1.toString() == "SessionHandle")

    // 失败状态码映射与清零
    val createErrorCases = listOf(
        NativeBindings.STATUS_INVALID_INPUT to BridgeError.INVALID_INPUT,
        NativeBindings.STATUS_INVALID_SESSION to BridgeError.INVALID_SESSION,
        NativeBindings.STATUS_PROCESSING_FAILED to BridgeError.PROCESSING_FAILED,
        0L to BridgeError.PROCESSING_FAILED,
        -99L to BridgeError.PROCESSING_FAILED,
    )
    for ((status, expected) in createErrorCases) {
        ops.onCreate = { copy ->
            captured.set(copy)
            status
        }
        expect(expected) { bridge.createSession(mat) }
        check(captured.get()!!.all { it == 0.toByte() }) { "Temporary copy must be zeroized on error $status" }
    }

    // 底层抛 UnsatisfiedLinkError / SecurityException / RuntimeException 均收敛为 BridgeError
    ops.onCreate = { copy ->
        captured.set(copy)
        throw UnsatisfiedLinkError("missing symbol detail")
    }
    expect(BridgeError.UNAVAILABLE) { bridge.createSession(mat) }
    check(captured.get()!!.all { it == 0.toByte() })

    ops.onCreate = { copy ->
        captured.set(copy)
        throw SecurityException("denied detail")
    }
    expect(BridgeError.UNAVAILABLE) { bridge.createSession(mat) }
    check(captured.get()!!.all { it == 0.toByte() })

    ops.onCreate = { copy ->
        captured.set(copy)
        throw IllegalStateException("internal secret")
    }
    expect(BridgeError.PROCESSING_FAILED) { bridge.createSession(mat) }
    check(captured.get()!!.all { it == 0.toByte() })

    // clear() 后再复用同一 MaterialHandle 应报 INVALID_INPUT
    mat.clear()
    ops.onCreate = { nextId.incrementAndGet().toLong() }
    expect(BridgeError.INVALID_INPUT) { bridge.createSession(mat) }

    // 3. process 参数边界、往返与状态码映射
    val data = byteArrayOf(0x10, 0x20, 0x30)
    val processBefore = ops.processCalls.get()
    expect(BridgeError.INVALID_SESSION) { bridge.decryptInPlace(null, 0, data) }
    expect(BridgeError.INVALID_INPUT) { bridge.decryptInPlace(s1, -1, data) }
    expect(BridgeError.INVALID_INPUT) { bridge.decryptInPlace(s1, Long.MAX_VALUE, data) }
    expect(BridgeError.INVALID_INPUT) { bridge.decryptInPlace(s1, 0, ByteArray(0)) }
    check(ops.processCalls.get() == processBefore) { "Invalid inputs must be rejected before JNI" }

    // 边界偏移 Long.MAX_VALUE - data.size 允许
    bridge.decryptInPlace(s1, Long.MAX_VALUE - data.size, data)
    bridge.decryptInPlace(s1, Long.MAX_VALUE - data.size, data)
    check(data.contentEquals(byteArrayOf(0x10, 0x20, 0x30)))

    val processErrorCases = listOf(
        NativeBindings.STATUS_INVALID_INPUT to BridgeError.INVALID_INPUT,
        NativeBindings.STATUS_INVALID_SESSION to BridgeError.INVALID_SESSION,
        NativeBindings.STATUS_PROCESSING_FAILED to BridgeError.PROCESSING_FAILED,
        -42L to BridgeError.PROCESSING_FAILED,
    )
    for ((status, expected) in processErrorCases) {
        ops.onProcess = { _, _, _ -> status }
        expect(expected) { bridge.decryptInPlace(s1, 0, data) }
    }
    ops.onProcess = { _, _, _ -> throw UnsatisfiedLinkError("missing process") }
    expect(BridgeError.UNAVAILABLE) { bridge.decryptInPlace(s1, 0, data) }

    // 4. destroySession 正常释放后幂等；空/外来句柄为空操作
    val destroysBefore = ops.destroyCalls.get()
    bridge.destroySession(null)
    val otherBridge = RustSessionBridge(ops)
    otherBridge.destroySession(s1)
    expect(BridgeError.INVALID_SESSION) { otherBridge.decryptInPlace(s1, 0, data) }
    check(ops.destroyCalls.get() == destroysBefore)

    ops.onDestroy = { NativeBindings.STATUS_OK }
    bridge.destroySession(s1)
    bridge.destroySession(s1)
    check(ops.destroyCalls.get() == destroysBefore + 1)
    expect(BridgeError.INVALID_SESSION) { bridge.decryptInPlace(s1, 0, data) }
}

private fun checkRustBridgeDestroyFailureRecovery() {
    val data = byteArrayOf(0x21, 0x42, 0x63)

    // 1. 首次销毁抛异常（UnsatisfiedLinkError / SecurityException / RuntimeException）：
    //    告知脱敏错误、禁止继续处理、保留会话 ID 供重试，确认释放后重复销毁才为空操作。
    val lastDestroyedIdEx = AtomicReference<Long?>(null)
    val exOps = StubNativeBridgeOps(
        onCreate = { 101L },
        onProcess = { _, _, _ -> NativeBindings.STATUS_OK },
    )
    val exBridge = RustSessionBridge(exOps)
    val exMat = MaterialHandle.fromBytes(byteArrayOf(1, 3, 5))
    try {
        val session = exBridge.createSession(exMat)
        exBridge.decryptInPlace(session, 0, data)

        val exceptionCases: List<Pair<Throwable, BridgeError>> = listOf(
            UnsatisfiedLinkError("missing destroy symbol") to BridgeError.UNAVAILABLE,
            SecurityException("destroy denied") to BridgeError.UNAVAILABLE,
            IllegalStateException("internal destroy failure") to BridgeError.PROCESSING_FAILED,
        )
        var expectedDestroyCalls = 0
        for ((fault, expectedError) in exceptionCases) {
            exOps.onDestroy = { id ->
                lastDestroyedIdEx.set(id)
                throw fault
            }
            expect(expectedError) { exBridge.destroySession(session) }
            expectedDestroyCalls++
            check(exOps.destroyCalls.get() == expectedDestroyCalls)
            check(lastDestroyedIdEx.get() == 101L)

            val processBefore = exOps.processCalls.get()
            expect(BridgeError.INVALID_SESSION) { exBridge.decryptInPlace(session, 0, data) }
            check(exOps.processCalls.get() == processBefore) {
                "decryptInPlace must be rejected without calling backend after failed destroy"
            }
        }

        // 重试成功释放
        lastDestroyedIdEx.set(null)
        exOps.onDestroy = { id ->
            lastDestroyedIdEx.set(id)
            NativeBindings.STATUS_OK
        }
        exBridge.destroySession(session)
        expectedDestroyCalls++
        check(exOps.destroyCalls.get() == expectedDestroyCalls)
        check(lastDestroyedIdEx.get() == 101L)

        // 确认释放后，继续处理仍被拒绝，重复销毁不再调用后端
        val processAfterRelease = exOps.processCalls.get()
        expect(BridgeError.INVALID_SESSION) { exBridge.decryptInPlace(session, 0, data) }
        check(exOps.processCalls.get() == processAfterRelease)

        exOps.onDestroy = { error("Backend destroy must not be called after confirmed release") }
        exBridge.destroySession(session)
        exBridge.destroySession(session)
        check(exOps.destroyCalls.get() == expectedDestroyCalls)
    } finally {
        exMat.clear()
    }

    // 2. 首次销毁返回负状态码 / 非零状态码（含 -3 PROCESSING_FAILED）：
    //    告知脱敏错误、禁止继续处理、保留会话 ID 供重试，确认释放后重复销毁才为空操作。
    val lastDestroyedIdStatus = AtomicReference<Long?>(null)
    val statusOps = StubNativeBridgeOps(
        onCreate = { 202L },
        onProcess = { _, _, _ -> NativeBindings.STATUS_OK },
    )
    val statusBridge = RustSessionBridge(statusOps)
    val statusMat = MaterialHandle.fromBytes(byteArrayOf(2, 4, 6))
    try {
        val session = statusBridge.createSession(statusMat)
        statusBridge.decryptInPlace(session, 0, data)

        val statusCases = listOf(
            NativeBindings.STATUS_PROCESSING_FAILED to BridgeError.PROCESSING_FAILED,
            NativeBindings.STATUS_INVALID_INPUT to BridgeError.INVALID_INPUT,
            NativeBindings.STATUS_INVALID_SESSION to BridgeError.INVALID_SESSION,
            -99L to BridgeError.PROCESSING_FAILED,
            1L to BridgeError.PROCESSING_FAILED,
        )
        var expectedDestroyCalls = 0
        for ((status, expectedError) in statusCases) {
            statusOps.onDestroy = { id ->
                lastDestroyedIdStatus.set(id)
                status
            }
            expect(expectedError) { statusBridge.destroySession(session) }
            expectedDestroyCalls++
            check(statusOps.destroyCalls.get() == expectedDestroyCalls)
            check(lastDestroyedIdStatus.get() == 202L)

            val processBefore = statusOps.processCalls.get()
            expect(BridgeError.INVALID_SESSION) { statusBridge.decryptInPlace(session, 0, data) }
            check(statusOps.processCalls.get() == processBefore) {
                "decryptInPlace must be rejected without calling backend after status $status destroy failure"
            }
        }

        // 重试成功释放
        lastDestroyedIdStatus.set(null)
        statusOps.onDestroy = { id ->
            lastDestroyedIdStatus.set(id)
            NativeBindings.STATUS_OK
        }
        statusBridge.destroySession(session)
        expectedDestroyCalls++
        check(statusOps.destroyCalls.get() == expectedDestroyCalls)
        check(lastDestroyedIdStatus.get() == 202L)

        // 确认释放后，继续处理仍被拒绝，重复销毁不再调用后端
        val processAfterRelease = statusOps.processCalls.get()
        expect(BridgeError.INVALID_SESSION) { statusBridge.decryptInPlace(session, 0, data) }
        check(statusOps.processCalls.get() == processAfterRelease)

        statusOps.onDestroy = { error("Backend destroy must not be called after confirmed release") }
        statusBridge.destroySession(session)
        statusBridge.destroySession(session)
        check(statusOps.destroyCalls.get() == expectedDestroyCalls)
    } finally {
        statusMat.clear()
    }
}

private fun checkRustBridgeConcurrency() {
    // 1. 不同会话可并发执行
    val bothEntered = CountDownLatch(2)
    val releaseBoth = CountDownLatch(1)
    val idCounter = AtomicInteger(0)
    val concurrentOps = StubNativeBridgeOps(
        onCreate = { idCounter.incrementAndGet().toLong() },
        onProcess = { _, _, _ ->
            bothEntered.countDown()
            check(releaseBoth.await(5L, TimeUnit.SECONDS)) { "Timed out waiting for concurrent release" }
            NativeBindings.STATUS_OK
        },
    )
    val bridge = RustSessionBridge(concurrentOps)
    val m1 = MaterialHandle.fromBytes(byteArrayOf(1, 2))
    val m2 = MaterialHandle.fromBytes(byteArrayOf(3, 4))
    val s1 = bridge.createSession(m1)
    val s2 = bridge.createSession(m2)
    val failure = AtomicReference<Throwable?>()
    val t1 = Thread {
        try {
            bridge.decryptInPlace(s1, 0, byteArrayOf(1))
        } catch (t: Throwable) {
            failure.compareAndSet(null, t)
        }
    }
    val t2 = Thread {
        try {
            bridge.decryptInPlace(s2, 0, byteArrayOf(2))
        } catch (t: Throwable) {
            failure.compareAndSet(null, t)
        }
    }
    t1.start()
    t2.start()
    try {
        check(bothEntered.await(5L, TimeUnit.SECONDS)) { "Distinct sessions must execute concurrently" }
    } finally {
        releaseBoth.countDown()
        t1.join(5_000L)
        t2.join(5_000L)
        bridge.destroySession(s1)
        bridge.destroySession(s2)
        m1.clear()
        m2.clear()
    }
    check(!t1.isAlive) { "Concurrent worker t1 did not exit in time" }
    check(!t2.isAlive) { "Concurrent worker t2 did not exit in time" }
    failure.get()?.let { throw AssertionError("Concurrent session test failed", it) }

    // 2. 同会话 destroy 必须等待在途 decryptInPlace 结束
    val inProcess = CountDownLatch(1)
    val destroyerEntered = CountDownLatch(1)
    val allowProcessExit = CountDownLatch(1)
    val processFinished = AtomicInteger(0)
    val destroySawFinished = AtomicInteger(0)
    val serialOps = StubNativeBridgeOps(
        onCreate = { 10L },
        onProcess = { _, _, _ ->
            inProcess.countDown()
            check(allowProcessExit.await(5L, TimeUnit.SECONDS))
            processFinished.set(1)
            NativeBindings.STATUS_OK
        },
        onDestroy = {
            destroySawFinished.set(processFinished.get())
            NativeBindings.STATUS_OK
        },
    )
    val serialBridge = RustSessionBridge(serialOps)
    val m3 = MaterialHandle.fromBytes(byteArrayOf(9, 8))
    val s3 = serialBridge.createSession(m3)
    val serialFailure = AtomicReference<Throwable?>()
    val worker = Thread {
        try {
            serialBridge.decryptInPlace(s3, 0, byteArrayOf(5))
        } catch (t: Throwable) {
            serialFailure.compareAndSet(null, t)
        }
    }
    val destroyer = Thread {
        try {
            destroyerEntered.countDown()
            serialBridge.destroySession(s3)
        } catch (t: Throwable) {
            serialFailure.compareAndSet(null, t)
        }
    }
    worker.start()
    try {
        check(inProcess.await(5L, TimeUnit.SECONDS)) { "Timed out waiting for worker to enter process" }
        destroyer.start()
        check(destroyerEntered.await(5L, TimeUnit.SECONDS)) { "Timed out waiting for destroyer to start" }
        val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L)
        while (destroyer.state != Thread.State.BLOCKED &&
            destroyer.state != Thread.State.TERMINATED &&
            serialOps.destroyCalls.get() == 0 &&
            System.nanoTime() - deadlineNanos < 0L
        ) {
            Thread.yield()
        }
        check(destroyer.state == Thread.State.BLOCKED) {
            "destroySession thread must block on in-flight decryptInPlace, got state=${destroyer.state}"
        }
        check(serialOps.destroyCalls.get() == 0) { "destroySession must wait for in-flight decryptInPlace" }
    } finally {
        allowProcessExit.countDown()
        worker.join(5_000L)
        destroyer.join(5_000L)
        m3.clear()
    }
    check(!worker.isAlive) { "Same-session worker thread did not exit in time" }
    check(!destroyer.isAlive) { "Same-session destroyer thread did not exit in time" }
    serialFailure.get()?.let { throw AssertionError("Same-session serialization test failed", it) }
    check(serialOps.destroyCalls.get() == 1)
    check(destroySawFinished.get() == 1) { "Native destroy must run after decryptInPlace completes" }
}

private fun checkRustBlockTransformerFactory() {
    // 1. 生产工厂在缺少原生库时必须严格失败关闭为 StreamFailure(DECRYPTION)，不附原始异常。
    val productionFactory = RustBlockTransformerFactory()
    for (material in listOf(ByteArray(0), byteArrayOf(7, 11, 13))) {
        val err = runCatching { productionFactory.bind(material) }.exceptionOrNull()
        check(err is StreamFailure && err.kind == FailureKind.DECRYPTION && err.cause == null) {
            "Expected fail-closed StreamFailure(DECRYPTION), got $err"
        }
    }

    // 2. 注入受控桥后端：验证变换、失败清零缓冲区与幂等关闭。
    var failProcess = false
    val ops = StubNativeBridgeOps(
        onCreate = { 77L },
        onProcess = { _, offset, block ->
            if (failProcess) {
                NativeBindings.STATUS_PROCESSING_FAILED
            } else {
                for (i in block.indices) {
                    block[i] = (block[i].toInt() xor ((offset + i) and 0xFFL).toInt()).toByte()
                }
                NativeBindings.STATUS_OK
            }
        },
        onDestroy = { NativeBindings.STATUS_OK },
    )
    val factory = RustBlockTransformerFactory(RustSessionBridge(ops))
    val transformer = factory.bind(byteArrayOf(3, 5, 7))
    val data = byteArrayOf(0x11, 0x22, 0x33)
    transformer.transform(1L, data)
    transformer.transform(1L, data)
    check(data.contentEquals(byteArrayOf(0x11, 0x22, 0x33)))

    failProcess = true
    val badBuf = byteArrayOf(0x55, 0x66)
    val procErr = runCatching { transformer.transform(0L, badBuf) }.exceptionOrNull()
    check(procErr is StreamFailure && procErr.kind == FailureKind.DECRYPTION && procErr.cause == null)
    check(badBuf.all { it == 0.toByte() }) { "Failed transform buffer must be zeroized" }
    check(ops.destroyCalls.get() == 1) { "PROCESSING_FAILED must destroy session" }

    // 销毁后幂等关闭且拒绝后续变换
    transformer.close()
    transformer.close()
    check(ops.destroyCalls.get() == 1)
    val afterClose = runCatching { transformer.transform(0L, byteArrayOf(1)) }.exceptionOrNull()
    check(afterClose is StreamFailure && afterClose.kind == FailureKind.DECRYPTION)
}

fun main() {
    checkFakeContract()
    checkRustBridgeMissingLibrary()
    checkRustBridgeStatusMappingAndZeroize()
    checkRustBridgeDestroyFailureRecovery()
    checkRustBridgeConcurrency()
    checkRustBlockTransformerFactory()
}
