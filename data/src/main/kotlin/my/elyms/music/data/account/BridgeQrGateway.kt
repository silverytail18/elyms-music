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
import my.elyms.music.domain.LoginIssue
import my.elyms.music.rustbridge.LoginAttemptHandle
import my.elyms.music.rustbridge.LoginBridge
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure

internal class MobileExchangeFailure(val issue: LoginIssue, val code: Long?) : Exception()

/** 每个状态机尝试独占原生句柄。只有 execute 协程读写本次尝试的事件与候选。 */
internal class BridgeQrGateway(
    private val bridge: LoginBridge,
    private val io: CoroutineDispatcher,
    private val now: () -> Long,
    private val limitMs: Long,
) : QrGateway {
    @Serializable private class Image(val qrcodeId: String, val imagePngBase64: String, val mime: String)
    @Serializable private class Event(val type: String, val code: Long? = null, val credential: JsonObject? = null)

    private class Attempt(val handle: LoginAttemptHandle, val deadline: Long) {
        var run: Deferred<Result<Unit>>? = null
        val pending = ArrayDeque<Event>()
        var subscribed = false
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
        val raw = qrCall(io) { bridge.createMobileQrJson(attempt.handle) }
        val image = wire.decodeFromString<Image>(raw)
        val challenge = Challenge(
            checkedQrImage(image.imagePngBase64, image.mime, image.qrcodeId),
            launchUrl = bridge.buildMobileQrLaunchUrl(image.qrcodeId),
            awaitSubscription = true
        )
        attempt.run = subscribe(attempt)
        return challenge
    }

    private suspend fun subscribe(attempt: Attempt) =
        CoroutineScope(currentCoroutineContext()).async(io) {
            runCatching {
                val remaining = attempt.deadline - now()
                check(remaining > 0)
                bridge.runMobileQr(attempt.handle, remaining)
            }
        }

    override suspend fun poll(attemptId: String, subscription: QrRequests.Subscription): QrEvent? {
        val attempt = checkNotNull(attempts[attemptId])
        val run = attempt.run ?: subscribe(attempt).also { attempt.run = it }

        // 先取完成标志再抽干，防止最后一批入队恰好落在空读与任务返回之间。
        val finished = run.isCompleted
        if (attempt.pending.isEmpty()) {
            val events = wire.decodeFromString<List<Event>>(bridge.pollEventsJson(attempt.handle))
            attempt.pending.addAll(events)
            if (finished && events.isEmpty()) return failed(attemptId, attempt, null)
        }
        while (attempt.pending.isNotEmpty()) {
            val event = attempt.pending.removeFirst()
            when (event.type) {
                "connected" -> continue
                "subscribed" -> {
                    attempt.subscribed = true
                    // 同批已有扫码或终态时直接处理，避免短暂放行失效的深链。
                    if (attempt.pending.isEmpty() && !finished) return QrEvent(attemptId, "waiting")
                }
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
                "refused" -> return QrEvent(attemptId, "refused")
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
        val businessCode = code?.takeIf { it > 0 } ?: details?.code ?: failure?.statusCode
        checkLoginStop(businessCode)
        when (failure?.reason) {
            LoginBridgeError.UNAVAILABLE -> throw failure
            LoginBridgeError.CANCELLED -> return QrEvent(id, "canceled")
            LoginBridgeError.NETWORK -> {
                // 只重试尚未成功的订阅。单播授权无法保证补发，已订阅或换票后须显式新开。
                if (!attempt.subscribed && !attempt.exchanging && details?.retryable == true) {
                    attempt.run = null
                    throw IOException("扫码连接中断")
                }
            }
            else -> Unit
        }
        val eventCode = businessCode?.takeIf {
            it in 1L..Int.MAX_VALUE.toLong() &&
                (failure == null || failure.reason == LoginBridgeError.LOGIN_BUSINESS || failure.reason == LoginBridgeError.QR_FLOW)
        }?.toInt()
        if (attempt.exchanging) {
            // 仅换票开始后、交付候选前标记换票失败。过期、拒绝与取消仍走原有终态。
            val issue = when {
                eventCode != null -> businessIssue(eventCode.toLong())
                failure != null -> failure.loginIssue()
                else -> LoginIssue.Unsuccessful
            }
            when (issue) {
                null, LoginIssue.Refused, LoginIssue.QrExpired, LoginIssue.Expired -> Unit
                else -> {
                    // failed 事件和错误槽还会复用 JNI 负状态码。无独立错误码时只显示固定提示。
                    val serverCode = listOfNotNull(code, details?.code, failure?.statusCode)
                        .firstOrNull { it != 0L && it !in -17L..-10L }
                    throw MobileExchangeFailure(issue, serverCode)
                }
            }
        }
        if (eventCode != null) return QrEvent(id, "error", code = eventCode)
        throw failure ?: LoginBridgeFailure(LoginBridgeError.LOGIN_BUSINESS, -13)
    }

    override suspend fun exchange(attemptId: String, request: Request<QrExchange>?): Candidate {
        check(request == null)
        val attempt = checkNotNull(attempts[attemptId])
        val credential = checkNotNull(attempt.credential)
        attempt.credential = null
        return qrCandidate(credential)
    }

    override fun close(attemptId: String) {
        val attempt = attempts.remove(attemptId) ?: return
        attempt.pending.clear()
        attempt.credential = null
        bridge.releaseQr(attempt.handle)
    }
}

// 挂起等待期间可取消，execute 的 finally 能在阻塞 JNI 返回前中止任务。
internal suspend fun qrCall(io: CoroutineDispatcher, call: () -> String): String {
    val result = CoroutineScope(currentCoroutineContext()).async(io) { runCatching(call) }.await()
    currentCoroutineContext().ensureActive()
    return result.getOrElse { failure ->
        if (failure is LoginBridgeFailure) checkLoginStop(failure.details()?.code ?: failure.statusCode)
        throw failure
    }
}

private val PNG_HEADER = byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)

internal fun checkedQrImage(base64: String, mime: String, id: String): QrImage {
    require(mime == "image/png" && id.isNotBlank())
    val bytes = Base64.getDecoder().decode(base64)
    try {
        require(bytes.size >= PNG_HEADER.size && PNG_HEADER.indices.all { bytes[it] == PNG_HEADER[it] })
    } finally {
        bytes.fill(0)
    }
    return QrImage(base64, id)
}

internal fun qrCandidate(credential: JsonObject): Candidate {
    val session = SessionCredentialCodec.fromCredentialJson(credential.toString())
    require(session.str_musicid?.toLongOrNull() == session.musicid)
    return Candidate(session.musicid.toString(), encodeStoredSession(session))
}

internal fun LoginBridge.releaseQr(handle: LoginAttemptHandle) {
    try {
        cancelAttempt(handle)
    } catch (_: LoginBridgeFailure) {
        // 部分符号缺失时仍须尝试销毁，不能覆盖原本的不可用终态。
    } finally {
        try {
            destroyAttempt(handle)
        } catch (_: LoginBridgeFailure) {
            // 句柄已由门面撤销，禁止再用于后续扫码。
        }
    }
}
