package my.elyms.music.data.account

import java.security.SecureRandom
import java.util.Timer
import java.util.UUID
import kotlin.concurrent.schedule

internal enum class LoginState {
    Idle, AwaitingCallback, Exchanging, CandidateVerify, Committed, Failed, Cancelled, ChallengeStopped
}

internal class Attempt(
    val attemptId: UUID, val state: String, val deadline: Long, val generation: Long
)

internal class Candidate(val account: String, val bytes: ByteArray)
internal enum class StopReason { CHALLENGE, DEVICE_LIMIT, RATE_LIMIT }
internal class AuthStopped(val reason: StopReason) : Exception()

internal interface AuthGateway {
    fun exchange(code: String): Candidate
    // Must verify identity, library ownership, pagination and user confirmation.
    fun verify(candidate: Candidate): Boolean
}

internal class LoginMachine(
    private val vault: AccountVault, private val gateway: AuthGateway,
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
            StopReason.CHALLENGE, StopReason.DEVICE_LIMIT, StopReason.RATE_LIMIT ->
                finish(LoginState.ChallengeStopped)
        }
    }

    // Consume under the monitor, then exchange outside it so cancellation remains possible.
    fun callback(id: UUID, source: String?, target: String, mainFrame: Boolean): Boolean {
        val current: Attempt
        val code: String
        synchronized(this) {
            expire()
            current = attempt ?: return false
            if (phase != LoginState.AwaitingCallback || current.attemptId != id ||
                !mainFrame || !allowedPage(source)) return false
            code = callbackCode(target, current.state) ?: return false
            if (vault.pointer().generation != current.generation) {
                finish(LoginState.Failed)
                return false
            }
            phase = LoginState.Exchanging
        }
        try {
            val candidate = gateway.exchange(code)
            try {
                synchronized(this) {
                    expire()
                    if (attempt !== current) return false
                    phase = LoginState.CandidateVerify
                }
                val verified = gateway.verify(candidate)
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
        } catch (_: Exception) {
            synchronized(this) {
                if (attempt === current) finish(LoginState.Failed)
            }
        }
        return false
    }
}
