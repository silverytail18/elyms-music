// SPDX-License-Identifier: GPL-3.0-or-later
package my.elyms.music.rustbridge.fake

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import my.elyms.music.rustbridge.BridgeError
import my.elyms.music.rustbridge.BridgeFailure
import my.elyms.music.rustbridge.MaterialHandle
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure
import my.elyms.music.rustbridge.NativeBindings
import my.elyms.music.rustbridge.NativeBridgeOps
import my.elyms.music.rustbridge.NativeLoginBindings
import my.elyms.music.rustbridge.NativeLoginOps
import my.elyms.music.rustbridge.RustBlockTransformerFactory
import my.elyms.music.rustbridge.RustLoginBridge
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

private fun expectLogin(
    reason: LoginBridgeError,
    expectedStatusCode: Long? = null,
    action: () -> Unit,
): LoginBridgeFailure {
    try {
        action()
        error("Expected LoginBridgeFailure($reason)")
    } catch (failure: LoginBridgeFailure) {
        check(failure.reason == reason) { "Expected $reason, got ${failure.reason}" }
        check(failure.cause == null) { "LoginBridgeFailure must not attach raw cause" }
        check(failure.message == reason.name) { "LoginBridgeFailure message must match enum name" }
        if (expectedStatusCode != null) {
            check(failure.statusCode == expectedStatusCode) {
                "Expected statusCode=$expectedStatusCode, got ${failure.statusCode}"
            }
        }
        return failure
    }
}

private class StubNativeLoginOps(
    override var isAvailable: Boolean = true,
    var onCreateAttempt: () -> Long = { 1L },
    var onCancelAttempt: (Long) -> Long = { NativeLoginBindings.STATUS_OK },
    var onDestroyAttempt: (Long) -> Long = { NativeLoginBindings.STATUS_OK },
    var onPollEvents: (Long) -> String = { "[]" },
    var onLastError: (Long) -> String = { "" },
    var onOAuthAuthorizeUrl: (String) -> String = { state ->
        "https://graph.qq.com/oauth2.0/authorize?display=mobile&state=$state"
    },
    var onOAuthCallbackContract: () -> String = {
        """{"host":"y.qq.com","path":"/portal/wx_redirect.html","loginType":"1","surl":"https://y.qq.com/","urlPrefix":"https://y.qq.com/portal/wx_redirect.html"}"""
    },
    var onMobileQrLaunchUrl: (String) -> String = { id ->
        "https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=$id"
    },
    var onMobileQrCreate: (Long) -> String = { "" },
    var onMobileQrRun: (Long, Long) -> Long = { _, _ -> NativeLoginBindings.STATUS_PROTOCOL },
    var onDesktopQrCreate: (Long) -> String = { "" },
    var onDesktopQrPoll: (Long) -> String = { "" },
    var onOAuthExchange: (Long, String, String, Long) -> String = { _, _, _, _ -> "" },
    var onRefresh: (String) -> String = { "" },
    var onCheckExpired: (String) -> Long = { NativeLoginBindings.STATUS_PROTOCOL },
    var onLogout: (String) -> Long = { NativeLoginBindings.STATUS_PROTOCOL },
) : NativeLoginOps {
    val createCalls = AtomicInteger(0)
    val cancelCalls = AtomicInteger(0)
    val destroyCalls = AtomicInteger(0)

    override fun loginAttemptCreate(): Long {
        createCalls.incrementAndGet()
        return onCreateAttempt()
    }

    override fun loginAttemptCancel(attempt: Long): Long {
        cancelCalls.incrementAndGet()
        return onCancelAttempt(attempt)
    }

    override fun loginAttemptDestroy(attempt: Long): Long {
        destroyCalls.incrementAndGet()
        return onDestroyAttempt(attempt)
    }

    override fun loginPollEvents(attempt: Long): String = onPollEvents(attempt)

    override fun loginLastError(attempt: Long): String = onLastError(attempt)

    override fun loginOAuthAuthorizeUrl(stateHex32: String): String =
        onOAuthAuthorizeUrl(stateHex32)

    override fun loginOAuthCallbackContract(): String = onOAuthCallbackContract()

    override fun loginMobileQrLaunchUrl(qrcodeId: String): String =
        onMobileQrLaunchUrl(qrcodeId)

    override fun loginMobileQrCreate(attempt: Long): String = onMobileQrCreate(attempt)

    override fun loginMobileQrRun(attempt: Long, timeoutMs: Long): Long =
        onMobileQrRun(attempt, timeoutMs)

    override fun loginDesktopQrCreate(attempt: Long): String = onDesktopQrCreate(attempt)

    override fun loginDesktopQrPoll(attempt: Long): String = onDesktopQrPoll(attempt)

    override fun loginOAuthExchange(
        attempt: Long,
        code: String,
        cookieHeader: String,
        nowMs: Long,
    ): String = onOAuthExchange(attempt, code, cookieHeader, nowMs)

    override fun loginRefresh(credentialJson: String): String = onRefresh(credentialJson)

    override fun loginCheckExpired(credentialJson: String): Long =
        onCheckExpired(credentialJson)

    override fun loginLogout(credentialJson: String): Long = onLogout(credentialJson)
}

