package my.elyms.music.data.account

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import my.elyms.music.data.protocol.*
import my.elyms.music.rustbridge.LoginAttemptHandle
import my.elyms.music.rustbridge.LoginBridge
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure

// 钉版 PollInterval 默认值。首次退避为默认间隔，第二次起达到两倍上限。
internal fun desktopPollDelayMs(scanned: Boolean, consecutiveErrors: Int): Long = when {
    consecutiveErrors >= 2 -> 3_000L
    consecutiveErrors == 1 -> 1_500L
    scanned -> 750L
    else -> 1_500L
}

internal class DesktopQrGateway(
    private val bridge: LoginBridge,
    private val io: CoroutineDispatcher,
    private val now: () -> Long,
    private val nowEpochMs: () -> Long,
) : QrGateway {
    @Serializable private class Image(val imagePngBase64: String, val mime: String, val expiresAtMs: Long)
    @Serializable private class Poll(val status: String, val session: JsonObject? = null)

    private class Attempt(val handle: LoginAttemptHandle) {
        var scanned = false
        var errors = 0
        var credential: JsonObject? = null
    }

    private val attempts = ConcurrentHashMap<String, Attempt>()

    override suspend fun create(attemptId: String): Challenge {
        if (!bridge.isAvailable) throw LoginBridgeFailure(LoginBridgeError.UNAVAILABLE, -17L)
        val attempt = withContext(io) {
            Attempt(bridge.createAttempt()).also { attempts[attemptId] = it }
        }
        val raw = qrCall(io) { bridge.createDesktopQrJson(attempt.handle) }
        val image = wire.decodeFromString<Image>(raw)
        // 只在出码时换算一次，此后与移动扫码共用单调时钟和整单期限。
        val remaining = (image.expiresAtMs - nowEpochMs()).coerceIn(0L, 180_000L)
        return Challenge(
            checkedQrImage(image.imagePngBase64, image.mime, attemptId),
            deadlineMs = now() + remaining
        )
    }

    override fun pollDelayMs(attemptId: String, spec: PollSpec): Long {
        val attempt = checkNotNull(attempts[attemptId])
        return desktopPollDelayMs(attempt.scanned, attempt.errors)
    }

    override suspend fun poll(attemptId: String, subscription: QrRequests.Subscription): QrEvent? {
        val attempt = checkNotNull(attempts[attemptId])
        val raw = try {
            qrCall(io) { bridge.pollDesktopQrJson(attempt.handle) }
        } catch (failure: LoginBridgeFailure) {
            when (failure.reason) {
                LoginBridgeError.CREDENTIAL_EXPIRED -> return QrEvent(attemptId, "timeout")
                LoginBridgeError.CANCELLED -> return QrEvent(attemptId, "canceled")
                LoginBridgeError.NETWORK -> if (failure.details()?.retryable == true) {
                    attempt.errors++
                    return null
                }
                else -> Unit
            }
            throw failure
        }
        val poll = wire.decodeFromString<Poll>(raw)
        attempt.errors = 0
        return when (poll.status) {
            "WaitingScan", "WaitingConfirm" -> {
                val scanned = poll.status == "WaitingConfirm"
                if (attempt.scanned == scanned) return null
                attempt.scanned = scanned
                QrEvent(attemptId, if (scanned) "scanned" else "waiting")
            }
            "Expired" -> QrEvent(attemptId, "timeout")
            "Rejected" -> QrEvent(attemptId, "canceled")
            "Confirmed" -> {
                attempt.credential = checkNotNull(poll.session)
                QrEvent(attemptId, "exchanged")
            }
            else -> error("未知桌面扫码状态")
        }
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
        attempt.credential = null
        bridge.releaseQr(attempt.handle)
    }
}
