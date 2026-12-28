package my.elyms.music.ui.login

import my.elyms.music.domain.QrDriver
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
 *
 * State transition semantics mirror `QrLoginMachine`:
 * - Only an active attempt can be cancelled, and cancellation terminates its remaining script.
 * - Terminal states never revert on Cancel; Committed never reverts on Refresh.
 * - Duplicate Start while an attempt is active, or Start while Expired, is ignored.
 * - Refresh matching the current non-Committed attempt terminates any active attempt and starts a new one.
 * - Auto-allocated attempt IDs never collide with any previously used ID in this port instance.
 */
class FakeQrLoginPort(
    initialSnapshot: QrLoginSnapshot = QrLoginSnapshot(QrLoginState.Idle),
    private val clockElapsedMs: () -> Long = ::defaultElapsedRealtimeMs,
    private val ttlMs: Long = 120_000L,
    private val payloadProvider: () -> String? = { FAKE_QR_PNG_BASE64 },
) : QrLoginPort {

    private val usedAttemptIds = mutableSetOf<String>()
    private var currentSnapshot: QrLoginSnapshot = initialSnapshot
    private var activeAttemptId: String? =
        initialSnapshot.attemptId.takeIf { isActiveState(initialSnapshot.state) }
    private val pendingScript = ArrayDeque<QrLoginSnapshot>()
    private val activeScript = ArrayDeque<QrLoginSnapshot>()
    private val recordedCommands = mutableListOf<QrLoginCommand>()
    private var attemptCounter: Int = 0

    init {
        recordUsedAttemptId(initialSnapshot.attemptId)
    }

    override val snapshot: QrLoginSnapshot
        get() = currentSnapshot

    val submittedCommands: List<QrLoginCommand>
        get() = recordedCommands.toList()

    fun setSnapshot(snapshot: QrLoginSnapshot) {
        recordUsedAttemptId(snapshot.attemptId)
        currentSnapshot = snapshot
        activeScript.clear()
        activeAttemptId = snapshot.attemptId.takeIf { isActiveState(snapshot.state) }
    }

    fun enqueueSequence(snapshots: List<QrLoginSnapshot>) {
        snapshots.forEach { recordUsedAttemptId(it.attemptId) }
        pendingScript.clear()
        pendingScript.addAll(snapshots)
    }

    fun programScenario(
        scenario: FakeQrLoginScenario,
        attemptId: String = nextAttemptId(),
    ) {
        recordUsedAttemptId(attemptId)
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
                QrLoginSnapshot(
                    state = QrLoginState.CandidateConfirm,
                    attemptId = attemptId,
                    expiresAtMs = expiresAt,
                    candidateNickname = "合成账号",
                    candidateToken = "candidate-$attemptId",
                ),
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
        if (activeAttemptId == null || activeScript.isEmpty()) {
            return currentSnapshot
        }
        val next = activeScript.removeFirst()
        recordUsedAttemptId(next.attemptId)
        currentSnapshot = next
        if (!isActiveState(next.state)) {
            activeAttemptId = null
            activeScript.clear()
        }
        return currentSnapshot
    }

    override fun submit(command: QrLoginCommand) {
        recordedCommands += command
        when (command) {
            QrLoginCommand.Start -> {
                if (activeAttemptId != null || currentSnapshot.state == QrLoginState.Expired) {
                    return
                }
                startNewAttempt()
            }

            is QrLoginCommand.SwitchDriver -> {
                if (!currentSnapshot.canSwitchDriver || command.attemptId != currentSnapshot.attemptId ||
                    command.target == currentSnapshot.driver
                ) return
                startNewAttempt(command.target)
            }

            is QrLoginCommand.Refresh -> {
                if (command.attemptId != currentSnapshot.attemptId ||
                    currentSnapshot.state == QrLoginState.Committed
                ) {
                    return
                }
                activeScript.clear()
                activeAttemptId = null
                startNewAttempt()
            }

            is QrLoginCommand.Cancel -> {
                val activeId = activeAttemptId ?: return
                if (command.attemptId != activeId) return
                activeScript.clear()
                activeAttemptId = null
                currentSnapshot = QrLoginSnapshot(
                    state = QrLoginState.Cancelled,
                    attemptId = command.attemptId,
                    expiresAtMs = currentSnapshot.expiresAtMs,
                    driver = currentSnapshot.driver,
                )
            }

            is QrLoginCommand.ConfirmCandidate -> {
                val activeId = activeAttemptId ?: return
                if (command.attemptId != activeId) return
                if (currentSnapshot.state != QrLoginState.CandidateConfirm) return
                val expectedToken = currentSnapshot.candidateToken ?: return
                if (command.candidateToken.isBlank() || command.candidateToken != expectedToken) return
                activeScript.clear()
                activeAttemptId = null
                currentSnapshot = QrLoginSnapshot(
                    state = QrLoginState.Committed,
                    attemptId = command.attemptId,
                    expiresAtMs = currentSnapshot.expiresAtMs,
                    driver = currentSnapshot.driver,
                )
            }
        }
    }

    private fun startNewAttempt(driver: QrDriver = currentSnapshot.driver) {
        activeScript.clear()
        if (pendingScript.isNotEmpty()) {
            activeScript.addAll(pendingScript)
            pendingScript.clear()
            val first = activeScript.removeFirst()
            recordUsedAttemptId(first.attemptId)
            currentSnapshot = first
            if (isActiveState(first.state)) {
                activeAttemptId = first.attemptId
            } else {
                activeAttemptId = null
                activeScript.clear()
            }
        } else {
            val nextId = nextAttemptId()
            activeAttemptId = nextId
            currentSnapshot = QrLoginSnapshot(
                state = QrLoginState.ChallengeReady,
                attemptId = nextId,
                expiresAtMs = clockElapsedMs() + ttlMs,
                payload = payloadProvider(),
                driver = driver,
            )
        }
    }

    private fun isActiveState(state: QrLoginState): Boolean = state in ACTIVE_STATES

    private fun nextAttemptId(): String {
        var candidate: String
        do {
            attemptCounter += 1
            candidate = "fake-attempt-$attemptCounter"
        } while (!usedAttemptIds.add(candidate))
        return candidate
    }

    private fun recordUsedAttemptId(attemptId: String?) {
        if (!attemptId.isNullOrBlank()) {
            usedAttemptIds.add(attemptId)
        }
    }

    companion object {
        private val ACTIVE_STATES = setOf(
            QrLoginState.Starting,
            QrLoginState.ChallengeReady,
            QrLoginState.Scanned,
            QrLoginState.Confirmed,
            QrLoginState.Exchanging,
            QrLoginState.CandidateVerify,
            QrLoginState.CandidateConfirm,
        )

        // Synthetic 1x1 PNG encoded in plain Base64 for local preview/tests only.
        const val FAKE_QR_PNG_BASE64: String =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    }
}