private fun checkLoginBridgeMissingLibrary() {
    // JVM 单元测试环境未注入 libelyms_bridge，登录门面必须显式报告 UNAVAILABLE，不崩溃、不假装可登。
    check(!NativeLoginBindings.isAvailable) {
        "Expected NativeLoginBindings.isAvailable to be false without native library"
    }
    val production = RustLoginBridge()
    check(!production.isAvailable) { "Production RustLoginBridge must report isAvailable=false" }

    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.createAttempt()
    }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.lastErrorJson(null)
    }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.buildOAuthAuthorizeUrl("0123456789abcdef0123456789abcdef")
    }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.oauthCallbackContractJson()
    }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.buildMobileQrLaunchUrl("qr_1")
    }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.refreshCredentialJson("{}")
    }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.checkExpired("{}")
    }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        production.logout("{}")
    }
    // null 销毁为空操作，不崩溃
    production.destroyAttempt(null)
}

private fun checkLoginBridgeStatusCodeMapping() {
    val ops = StubNativeLoginOps()
    val bridge = RustLoginBridge(ops)

    // 全段登录状态码 -10..-17 与未知码（fail-closed 到 PROTOCOL）
    val statusCases = listOf(
        NativeLoginBindings.STATUS_NETWORK to LoginBridgeError.NETWORK,
        NativeLoginBindings.STATUS_CREDENTIAL_EXPIRED to LoginBridgeError.CREDENTIAL_EXPIRED,
        NativeLoginBindings.STATUS_CREDENTIAL_REFRESH to LoginBridgeError.CREDENTIAL_REFRESH,
        NativeLoginBindings.STATUS_LOGIN_BUSINESS to LoginBridgeError.LOGIN_BUSINESS,
        NativeLoginBindings.STATUS_QR_FLOW to LoginBridgeError.QR_FLOW,
        NativeLoginBindings.STATUS_CANCELLED to LoginBridgeError.CANCELLED,
        NativeLoginBindings.STATUS_PROTOCOL to LoginBridgeError.PROTOCOL,
        NativeLoginBindings.STATUS_UNAVAILABLE to LoginBridgeError.UNAVAILABLE,
        -99L to LoginBridgeError.PROTOCOL,
        0L to LoginBridgeError.PROTOCOL,
    )
    for ((code, expected) in statusCases) {
        ops.onCreateAttempt = { code }
        expectLogin(expected, code) { bridge.createAttempt() }
    }

    // 底层 LinkageError / SecurityException 收敛为 UNAVAILABLE，RuntimeException 收敛为 PROTOCOL
    ops.onCreateAttempt = { throw UnsatisfiedLinkError("missing login symbol") }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        bridge.createAttempt()
    }
    ops.onCreateAttempt = { throw SecurityException("load denied") }
    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        bridge.createAttempt()
    }
    ops.onCreateAttempt = { throw IllegalStateException("internal fault") }
    expectLogin(LoginBridgeError.PROTOCOL, NativeLoginBindings.STATUS_PROTOCOL) {
        bridge.createAttempt()
    }

    // checkExpired 语义：0=存活(false)、1=过期(true)、负码=对应错误、未知正码=PROTOCOL
    ops.onCheckExpired = { NativeLoginBindings.STATUS_CHECK_ALIVE }
    check(!bridge.checkExpired("{}"))
    ops.onCheckExpired = { NativeLoginBindings.STATUS_CHECK_EXPIRED }
    check(bridge.checkExpired("{}"))
    ops.onCheckExpired = { NativeLoginBindings.STATUS_NETWORK }
    expectLogin(LoginBridgeError.NETWORK, NativeLoginBindings.STATUS_NETWORK) {
        bridge.checkExpired("{}")
    }
    ops.onCheckExpired = { 2L }
    expectLogin(LoginBridgeError.PROTOCOL, 2L) { bridge.checkExpired("{}") }

    // logout 语义：0=OK、负码=对应错误
    ops.onLogout = { NativeLoginBindings.STATUS_OK }
    bridge.logout("{}")
    ops.onLogout = { NativeLoginBindings.STATUS_CREDENTIAL_EXPIRED }
    expectLogin(LoginBridgeError.CREDENTIAL_EXPIRED, NativeLoginBindings.STATUS_CREDENTIAL_EXPIRED) {
        bridge.logout("{}")
    }
}

