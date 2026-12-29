package my.elyms.music.data.account

import java.io.IOException
import java.net.ProtocolException
import java.util.UUID
import javax.net.ssl.SSLException
import kotlinx.coroutines.*
import my.elyms.music.data.protocol.*
import my.elyms.music.rustbridge.LoginBridgeFailure
import my.elyms.music.domain.LoginIssue
import my.elyms.music.domain.QrDriver
import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState
import my.elyms.music.domain.QrLoginState.*

internal data class PollSpec(val intervalMs: Long = 1500, val limitMs: Long = 180_000) {
    init { require(intervalMs > 0 && limitMs in 1L..180_000L) }
}

internal class Challenge(
    val image: QrImage,
    val deadlineMs: Long? = null,
    val launchUrl: String? = null,
    val awaitSubscription: Boolean = false
)

internal class QrEvent(
    val attemptId: String, val type: String, val payload: QrPayload = QrPayload(),
    val code: Int = 0, val signals: Set<Signal> = emptySet()
)

private const val MAX_POLL_RETRIES = 2

// poll 只用 IO 异常上报断流。协议错误、TLS 错误及明确的服务端信号不可重试。
internal fun Throwable.isQrTransportLoss() =
    this is IOException && this !is ProtocolException && this !is SSLException

// 同一尝试至多一条活跃订阅。断流后由下一次 poll 重订，创建和交换不重放。
internal interface QrGateway {
    suspend fun create(attemptId: String): Challenge
    fun pollDelayMs(attemptId: String, spec: PollSpec): Long = spec.intervalMs
    suspend fun poll(attemptId: String, subscription: QrRequests.Subscription): QrEvent?
    // 旧网关需要原始请求，桥网关按本次尝试消费库内换票结果。
    suspend fun exchange(attemptId: String, request: Request<QrExchange>?): Candidate
    fun close(attemptId: String)
}

