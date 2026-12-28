package my.elyms.music.data.account

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asExecutor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import my.elyms.music.data.protocol.wire
import my.elyms.music.rustbridge.LoginAttemptHandle
import my.elyms.music.rustbridge.LoginBridge
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure

sealed interface OAuthStatus {
    data object Browsing : OAuthStatus
    data object Verifying : OAuthStatus
    class Confirm internal constructor(val nickname: String, val accept: () -> Unit) : OAuthStatus
    data object Committed : OAuthStatus
    data object Cancelled : OAuthStatus
    data object Failed : OAuthStatus
    data object Unavailable : OAuthStatus
    data object ChallengeStopped : OAuthStatus
}

// 只解析候选凭据与到期时间。换票后的整份 Cookie 不回灌 WebView，也不进入落存。
@Serializable
private class OAuthExchangeResult(val credential: JsonObject, val expiresAtMs: Long)

/** 一次性装配。同步 AuthGateway 只在 IO 线程运行，页面只能看到状态和已核验的昵称。 */
class OAuthLogin internal constructor(
    internal val vault: AccountVault,
    bridge: LoginBridge,
    nowEpochMs: () -> Long,
    verifier: CandidateVerifier,
    internal val now: () -> Long,
    dispatcher: CoroutineDispatcher,
    onCommittedNickname: (String, String) -> Unit
) {
    init {
        if (!bridge.isAvailable) throw LoginBridgeFailure(LoginBridgeError.UNAVAILABLE, -17L)
    }

    internal val contract = wire.decodeFromString<OAuthCallbackContract>(bridge.oauthCallbackContractJson())
    internal lateinit var mobileAuthorizationUrl: String
        private set
    private val answer = CompletableFuture<Boolean>()
    @Volatile private var prompt: OAuthStatus.Confirm? = null
    private val confirmedAccount = AtomicReference<Pair<String, String>?>()
    private val gateway: AuthGateway = object : AuthGateway {
        private lateinit var handle: LoginAttemptHandle
        private var expiresAtMs = 0L

        override fun open(state: String) {
            mobileAuthorizationUrl = bridge.buildOAuthAuthorizeUrl(state)
            handle = bridge.createAttempt()
        }

        override fun close() {
            answer.complete(false)
            try {
                bridge.cancelAttempt(handle)
            } catch (_: LoginBridgeFailure) {
                // 取消失败仍须尝试注销，清理错误不覆盖已提交的终态。
            } finally {
                try {
                    bridge.destroyAttempt(handle)
                } catch (_: LoginBridgeFailure) {
                    // 门面已撤销句柄，禁止复用。
                }
            }
        }

        override fun exchange(code: String, cookieHeader: String): Candidate {
            val raw = try {
                bridge.exchangeOAuthCodeJson(handle, code, cookieHeader, nowEpochMs())
            } catch (failure: LoginBridgeFailure) {
                checkLoginStop(failure.details()?.code ?: failure.statusCode)
                throw failure
            }
            val result = wire.decodeFromString<OAuthExchangeResult>(raw)
            expiresAtMs = result.expiresAtMs
            check(expiresAtMs > nowEpochMs())
            val session = SessionCredentialCodec.fromCredentialJson(result.credential.toString())
            require(session.str_musicid?.toLongOrNull() == session.musicid)
            return Candidate(session.musicid.toString(), encodeStoredSession(session))
        }

        override fun read(candidate: Candidate): IdentityEvidence? {
            val verified = verifier.verifyOwnership(candidate) ?: return null
            val remaining = minOf(attempt.deadline - now(), expiresAtMs - nowEpochMs())
            if (remaining <= 0 || answer.isDone) return null
            // LoginMachine.verify 要求本人确认。回调线程只等本次候选，取消和到期均可释放。
            prompt = OAuthStatus.Confirm(verified.nickname) { answer.complete(true) }
            return try {
                if (!answer.get(remaining, TimeUnit.MILLISECONDS) || nowEpochMs() >= expiresAtMs) return null
                confirmedAccount.set(verified.account to verified.nickname)
                verified.evidence.confirmed()
            } finally {
                prompt = null
            }
        }
    }
    internal val machine: LoginMachine = LoginMachine(vault, gateway, contract, now)
    internal val attempt: Attempt = machine.begin()

    internal val worker = Executor { task ->
        dispatcher.asExecutor().execute {
            try {
                task.run()
                if (machine.state == LoginState.Committed) {
                    // 已提交后才允许向账号端口发布昵称。
                    confirmedAccount.getAndSet(null)?.let { (account, nickname) ->
                        onCommittedNickname(account, nickname)
                    }
                }
            } catch (_: Exception) {
                // 回调入口读取代次也可能失败，不能让异常逃逸到工作线程。
                cancel()
            }
        }
    }

    val issue get() = machine.issue

    val status: OAuthStatus
        get() = when (machine.state) {
            LoginState.AwaitingCallback -> OAuthStatus.Browsing
            LoginState.Exchanging -> OAuthStatus.Verifying
            LoginState.CandidateVerify -> prompt ?: OAuthStatus.Verifying
            LoginState.Committed -> OAuthStatus.Committed
            LoginState.Cancelled -> OAuthStatus.Cancelled
            LoginState.Unavailable -> OAuthStatus.Unavailable
            LoginState.Failed, LoginState.Idle -> OAuthStatus.Failed
            LoginState.ChallengeStopped -> OAuthStatus.ChallengeStopped
        }

    fun cancel() {
        machine.cancel(attempt.attemptId)
    }
}