private fun checkLoginBridgeErrorJsonCategoryMapping() {
    val ops = StubNativeLoginOps(onCreateAttempt = { 7L })
    val bridge = RustLoginBridge(ops)
    val attempt = bridge.createAttempt()

    val categoryCases = listOf(
        """{"category":"network","code":-10,"retryable":true,"message":"timeout"}""" to (LoginBridgeError.NETWORK to -10L),
        """{"category":"credential_expired","code":1000,"retryable":false,"message":"expired"}""" to (LoginBridgeError.CREDENTIAL_EXPIRED to 1000L),
        """{"category":"credential_refresh","code":-12,"retryable":false,"message":"refresh failed"}""" to (LoginBridgeError.CREDENTIAL_REFRESH to -12L),
        """{"category":"login_business","code":20277,"retryable":false,"message":"restricted"}""" to (LoginBridgeError.LOGIN_BUSINESS to 20277L),
        """{"category":"qr_flow","code":-14,"reason":"refused","retryable":false,"message":"refused"}""" to (LoginBridgeError.QR_FLOW to -14L),
        """{"category":"cancelled","code":-15,"retryable":false,"message":"cancelled"}""" to (LoginBridgeError.CANCELLED to -15L),
        """{"category":"protocol","code":-16,"retryable":false,"message":"协议错误"}""" to (LoginBridgeError.PROTOCOL to -16L),
        """{"category":"unavailable","code":-17,"retryable":false,"message":"runtime unavailable"}""" to (LoginBridgeError.UNAVAILABLE to -17L),
        """{"category":"unknown_future","retryable":false,"message":"x"}""" to (LoginBridgeError.PROTOCOL to -16L),
        "" to (LoginBridgeError.PROTOCOL to -16L),
    )
    for ((json, expected) in categoryCases) {
        ops.onMobileQrCreate = { "" }
        ops.onLastError = { json }
        val failure = expectLogin(expected.first, expected.second) {
            bridge.createMobileQrJson(attempt)
        }
        check(failure.errorJson == json.ifEmpty { null })
    }

    bridge.destroyAttempt(attempt)
}

private fun checkLoginBridgeAttemptLifecycleAndPureConstructors() {
    val nextId = AtomicInteger(0)
    val ops = StubNativeLoginOps(
        onCreateAttempt = { nextId.incrementAndGet().toLong() },
    )
    val bridge = RustLoginBridge(ops)

    // 纯构造三件直通
    val state = "0123456789abcdef0123456789abcdef"
    check(bridge.buildOAuthAuthorizeUrl(state).contains(state))
    check(bridge.oauthCallbackContractJson().contains("wx_redirect.html"))
    check(bridge.buildMobileQrLaunchUrl("qr_99").contains("qrcode_id=qr_99"))

    // 句柄不泄露编号
    val attempt = bridge.createAttempt()
    check(attempt.toString() == "LoginAttemptHandle")
    check(bridge.pollEventsJson(attempt) == "[]")

    bridge.cancelAttempt(attempt)
    check(ops.cancelCalls.get() == 1)

    // 销毁失败保留重试能力且立即禁止后续调用
    ops.onDestroyAttempt = { NativeLoginBindings.STATUS_PROTOCOL }
    expectLogin(LoginBridgeError.PROTOCOL, NativeLoginBindings.STATUS_PROTOCOL) {
        bridge.destroyAttempt(attempt)
    }
    expectLogin(LoginBridgeError.PROTOCOL, NativeLoginBindings.STATUS_PROTOCOL) {
        bridge.pollEventsJson(attempt)
    }

    ops.onDestroyAttempt = { NativeLoginBindings.STATUS_OK }
    bridge.destroyAttempt(attempt)
    bridge.destroyAttempt(attempt) // 确认释放后幂等
    check(ops.destroyCalls.get() == 2)

    // 外来句柄被拒绝且不触达后端
    val otherBridge = RustLoginBridge(ops)
    val foreign = otherBridge.createAttempt()
    otherBridge.destroyAttempt(attempt) // 无效句柄为空操作
    expectLogin(LoginBridgeError.PROTOCOL, NativeLoginBindings.STATUS_PROTOCOL) {
        bridge.cancelAttempt(foreign)
    }
    otherBridge.destroyAttempt(foreign)
}