// Inject a worker scope: vault operations and the shared probe are synchronous.
internal class QrLoginMachine(
    private val scope: CoroutineScope,
    private val vaultProvider: () -> AccountVault,
    private val gateway: QrGateway,
    private val desktopGateway: QrGateway? = null,
    private val verifier: CandidateVerifier,
    private val spec: PollSpec = PollSpec(),
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val onCommittedNickname: (account: String, nickname: String) -> Unit = { _, _ -> }
) : QrLoginPort {
    constructor(
        scope: CoroutineScope,
        vault: AccountVault,
        gateway: QrGateway,
        verifier: CandidateVerifier,
        spec: PollSpec = PollSpec(),
        now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
        pause: suspend (Long) -> Unit = { delay(it) },
        onCommittedNickname: (account: String, nickname: String) -> Unit = { _, _ -> }
    ) : this(scope, { vault }, gateway, null, verifier, spec, now, pause, onCommittedNickname)

    private class Run(
        val vault: AccountVault, val generation: Long, var deadline: Long,
        val driver: QrDriver, val gateway: QrGateway,
    ) {
        val id = UUID.randomUUID().toString()
        lateinit var job: Job
        var timer: Job? = null
        var pendingToken: String? = null
        var confirmation: CompletableDeferred<String>? = null
    }

    private var active: Run? = null
    @Volatile private var view = QrLoginSnapshot(Idle)
    override val snapshot get() = view

    // Start / Refresh 才绑定代次。重挂时沿用本单的期限和代次校验，终态已由 finish 清空 active。
    @Synchronized fun canReattach(): Boolean {
        val run = active ?: return view.state == Idle
        return valid(run)
    }

    @Synchronized override fun submit(command: QrLoginCommand) {
        val driver = (command as? QrLoginCommand.SwitchDriver)?.target ?: view.driver
        val selected = when (driver) {
            QrDriver.Mobile -> gateway
            QrDriver.Desktop -> desktopGateway ?: return
        }
        when (command) {
            is QrLoginCommand.SwitchDriver -> {
                if (command.attemptId != view.attemptId || driver == view.driver || !view.canSwitchDriver) return
                active?.let { finish(it, Cancelled) }
            }
            QrLoginCommand.Start -> if (active != null || view.state == Expired) return
            is QrLoginCommand.Refresh -> {
                if (command.attemptId != view.attemptId || view.state == Committed) return
                active?.let { finish(it, Cancelled) }
            }
            is QrLoginCommand.Cancel -> {
                active?.takeIf { it.id == command.attemptId }?.let { finish(it, Cancelled) }
                return
            }
            is QrLoginCommand.ConfirmCandidate -> {
                val run = active ?: return
                if (run.id != command.attemptId || view.state != CandidateConfirm) return
                if (!valid(run)) return
                val expectedToken = run.pendingToken ?: return
                if (command.candidateToken.isBlank() || command.candidateToken != expectedToken) return
                run.confirmation?.complete(command.candidateToken)
                return
            }
        }
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            view = QrLoginSnapshot(Interrupted, driver = driver)
            return
        }
        val generation = try {
            vault.pointer().generation
        } catch (_: Exception) {
            view = QrLoginSnapshot(Interrupted, driver = driver)
            return
        }
        val run = Run(vault, generation, now() + spec.limitMs, driver, selected)
        active = run
        view = QrLoginSnapshot(Starting, run.id, run.deadline, driver = run.driver)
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

    @Synchronized private fun finish(
        run: Run, state: QrLoginState, issue: LoginIssue? = null, errorCode: Long? = null
    ) {
        if (active !== run) return
        active = null
        run.pendingToken = null
        run.confirmation?.cancel()
        run.confirmation = null
        view = QrLoginSnapshot(state, run.id, run.deadline, driver = run.driver, issue = issue, errorCode = errorCode)
        run.timer?.cancel()
        run.job.cancel()
    }

    private fun valid(run: Run): Boolean {
        if (active !== run || !run.job.isActive) return false
        if (now() >= run.deadline) {
            finish(run, Expired)
        } else {
            val currentGeneration = try {
                run.vault.pointer().generation
            } catch (_: Exception) {
                finish(run, Interrupted)
                return false
            }
            if (currentGeneration != run.generation) finish(run, Interrupted)
        }
        return active === run
    }

    @Synchronized private fun step(run: Run, state: QrLoginState, image: String? = null, launchUrl: String? = null): Boolean {
        if (!valid(run)) return false
        view = QrLoginSnapshot(state, run.id, run.deadline, image, launchUrl = launchUrl, driver = run.driver)
        return true
    }

    private suspend fun execute(run: Run) {
        val gateway = run.gateway
        try {
            val challenge = gateway.create(run.id)
            val image = challenge.image
            val subscription = QrRequests.Subscription(image.qrcodeID)
            val png = image.qrcode.substringAfterLast(',')
            require(png.isNotBlank())
            synchronized(this) {
                if (!valid(run)) return
                challenge.deadlineMs?.let { run.deadline = minOf(it, run.deadline) }
                // MQTT 必须等订阅确认后才允许扫码或同机拉起，避免错过单播授权。
                if (!challenge.awaitSubscription && !step(run, ChallengeReady, png, challenge.launchUrl)) return
                arm(run)
            }
            var retries = 0
            while (true) {
                pause(minOf(gateway.pollDelayMs(run.id, spec), run.deadline - now()).coerceAtLeast(0))
                if (!synchronized(this) { valid(run) }) return
                val event = try {
                    gateway.poll(run.id, subscription)
                } catch (failure: IOException) {
                    if (!failure.isQrTransportLoss() || retries >= MAX_POLL_RETRIES) throw failure
                    retries++
                    // 保持本单快照。下一轮仍需等待原间隔，并重新校验期限、代次和取消状态。
                    continue
                } ?: continue
                if (!synchronized(this) { valid(run) }) return
                if (event.attemptId != run.id) continue
                when (classify(Operation.LOGIN, Layer.DATA, event.code, event.signals)) {
                    ResultKind.Success -> Unit
                    ResultKind.RegionDenied -> return finish(run, ChallengeStopped)
                    ResultKind.ChallengeStopped -> {
                        val issue = businessIssue(event.code.toLong()).takeUnless { it == LoginIssue.Unsuccessful }
                        return finish(run, ChallengeStopped, issue)
                    }
                    ResultKind.Expired -> return finish(run, Expired, LoginIssue.Expired)
                    else -> return finish(run, Interrupted, businessIssue(event.code.toLong()))
                }
                when (event.type) {
                    "waiting" -> if (!step(run, ChallengeReady, png, challenge.launchUrl)) return
                    "scanned" -> if (!step(run, Scanned, png)) return
                    "timeout" -> return finish(run, Expired)
                    "refused" -> return finish(run, Cancelled, LoginIssue.Refused)
                    "canceled" -> return finish(run, Cancelled)
                    "exchanging" -> {
                        if (!step(run, Confirmed) || !step(run, Exchanging)) return
                    }
                    "exchanged" -> return redeem(run, null)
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
        } catch (failure: MobileExchangeFailure) {
            synchronized(this) {
                if (valid(run)) finish(run, ExchangeFailed, failure.issue, failure.code)
            }
        } catch (failure: LoginBridgeFailure) {
            val issue = failure.loginIssue()
            val state = when (issue) {
                null, LoginIssue.Refused -> Cancelled
                LoginIssue.QrExpired, LoginIssue.Expired -> Expired
                LoginIssue.Unavailable -> Unavailable
                else -> Interrupted
            }
            finish(run, state, issue)
        } catch (stopped: AuthStopped) {
            finish(run, ChallengeStopped, stopped.issue)
        } catch (error: Exception) {
            if (now() >= run.deadline) finish(run, Expired)
            else finish(run, Interrupted, if (error.isQrTransportLoss()) LoginIssue.Network else LoginIssue.Unexpected)
        } finally {
            gateway.close(run.id)
        }
    }

    private suspend fun redeem(run: Run, request: Request<QrExchange>?) {
        if (!step(run, Exchanging)) return
        val candidate = run.gateway.exchange(run.id, request)
        try {
            if (!step(run, CandidateVerify)) return
            if (request != null) check(candidate.account == request.req_0.param.musicid.toString())
            val verified = verifier.verifyOwnership(candidate)
                ?: throw IllegalStateException("Candidate ownership verification failed")
            val token = UUID.randomUUID().toString()
            val deferred = CompletableDeferred<String>()
            val awaiting = synchronized(this) {
                if (!valid(run)) return@synchronized false
                run.pendingToken = token
                run.confirmation = deferred
                view = QrLoginSnapshot(
                    state = CandidateConfirm,
                    attemptId = run.id,
                    expiresAtMs = run.deadline,
                    candidateNickname = verified.nickname,
                    driver = run.driver,
                    candidateToken = token
                )
                true
            }
            if (!awaiting) return
            val confirmedToken = deferred.await()
            synchronized(this) {
                if (!valid(run)) return
                if (run.pendingToken != token || confirmedToken != token) {
                    finish(run, Interrupted)
                    return
                }
                check(verifier.verifyConfirmed(candidate, verified, userConfirmed = true))
                run.vault.login(run.generation, candidate.account, Channel.QR, candidate.bytes) {
                    active === run && run.job.isActive && now() < run.deadline
                }
                onCommittedNickname(candidate.account, verified.nickname)
                finish(run, Committed)
            }
        } finally {
            synchronized(this) {
                run.pendingToken = null
                run.confirmation?.cancel()
                run.confirmation = null
            }
            candidate.bytes.fill(0)
        }
    }
}
