package my.elyms.music.data.account

import java.util.UUID
import kotlinx.coroutines.*
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState
import my.elyms.music.domain.QrLoginState.*

internal data class PollSpec(val intervalMs: Long = 1500, val limitMs: Long = 120_000) {
    init { require(intervalMs > 0 && limitMs in 1L..120_000L) }
}

internal class Challenge(val image: QrImage, val deadlineMs: Long? = null)

internal class QrEvent(
    val attemptId: String, val type: String, val payload: QrPayload = QrPayload(),
    val code: Int = 0, val signals: Set<Signal> = emptySet()
)

// One subscription per attempt. poll drains its events, never reconnects.
// Transport failures during creation/exchange must also propagate classified stops.
internal interface QrGateway {
    suspend fun create(attemptId: String): Challenge
    suspend fun poll(attemptId: String, subscription: QrRequests.Subscription): QrEvent?
    suspend fun exchange(request: Request<QrExchange>): Candidate
    fun close(attemptId: String)
}

// Inject a worker scope: vault operations and the shared probe are synchronous.
internal class QrLoginMachine(
    private val scope: CoroutineScope,
    private val vault: AccountVault,
    private val gateway: QrGateway,
    private val verifier: CandidateVerifier,
    private val spec: PollSpec = PollSpec(),
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val pause: suspend (Long) -> Unit = { delay(it) }
) : QrLoginPort {
    private class Run(val generation: Long, var deadline: Long) {
        val id = UUID.randomUUID().toString()
        lateinit var job: Job
        var timer: Job? = null
    }

    private var active: Run? = null
    @Volatile private var view = QrLoginSnapshot(Idle)
    override val snapshot get() = view

    @Synchronized override fun submit(command: QrLoginCommand) {
        when (command) {
            QrLoginCommand.Start -> if (active != null || view.state == Expired) return
            is QrLoginCommand.Refresh -> {
                if (command.attemptId != view.attemptId || view.state == Committed) return
                active?.let { finish(it, Cancelled) }
            }
            is QrLoginCommand.Cancel -> {
                active?.takeIf { it.id == command.attemptId }?.let { finish(it, Cancelled) }
                return
            }
        }
        val run = Run(vault.pointer().generation, now() + spec.limitMs)
        active = run
        view = QrLoginSnapshot(Starting, run.id, run.deadline)
        run.job = scope.launch(start = CoroutineStart.LAZY) { execute(run) }
        run.job.invokeOnCompletion { finish(run, Interrupted) }
        if (active !== run) return
        arm(run)
        run.job.start()
    }

    private fun arm(run: Run) {
        run.timer?.cancel()
        run.timer = scope.launch {
            delay(run.deadline - now())
            synchronized(this@QrLoginMachine) {
                if (now() >= run.deadline) finish(run, Expired)
            }
        }
    }

    @Synchronized private fun finish(run: Run, state: QrLoginState) {
        if (active !== run) return
        active = null
        view = QrLoginSnapshot(state, run.id, run.deadline)
        run.timer?.cancel()
        run.job.cancel()
    }

    private fun valid(run: Run): Boolean {
        if (active !== run || !run.job.isActive) return false
        if (now() >= run.deadline) finish(run, Expired)
        else if (vault.pointer().generation != run.generation) finish(run, Interrupted)
        return active === run
    }

    @Synchronized private fun step(run: Run, state: QrLoginState, image: String? = null): Boolean {
        if (!valid(run)) return false
        view = QrLoginSnapshot(state, run.id, run.deadline, image)
        return true
    }

    private suspend fun execute(run: Run) {
        try {
            val challenge = gateway.create(run.id)
            val image = challenge.image
            val subscription = QrRequests.Subscription(image.qrcodeID)
            val png = image.qrcode.substringAfterLast(',')
            require(png.isNotBlank())
            synchronized(this) {
                if (!valid(run)) return
                challenge.deadlineMs?.let { run.deadline = minOf(it, run.deadline) }
                if (!step(run, ChallengeReady, png)) return
                arm(run)
            }
            while (true) {
                pause(minOf(spec.intervalMs, run.deadline - now()).coerceAtLeast(0))
                if (!synchronized(this) { valid(run) }) return
                val event = gateway.poll(run.id, subscription) ?: continue
                if (!synchronized(this) { valid(run) }) return
                if (event.attemptId != run.id) continue
                when (classify(Operation.LOGIN, Layer.DATA, event.code, event.signals)) {
                    ResultKind.Success -> Unit
                    ResultKind.RegionDenied, ResultKind.ChallengeStopped -> return finish(run, ChallengeStopped)
                    ResultKind.Expired -> return finish(run, Expired)
                    else -> return finish(run, Interrupted)
                }
                when (event.type) {
                    "scanned" -> if (!step(run, Scanned, png)) return
                    "timeout" -> return finish(run, Expired)
                    "canceled" -> return finish(run, Cancelled)
                    "cookies" -> {
                        val receipt = checkNotNull(event.payload.cookies)
                        if (!step(run, Confirmed)) return
                        return redeem(run, QrRequests.exchange(image.qrcodeID, receipt))
                    }
                    else -> return finish(run, Interrupted)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: AuthStopped) {
            finish(run, ChallengeStopped)
        } catch (_: Exception) {
            finish(run, if (now() >= run.deadline) Expired else Interrupted)
        } finally {
            gateway.close(run.id)
        }
    }

    private suspend fun redeem(run: Run, request: Request<QrExchange>) {
        if (!step(run, Exchanging)) return
        val candidate = gateway.exchange(request)
        try {
            if (!step(run, CandidateVerify)) return
            check(candidate.account == request.req_0.param.musicid.toString())
            check(verifier.verify(candidate))
            synchronized(this) {
                if (!valid(run)) return
                vault.login(run.generation, candidate.account, Channel.QR, candidate.bytes) {
                    active === run && run.job.isActive && now() < run.deadline
                }
                finish(run, Committed)
            }
        } finally {
            candidate.bytes.fill(0)
        }
    }
}