private fun checkLoginAndDecryptFaultDomainIsolation() {
    // 登录不可用不影响受控解密桥（两域状态码与错误类型各自独立）
    val decryptOps = StubNativeBridgeOps(isAvailable = true, onCreate = { 42L })
    val decryptBridge = RustSessionBridge(decryptOps)
    val loginOps = StubNativeLoginOps(isAvailable = false)
    val loginBridge = RustLoginBridge(loginOps)

    expectLogin(LoginBridgeError.UNAVAILABLE, NativeLoginBindings.STATUS_UNAVAILABLE) {
        loginBridge.createAttempt()
    }
    val mat = MaterialHandle.fromBytes(byteArrayOf(1, 2, 3, 4))
    val session = decryptBridge.createSession(mat)
    try {
        val block = byteArrayOf(9, 8, 7)
        decryptBridge.decryptInPlace(session, 0L, block)
    } finally {
        decryptBridge.destroySession(session)
        mat.clear()
    }
}

private fun checkDesktopQrCreateAndPoll() {
    val create = """{"imagePngBase64":"iVBORw0KGgo=","mime":"image/png","expiresAtMs":120000}"""
    val ops = StubNativeLoginOps(onDesktopQrCreate = { id -> check(id == 1L); create })
    val bridge = RustLoginBridge(ops)
    val attempt = bridge.createAttempt()
    check(bridge.createDesktopQrJson(attempt) == create)
    for (status in listOf("WaitingScan", "WaitingConfirm", "Expired", "Rejected", "Confirmed")) {
        val extra = if (status == "Confirmed") ""","session":{"musicid":7,"login_type":2}""" else ""
        val reply = """{"status":"$status"$extra}"""
        ops.onDesktopQrPoll = { id -> check(id == 1L); reply }
        check(bridge.pollDesktopQrJson(attempt) == reply)
    }
    ops.onDesktopQrPoll = { "" }
    ops.onLastError = { id -> check(id == 1L); """{"category":"cancelled","code":-15}""" }
    expectLogin(LoginBridgeError.CANCELLED, -15) { bridge.pollDesktopQrJson(attempt) }
    bridge.destroyAttempt(attempt)
    expectLogin(LoginBridgeError.PROTOCOL, -16) { bridge.createDesktopQrJson(attempt) }
}

private fun checkServerLogout() {
    val input = """{"musicid":7}"""
    val ops = StubNativeLoginOps(onLogout = { check(it == input); 0L })
    val bridge = RustLoginBridge(ops)
    bridge.logout(input)
    val error = """{"category":"login_business","code":20279,"retryable":false}"""
    ops.onLogout = { -13L }
    ops.onLastError = { id -> check(id == 0L); error }
    check(expectLogin(LoginBridgeError.LOGIN_BUSINESS, -13) { bridge.logout(input) }.errorJson == error)
}

