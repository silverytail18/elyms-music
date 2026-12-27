package my.elyms.music

import my.elyms.music.data.account.OAuthStatus
import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState
import org.junit.Assert.*
import org.junit.Test

class LoginEntryTest {
    private val commands = mutableListOf<QrLoginCommand>()
    private val qr = object : QrLoginPort {
        override var snapshot = QrLoginSnapshot(QrLoginState.Idle)
        override fun submit(command: QrLoginCommand) { commands += command }
    }
    private var finishes = 0
    private var oauthCloses = 0
    private fun newEntry() = LoginEntry(qr, { oauthCloses++ }) { finishes++ }
    private val entry = newEntry()

    @Test fun defaultsToWebAndSwitchesBackToTheSameQrAttempt() {
        assertEquals(LoginMethod.WebOAuth, entry.method)
        entry.switchMethod()
        assertEquals(LoginMethod.Qr, entry.method)
        assertSame(qr, entry.qr)
        qr.snapshot = QrLoginSnapshot(QrLoginState.ChallengeReady, "synthetic")
        entry.switchMethod()
        assertEquals(LoginMethod.WebOAuth, entry.method)
        entry.switchMethod()
        assertSame(qr.snapshot, entry.qr.snapshot)
        assertTrue(commands.isEmpty())
    }

    @Test fun destroyClosesOnlyOAuthAndRecreationShowsThePendingQrConfirmation() {
        entry.switchMethod()
        qr.snapshot = QrLoginSnapshot(QrLoginState.Scanned, "synthetic")
        entry.onDestroy()
        assertEquals(1, oauthCloses)
        assertEquals(0, finishes)
        qr.snapshot = QrLoginSnapshot(QrLoginState.CandidateConfirm, "synthetic")
        val restored = newEntry()
        assertEquals(LoginMethod.Qr, restored.method)
        assertEquals("synthetic", restored.qr.snapshot.attemptId)
        assertTrue(commands.isEmpty())
    }

    @Test fun explicitBackClosesOAuthCancelsCurrentQrAndFinishesOnce() {
        qr.snapshot = QrLoginSnapshot(QrLoginState.ChallengeReady, "synthetic")
        entry.onBack()
        assertEquals(1, oauthCloses)
        assertEquals(1, finishes)
        entry.onDestroy()
        assertEquals(listOf(QrLoginCommand.Cancel("synthetic")), commands)
        assertEquals(1, finishes)
    }

    @Test fun onlyCommitFinishesEvenWhenOtherMethodIsVisible() {
        for (state in listOf(null, OAuthStatus.Browsing, OAuthStatus.Verifying, OAuthStatus.Cancelled,
            OAuthStatus.Failed, OAuthStatus.ChallengeStopped)) {
            assertFalse(entry.finishIfCommitted(state))
        }
        assertEquals(0, finishes)
        entry.switchMethod()
        assertTrue(entry.finishIfCommitted(OAuthStatus.Committed))
        assertEquals(1, finishes)
    }

    @Test fun qrCommitAlsoReturnsToShell() {
        qr.snapshot = QrLoginSnapshot(QrLoginState.Committed)
        assertTrue(entry.finishIfCommitted(OAuthStatus.Browsing))
        assertEquals(1, finishes)
    }
}
