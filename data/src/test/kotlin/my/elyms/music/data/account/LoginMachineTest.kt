package my.elyms.music.data.account

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

private const val SOURCE = "https://graph.qq.com/oauth2.0/authorize"

private class FakeAuthGateway : AuthGateway {
    var exchanges = 0
    var checks = 0
    var onExchange: () -> Unit = {}
    var onVerify: () -> Boolean = { true }
    var lastBytes = byteArrayOf()

    fun redirect(attempt: Attempt) =
        "https://y.qq.com/portal/wx_redirect.html?state=${attempt.state}&login_type=1&surl=https%3A%2F%2Fy.qq.com%2F&code=demo"

    override fun exchange(code: String, cookieHeader: String): Candidate {
        exchanges++
        check(code == "demo")
        onExchange()
        lastBytes = byteArrayOf(7, 8)
        return Candidate("7", lastBytes)
    }

    override fun read(candidate: Candidate): IdentityEvidence? {
        checks++
        return if (onVerify()) fakeIdentity() else null
    }
}

class LoginMachineTest {
    private var now = 0L
    private val keys = TestKeys()
    private val store = MemoryStore()
    private val vault = AccountVault(store, keys)
    private val gateway = FakeAuthGateway()
    private val machine = LoginMachine(vault, gateway, testOAuthContract) { now }

    private fun deliver(attempt: Attempt) =
        machine.callback(attempt.attemptId, SOURCE, gateway.redirect(attempt), true)

    @Test fun restrictionsAndExactOrigins() {
        assertThrows(IllegalArgumentException::class.java) { WebViewRestrictionSpec(javascriptBridge = true) }
        assertTrue(allowedPage(SOURCE))
        assertTrue(allowedPage("https://openmobile.qq.com/oauth2.0/m_authorize?display=mobile"))
        for (url in listOf(
            "http://graph.qq.com/oauth2.0/authorize", "https://graph.qq.com.evil.invalid/oauth2.0/authorize",
            "https://user@graph.qq.com/oauth2.0/authorize", "https://graph.qq.com:443/oauth2.0/authorize",
            "$SOURCE/..", "$SOURCE%2f", "file:///demo", "javascript:void(0)", "intent://demo"
        )) assertFalse(allowedPage(url))
    }

    @Test fun rejectsWrongTaskSourceChannelStateAndDuplicates() {
        val attempt = machine.begin()
        val id = attempt.attemptId
        val target = gateway.redirect(attempt)
        assertFalse(machine.callback(UUID.randomUUID(), SOURCE, target, true))
        assertFalse(machine.callback(id, null, target, true))
        assertFalse(machine.callback(id, "https://example.invalid", target, true))
        assertFalse(machine.callback(id, SOURCE, target, false))
        for (bad in listOf(
            "$target&code=other", "$target&state=${attempt.state}", "$target#fragment",
            target.replace("y.qq.com/", "y.qq.com.invalid/"), target.replace("login_type=1", "login_type=2"),
            target.replace(attempt.state, "wrong"), target.replace("wx_redirect", "other"),
            target.replace("https%3A", "http%3A")
        )) assertFalse(machine.callback(id, SOURCE, bad, true))
        assertEquals(0, gateway.exchanges)
        machine.cancel(id)
    }

    @Test fun oneShotLoginRestartLogout() {
        assertEquals(LoginState.Idle, machine.state)
        val attempt = machine.begin()
        assertEquals(LoginState.AwaitingCallback, machine.state)
        gateway.onExchange = {
            assertEquals(LoginState.Exchanging, machine.state)
            assertFalse(deliver(attempt))
        }
        gateway.onVerify = { machine.state == LoginState.CandidateVerify }
        assertTrue(deliver(attempt))
        assertEquals(LoginState.Committed, machine.state)
        assertFalse(deliver(attempt))
        assertEquals(1, gateway.exchanges)
        assertArrayEquals(byteArrayOf(0, 0), gateway.lastBytes)
        val active = vault.pointer()
        assertEquals(1L, active.generation)
        val restarted = AccountVault(store, keys)
        assertEquals(active, restarted.pointer())
        assertTrue(restarted.withSession(active) { assertArrayEquals(byteArrayOf(7, 8), it) })
        assertTrue(restarted.logout(active.generation))
        assertTrue(keys.aliases().isEmpty())
        assertTrue(store.read().rows.isEmpty())
        assertFalse(vault.withSession(active) { fail() })
    }

    @Test fun cancelledOrExpiredAttemptsNeverResume() {
        val old = machine.begin()
        machine.cancel(old.attemptId)
        assertEquals(LoginState.Cancelled, machine.state)
        val current = machine.begin()
        assertNotEquals(old.state, current.state)
        assertFalse(deliver(old))
        now = 120_000
        assertFalse(deliver(current))
        assertEquals(LoginState.Failed, machine.state)
        assertEquals(0, gateway.exchanges)
    }

    @Test fun deadlineCoversVerificationAndCancellationStopsExchange() {
        val attempt = machine.begin()
        gateway.onExchange = { machine.cancel(attempt.attemptId) }
        assertFalse(deliver(attempt))
        assertEquals(0, gateway.checks)
        assertEquals(LoginState.Cancelled, machine.state)
        gateway.onExchange = {}
        gateway.onVerify = { now += 120_000; true }
        assertFalse(deliver(machine.begin()))
        assertEquals(LoginState.Failed, machine.state)
        assertEquals(Active(), vault.pointer())
    }

    @Test fun stopsAndFailedVerificationPreserveOriginal() {
        val original = vault.login(0, "old", Channel.QR, byteArrayOf(1))
        for (reason in StopReason.entries) {
            gateway.onExchange = { throw AuthStopped(reason) }
            val attempt = machine.begin()
            assertFalse(deliver(attempt))
            assertFalse(deliver(attempt))
            assertEquals(LoginState.ChallengeStopped, machine.state)
        }
        assertEquals(0, gateway.checks)
        gateway.onExchange = {}
        gateway.onVerify = { false }
        assertFalse(deliver(machine.begin()))
        assertEquals(original, vault.pointer())
        assertArrayEquals(byteArrayOf(0, 0), gateway.lastBytes)
    }

    @Test fun logoutDuringVerificationInvalidatesAttempt() {
        vault.login(0, "old", Channel.QR, byteArrayOf(1))
        gateway.onVerify = { vault.logout(1) }
        assertFalse(deliver(machine.begin()))
        assertEquals(Active(generation = 2), vault.pointer())
        assertTrue(keys.aliases().isEmpty())
    }
}