private fun checkOAuthExchange() {
    val reply = """{"credential":{"musicid":7,"login_type":2},"cookieHeader":"fixture=v","expiresAtMs":1700086400000}"""
    val ops = StubNativeLoginOps(onOAuthExchange = { id, code, cookies, now ->
        check(id == 1L && code == "test+code" && cookies == "fixture=v" && now == 1700000000000L)
        reply
    })
    val bridge = RustLoginBridge(ops)
    val attempt = bridge.createAttempt()
    fun exchange() = bridge.exchangeOAuthCodeJson(attempt, "test+code", "fixture=v", 1700000000000L)
    check(exchange() == reply)
    ops.onOAuthExchange = { _, _, _, _ -> "" }
    for ((reason, code) in listOf(
        LoginBridgeError.PROTOCOL to -16L, LoginBridgeError.CREDENTIAL_EXPIRED to -11L,
        LoginBridgeError.CREDENTIAL_EXPIRED to 104401L, LoginBridgeError.CANCELLED to -15L,
        LoginBridgeError.LOGIN_BUSINESS to 20279L, LoginBridgeError.NETWORK to -10L,
    )) {
        val error = """{"category":"${reason.name.lowercase()}","code":$code,"retryable":false}"""
        ops.onLastError = { id -> check(id == 1L); error }
        check(expectLogin(reason, code) { exchange() }.errorJson == error)
    }
    bridge.destroyAttempt(attempt)
    expectLogin(LoginBridgeError.PROTOCOL, -16L) { exchange() }
}

private fun checkMobileQrCreate() {
    val ops = StubNativeLoginOps(onMobileQrCreate = { id ->
        check(id == 1L)
        """{"qrcodeId":"test","imagePngBase64":"iVBORw0KGgo=","mime":"image/png"}"""
    })
    val bridge = RustLoginBridge(ops)
    val attempt = bridge.createAttempt()
    val json = bridge.createMobileQrJson(attempt)
    val fields = Regex(""""(\w+)":"([^"]+)"""").findAll(json).associate { it.groupValues[1] to it.groupValues[2] }
    check(fields["mime"] == "image/png" && fields["qrcodeId"] == "test")
    check(java.util.Base64.getDecoder().decode(fields.getValue("imagePngBase64")).size == 8)
    bridge.destroyAttempt(attempt)
}

private fun checkMobileQrRunStatus() {
    val ops = StubNativeLoginOps()
    val bridge = RustLoginBridge(ops)
    val attempt = bridge.createAttempt()
    for (status in listOf(0L, -10L, -13L, -14L, -15L, -16L, -17L)) {
        ops.onMobileQrRun = { id, timeout ->
            check(id == 1L && timeout == 180_000L)
            status
        }
        if (status == 0L) bridge.runMobileQr(attempt, 180_000L)
        else expectLogin(RustLoginBridge.mapStatusCode(status), status) {
            bridge.runMobileQr(attempt, 180_000L)
        }
    }
    bridge.destroyAttempt(attempt)
}

private fun checkMobileQrConcurrentDrainAndCancel() {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val batch = """[{"type":"scanned"},{"type":"exchanging"},{"type":"exchanged","credential":{"musicid":7,"login_type":2}}]"""
    val queue = AtomicReference(batch)
    val bridge = RustLoginBridge(StubNativeLoginOps(
        onMobileQrRun = { _, _ ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            -15L
        },
        onPollEvents = { queue.getAndSet("[]") },
        onCancelAttempt = { release.countDown(); 0L },
    ))
    val attempt = bridge.createAttempt()
    val task = java.util.concurrent.FutureTask {
        expectLogin(LoginBridgeError.CANCELLED, -15L) { bridge.runMobileQr(attempt, 1000L) }
    }
    Thread(task).start()
    check(entered.await(5, TimeUnit.SECONDS))
    check(bridge.pollEventsJson(attempt) == batch)
    check(bridge.pollEventsJson(attempt) == "[]")
    bridge.cancelAttempt(attempt)
    task.get(5, TimeUnit.SECONDS)
    bridge.destroyAttempt(attempt)
}

fun main() {
    checkFakeContract()
    checkRustBridgeMissingLibrary()
    checkRustBridgeStatusMappingAndZeroize()
    checkRustBridgeDestroyFailureRecovery()
    checkRustBridgeConcurrency()
    checkRustBlockTransformerFactory()
    checkLoginBridgeMissingLibrary()
    checkLoginBridgeStatusCodeMapping()
    checkLoginBridgeErrorJsonCategoryMapping()
    checkLoginBridgeAttemptLifecycleAndPureConstructors()
    checkLoginAndDecryptFaultDomainIsolation()
    checkOAuthExchange()
    checkDesktopQrCreateAndPoll()
    checkServerLogout()
    checkMobileQrCreate()
    checkMobileQrRunStatus()
    checkMobileQrConcurrentDrainAndCancel()
    println("BridgeChecks OK: 17 checks passed (6 decrypt + 11 login)")
}
