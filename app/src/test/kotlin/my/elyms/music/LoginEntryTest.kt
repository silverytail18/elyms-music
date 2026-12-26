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
        override var snapshot = QrLoginSnapshot(QrLoginState.ChallengeReady, "synthetic")
        override fun submit(command: QrLoginCommand) { commands += command }
    }
    private var finishes = 0
    private val entry = LoginEntry(qr) { finishes++ }

    @Test fun defaultsToWebAndSwitchesBackToTheSameQrAttempt() {
        assertEquals(LoginMethod.WebOAuth, entry.method)
        entry.switchMethod()
        assertEquals(LoginMethod.Qr, entry.method)
        assertSame(qr, entry.qr)
        entry.switchMethod()
        assertEquals(LoginMethod.WebOAuth, entry.method)
        entry.switchMethod()
        assertSame(qr.snapshot, entry.qr.snapshot)
        assertTrue(commands.isEmpty())
        entry.cancelQr()
        assertEquals(listOf(QrLoginCommand.Cancel("synthetic")), commands)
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
