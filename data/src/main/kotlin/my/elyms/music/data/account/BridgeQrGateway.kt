package my.elyms.music.data.account

import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import my.elyms.music.data.protocol.*
import my.elyms.music.rustbridge.LoginAttemptHandle
import my.elyms.music.rustbridge.LoginBridge
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure

/** 每个状态机尝试独占原生句柄。只有 execute 协程读写本次尝试的事件与候选。 */
internal class BridgeQrGateway(
    private val bridge: LoginBridge,
    private val io: CoroutineDispatcher,
    private val now: () -> Long,
    private val limitMs: Long,
) : QrGateway {
    @Serializable private class Image(val qrcodeId: String, val imagePngBase64: String, val mime: String)
    @Serializable private class Event(val type: String, val code: Long? = null, val credential: JsonObject? = null)
    @Serializable private class Failure(val code: Long? = null, val retryable: Boolean = false)

    private class Attempt(val handle: LoginAttemptHandle, val deadline: Long) {
        var run: Deferred<Result<Unit>>? = null
        val pending = ArrayDeque<Event>()
        var exchanging = false
        var credential: JsonObject? = null
    }

    private val attempts = ConcurrentHashMap<String, Attempt>()

    override suspend fun create(attemptId: String): Challenge {
        if (!bridge.isAvailable) throw LoginBridgeFailure(LoginBridgeError.UNAVAILABLE, -17L)
        val deadline = now() + limitMs
        val attempt = withContext(io) {
            Attempt(bridge.createAttempt(), deadline).also { attempts[attemptId] = it }
        }
        // 挂起等待期间可取消，execute 的 finally 能在阻塞 JNI 返回前中止任务。
        val result = CoroutineScope(currentCoroutineContext()).async(io) {
            runCatching { bridge.createMobileQrJson(attempt.handle) }
        }.await()
        val raw = result.getOrElse { failure ->
            if (failure is LoginBridgeFailure) checkStop(failure.details()?.code)
            throw failure
        }
        val image = wire.decodeFromString<Image>(raw)
        require(image.mime == "image/png" && image.qrcodeId.isNotBlank())
        val bytes = Base64.getDecoder().decode(image.imagePngBase64)
        try {
            require(bytes.size >= PNG_HEADER.size && PNG_HEADER.indices.all { bytes[it] == PNG_HEADER[it] })
        } finally {
            bytes.fill(0)
        }
        return Challenge(
            QrImage(image.imagePngBase64, image.qrcodeId),
            launchUrl = bridge.buildMobileQrLaunchUrl(image.qrcodeId)
        )
    }

    override suspend fun poll(attemptId: String, subscription: QrRequests.Subscription): QrEvent? {
        val attempt = checkNotNull(attempts[attemptId])
        val run = attempt.run ?: CoroutineScope(currentCoroutineContext()).async(io) {
            runCatching {
                val remaining = attempt.deadline - now()
                check(remaining > 0)
                bridge.runMobileQr(attempt.handle, remaining)
            }
        }.also { attempt.run = it }

        if (attempt.pending.isEmpty()) {
            // 先取完成标志再抽干，防止最后一批入队恰好落在空读与任务返回之间。
            val finished = run.isCompleted
            val events = wire.decodeFromString<List<Event>>(bridge.pollEventsJson(attempt.handle))
            attempt.pending.addAll(events)
            if (finished && events.isEmpty()) return failed(attemptId, attempt, null)
        }
        while (attempt.pending.isNotEmpty()) {
            val event = attempt.pending.removeFirst()
            when (event.type) {
                "connected", "subscribed" -> continue
                "scanned" -> return QrEvent(attemptId, "scanned")
                "exchanging" -> {
                    attempt.exchanging = true
                    return QrEvent(attemptId, "exchanging")
                }
                "exchanged" -> {
                    run.await().getOrThrow()
                    currentCoroutineContext().ensureActive()
                    attempt.credential = checkNotNull(event.credential)
                    return QrEvent(attemptId, "exchanged")
                }
                "refused" -> return QrEvent(attemptId, "canceled")
                "expired" -> return QrEvent(attemptId, "timeout")
                "failed" -> return failed(attemptId, attempt, event.code)
                else -> error("未知扫码事件")
            }
        }
        return null
    }

    private suspend fun failed(id: String, attempt: Attempt, code: Long?): QrEvent {
        val error = checkNotNull(attempt.run).await().exceptionOrNull()
        if (error != null && error !is LoginBridgeFailure) throw error
        val failure = error as? LoginBridgeFailure
        val details = failure?.details()
        val businessCode = code ?: details?.code
        checkStop(businessCode)
        when (failure?.reason) {
            LoginBridgeError.UNAVAILABLE -> throw failure
            LoginBridgeError.CREDENTIAL_EXPIRED -> return QrEvent(id, "timeout")
            LoginBridgeError.CANCELLED -> return QrEvent(id, "canceled")
            LoginBridgeError.NETWORK -> {
                // 仅由机器决定下次 poll 是否重订。换票属于写操作，绝不重放。
                if (!attempt.exchanging && details?.retryable == true) {
                    attempt.run = null
                    throw IOException("扫码连接中断")
                }
            }
            else -> Unit
        }
        return QrEvent(id, "error", code = businessCode?.toInt() ?: 0)
    }

    private fun LoginBridgeFailure.details() = errorJson?.let { wire.decodeFromString<Failure>(it) }

    private fun checkStop(code: Long?) {
        when (code) {
            429L, 2001L -> throw AuthStopped(StopReason.RATE_LIMIT)
            451L -> throw AuthStopped(StopReason.REGION)
        }
        if (classify(Operation.LOGIN, Layer.DATA, code?.toInt()) == ResultKind.ChallengeStopped) {
            throw AuthStopped(StopReason.CHALLENGE)
        }
    }

    override suspend fun exchange(attemptId: String, request: Request<QrExchange>?): Candidate {
        check(request == null)
        val attempt = checkNotNull(attempts[attemptId])
        val credential = checkNotNull(attempt.credential)
        attempt.credential = null
        val session = SessionCredentialCodec.fromCredentialJson(credential.toString())
        return Candidate(session.musicid.toString(), encodeStoredSession(session))
    }

    override fun close(attemptId: String) {
        val attempt = attempts.remove(attemptId) ?: return
        attempt.pending.clear()
        attempt.credential = null
        try {
            bridge.cancelAttempt(attempt.handle)
        } catch (_: LoginBridgeFailure) {
            // 部分符号缺失时仍须尝试销毁，不能覆盖原本的不可用终态。
        } finally {
            try {
                bridge.destroyAttempt(attempt.handle)
            } catch (_: LoginBridgeFailure) {
                // 句柄已由门面撤销，禁止再用于后续扫码。
            }
        }
    }

    private companion object {
        val PNG_HEADER = byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)
    }
}
