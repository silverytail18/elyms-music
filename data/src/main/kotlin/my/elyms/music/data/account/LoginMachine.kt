package my.elyms.music.data.account

import java.security.SecureRandom
import java.util.Timer
import java.util.UUID
import kotlin.concurrent.schedule
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure

internal enum class LoginState {
    Idle, AwaitingCallback, Exchanging, CandidateVerify, Committed, Failed, Cancelled, ChallengeStopped, Unavailable
}

internal class Attempt(
    val attemptId: UUID, val state: String, val deadline: Long, val generation: Long
)

internal class Candidate(val account: String, val bytes: ByteArray)
internal enum class StopReason { REGION, CHALLENGE, DEVICE_LIMIT, RATE_LIMIT }
internal class AuthStopped(val reason: StopReason) : Exception()

internal interface AuthGateway : CandidateProbe {
    fun open(state: String) {}
    fun exchange(code: String, cookieHeader: String): Candidate
    fun close() {}
}

internal class LoginMachine(
    private val vault: AccountVault, private val gateway: AuthGateway,
    val contract: OAuthCallbackContract,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) {
    private val random = SecureRandom()
    private var attempt: Attempt? = null
    private var phase = LoginState.Idle
    private var timeout: Timer? = null

    val state: LoginState
        @Synchronized get() {
            expire()
            return phase
        }

    @Synchronized fun begin(): Attempt {
        check(attempt == null)
        val nonce = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val start = Attempt(UUID.randomUUID(), nonce, now() + 120_000, vault.pointer().generation)
        gateway.open(start.state)
        attempt = start
        phase = LoginState.AwaitingCallback
        timeout = Timer(true).apply {
            schedule(120_000L) {
                synchronized(this@LoginMachine) {
                    if (attempt === start) expire()
                }
            }
        }
        return start
    }

    private fun finish(result: LoginState) {
        phase = result
        attempt = null
        timeout?.cancel()
        timeout = null
        gateway.close()
    }

    private fun expire() {
        val current = attempt ?: return
        if (now() >= current.deadline) finish(LoginState.Failed)
    }

    @Synchronized fun cancel(id: UUID) {
        if (attempt?.attemptId == id) finish(LoginState.Cancelled)
    }

    @Synchronized fun stop(id: UUID, reason: StopReason) {
        if (attempt?.attemptId != id) return
        when (reason) {
            StopReason.REGION, StopReason.CHALLENGE, StopReason.DEVICE_LIMIT, StopReason.RATE_LIMIT ->
                finish(LoginState.ChallengeStopped)
        }
    }

    // Consume under the monitor, then exchange outside it so cancellation remains possible.
    fun callback(id: UUID, source: String?, target: String, mainFrame: Boolean, cookieHeader: String = ""): Boolean {
        val current: Attempt
        val code: String
        synchronized(this) {
            expire()
            current = attempt ?: return false
            if (phase != LoginState.AwaitingCallback || current.attemptId != id ||
                !mainFrame || !allowedPage(source)) return false
            code = contract.callbackCode(target, current.state) ?: return false
            if (vault.pointer().generation != current.generation) {
                finish(LoginState.Failed)
                return false
            }
            phase = LoginState.Exchanging
        }
        try {
            val candidate = gateway.exchange(code, cookieHeader)
            try {
                synchronized(this) {
                    expire()
                    if (attempt !== current) return false
                    phase = LoginState.CandidateVerify
                }
                val verified = CandidateVerifier(gateway).verify(candidate)
                synchronized(this) {
                    expire()
                    if (attempt !== current) return false
                    check(verified)
                    vault.login(current.generation, candidate.account, Channel.QQ_OAUTH, candidate.bytes) {
                        now() < current.deadline && attempt === current
                    }
                    finish(LoginState.Committed)
                    return true
                }
            } finally {
                candidate.bytes.fill(0)
            }
        } catch (stopped: AuthStopped) {
            stop(id, stopped.reason)
        } catch (error: Exception) {
            synchronized(this) {
                if (attempt === current) {
                    val unavailable = error is LoginBridgeFailure && error.reason == LoginBridgeError.UNAVAILABLE
                    finish(if (unavailable) LoginState.Unavailable else LoginState.Failed)
                }
            }
        }
        return false
    }
}
