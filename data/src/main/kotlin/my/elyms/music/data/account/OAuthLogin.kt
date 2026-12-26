package my.elyms.music.data.account

import java.net.URLEncoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asExecutor
import kotlinx.serialization.encodeToString
import my.elyms.music.data.protocol.Requests
import my.elyms.music.data.protocol.wire

sealed interface OAuthStatus {
    data object Browsing : OAuthStatus
    data object Verifying : OAuthStatus
    class Confirm internal constructor(val nickname: String, val accept: () -> Unit) : OAuthStatus
    data object Committed : OAuthStatus
    data object Cancelled : OAuthStatus
    data object Failed : OAuthStatus
    data object ChallengeStopped : OAuthStatus
}

internal fun mobileAuthorizationUrl(attempt: Attempt): String {
    val redirect = "https://$CALLBACK_HOST$CALLBACK_PATH?login_type=$CALLBACK_LOGIN_TYPE&surl=$CALLBACK_SURL"
    return "https://graph.qq.com/oauth2.0/authorize?display=mobile&client_id=100497308" +
        "&response_type=code&redirect_uri=" + URLEncoder.encode(redirect, "UTF-8") +
        "&state=" + attempt.state
}

/** 一次性装配。同步 AuthGateway 只在 IO 线程运行，页面只能看到状态和已核验的昵称。 */
class OAuthLogin internal constructor(
    internal val vault: AccountVault,
    sender: AccountHttpSender,
    verifier: CandidateVerifier,
    internal val now: () -> Long,
    dispatcher: CoroutineDispatcher,
    onCommittedNickname: (String, String) -> Unit
) {
    private val answer = CompletableFuture<Boolean>()
    @Volatile private var prompt: OAuthStatus.Confirm? = null
    private val confirmedAccount = AtomicReference<Pair<String, String>?>()
    private val gateway: AuthGateway = object : AuthGateway {
        override fun exchange(code: String) = exchangeLogin(sender, wire.encodeToString(Requests.login(code)))

        override fun read(candidate: Candidate): IdentityEvidence? {
            val verified = verifier.verifyOwnership(candidate) ?: return null
            val remaining = attempt.deadline - now()
            if (remaining <= 0 || answer.isDone) return null
            // LoginMachine.verify 要求本人确认。回调线程只等本次候选，取消和到期均可释放。
            prompt = OAuthStatus.Confirm(verified.nickname) { answer.complete(true) }
            return try {
                if (!answer.get(remaining, TimeUnit.MILLISECONDS)) return null
                confirmedAccount.set(verified.account to verified.nickname)
                verified.evidence.confirmed()
            } finally {
                prompt = null
            }
        }
    }
    internal val machine: LoginMachine = LoginMachine(vault, gateway, now)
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
            } finally {
                if (machine.state == LoginState.Cancelled) answer.complete(false)
            }
        }
    }

    val status: OAuthStatus
        get() = when (machine.state) {
            LoginState.AwaitingCallback -> OAuthStatus.Browsing
            LoginState.Exchanging -> OAuthStatus.Verifying
            LoginState.CandidateVerify -> prompt ?: OAuthStatus.Verifying
            LoginState.Committed -> OAuthStatus.Committed
            LoginState.Cancelled -> OAuthStatus.Cancelled
            LoginState.Failed, LoginState.Idle -> OAuthStatus.Failed
            LoginState.ChallengeStopped -> OAuthStatus.ChallengeStopped
        }

    fun cancel() {
        machine.cancel(attempt.attemptId)
        answer.complete(false)
    }
}
