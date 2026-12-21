package my.elyms.music.ui.login

import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState

enum class FakeQrLoginScenario {
    Success,
    Expired,
    ChallengeStopped,
    Cancelled,
    Interrupted,
}

/**
 * In-memory fake [QrLoginPort] for UI preview and unit tests.
 * Uses only synthetic fake data and never performs real login or network requests.
 */
class FakeQrLoginPort(
    initialSnapshot: QrLoginSnapshot = QrLoginSnapshot(QrLoginState.Idle),
    private val clockElapsedMs: () -> Long = { 10_000L },
    private val ttlMs: Long = 120_000L,
    private val payloadProvider: () -> String? = { FAKE_QR_PNG_BASE64 },
) : QrLoginPort {

    private var currentSnapshot: QrLoginSnapshot = initialSnapshot
    private val scriptedQueue = ArrayDeque<QrLoginSnapshot>()
    private val recordedCommands = mutableListOf<QrLoginCommand>()
    private var attemptCounter: Int = 0

    override val snapshot: QrLoginSnapshot
        get() = currentSnapshot

    val submittedCommands: List<QrLoginCommand>
        get() = recordedCommands.toList()

    fun setSnapshot(snapshot: QrLoginSnapshot) {
        currentSnapshot = snapshot
    }

    fun enqueueSequence(snapshots: List<QrLoginSnapshot>) {
        scriptedQueue.clear()
        scriptedQueue.addAll(snapshots)
    }

    fun programScenario(
        scenario: FakeQrLoginScenario,
        attemptId: String = nextAttemptId(),
    ) {
        val expiresAt = clockElapsedMs() + ttlMs
        val payload = payloadProvider()
        val sequence = when (scenario) {
            FakeQrLoginScenario.Success -> listOf(
                QrLoginSnapshot(QrLoginState.Starting, attemptId = attemptId),
                QrLoginSnapshot(
                    state = QrLoginState.ChallengeReady,
                    attemptId = attemptId,
                    expiresAtMs = expiresAt,
                    payload = payload,
                ),
                QrLoginSnapshot(QrLoginState.Scanned, attemptId = attemptId),
                QrLoginSnapshot(QrLoginState.Confirmed, attemptId = attemptId),
                QrLoginSnapshot(QrLoginState.Exchanging, attemptId = attemptId),
                QrLoginSnapshot(QrLoginState.CandidateVerify, attemptId = attemptId),
                QrLoginSnapshot(QrLoginState.Committed, attemptId = attemptId),
            )

            FakeQrLoginScenario.Expired -> listOf(
                QrLoginSnapshot(QrLoginState.Starting, attemptId = attemptId),
                QrLoginSnapshot(
                    state = QrLoginState.ChallengeReady,
                    attemptId = attemptId,
                    expiresAtMs = expiresAt,
                    payload = payload,
                ),
                QrLoginSnapshot(QrLoginState.Expired, attemptId = attemptId),
            )

            FakeQrLoginScenario.ChallengeStopped -> listOf(
                QrLoginSnapshot(QrLoginState.Starting, attemptId = attemptId),
                QrLoginSnapshot(
                    state = QrLoginState.ChallengeReady,
                    attemptId = attemptId,
                    expiresAtMs = expiresAt,
                    payload = payload,
                ),
                QrLoginSnapshot(QrLoginState.ChallengeStopped, attemptId = attemptId),
            )

            FakeQrLoginScenario.Cancelled -> listOf(
                QrLoginSnapshot(QrLoginState.Starting, attemptId = attemptId),
                QrLoginSnapshot(
                    state = QrLoginState.ChallengeReady,
                    attemptId = attemptId,
                    expiresAtMs = expiresAt,
                    payload = payload,
                ),
                QrLoginSnapshot(QrLoginState.Cancelled, attemptId = attemptId),
            )

            FakeQrLoginScenario.Interrupted -> listOf(
                QrLoginSnapshot(QrLoginState.Starting, attemptId = attemptId),
                QrLoginSnapshot(
                    state = QrLoginState.ChallengeReady,
                    attemptId = attemptId,
                    expiresAtMs = expiresAt,
                    payload = payload,
                ),
                QrLoginSnapshot(QrLoginState.Interrupted, attemptId = attemptId),
            )
        }
        enqueueSequence(sequence)
    }

    fun advance(): QrLoginSnapshot {
        if (scriptedQueue.isNotEmpty()) {
            currentSnapshot = scriptedQueue.removeFirst()
        }
        return currentSnapshot
    }

    override fun submit(command: QrLoginCommand) {
        recordedCommands += command
        when (command) {
            QrLoginCommand.Start -> {
                if (scriptedQueue.isNotEmpty()) {
                    advance()
                } else {
                    val nextId = nextAttemptId()
                    currentSnapshot = QrLoginSnapshot(
                        state = QrLoginState.ChallengeReady,
                        attemptId = nextId,
                        expiresAtMs = clockElapsedMs() + ttlMs,
                        payload = payloadProvider(),
                    )
                }
            }

            is QrLoginCommand.Refresh -> {
                if (command.attemptId != currentSnapshot.attemptId) return
                if (currentSnapshot.state != QrLoginState.Expired) return
                val nextId = nextAttemptId()
                currentSnapshot = QrLoginSnapshot(
                    state = QrLoginState.ChallengeReady,
                    attemptId = nextId,
                    expiresAtMs = clockElapsedMs() + ttlMs,
                    payload = payloadProvider(),
                )
            }

            is QrLoginCommand.Cancel -> {
                if (command.attemptId != currentSnapshot.attemptId) return
                currentSnapshot = QrLoginSnapshot(
                    state = QrLoginState.Cancelled,
                    attemptId = command.attemptId,
                )
            }
        }
    }

    private fun nextAttemptId(): String {
        attemptCounter += 1
        return "fake-attempt-$attemptCounter"
    }

    companion object {
        // Synthetic 1x1 PNG encoded in plain Base64 for local preview/tests only.
        const val FAKE_QR_PNG_BASE64: String =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    }
}
