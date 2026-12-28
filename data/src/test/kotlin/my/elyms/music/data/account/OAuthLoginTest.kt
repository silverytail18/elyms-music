package my.elyms.music.data.account

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import my.elyms.music.data.protocol.Gateway
import my.elyms.music.data.protocol.wire
import my.elyms.music.rustbridge.*
import org.junit.Assert.*
import org.junit.Test

class OAuthLoginTest {
    private val store = MemoryStore()
    private val keys = TestKeys()
    private val vault = AccountVault(store, keys)
    private var now = 0L
    private var epoch = 1_700_000_000_000L
    private var probes = 0
    private val bridge = FakeBridge()

    private class FakeBridge : LoginBridge by RustLoginBridge() {
        override var isAvailable = true
        var contract = testOAuthContract
        var created = 0
        var exchanges = 0
        var cancelled = 0
        var destroyed = 0
        var onExchange: () -> Unit = {}
        var onCancel: () -> Unit = {}
        private var active: LoginAttemptHandle? = null
        var result = """{"credential":{"musicid":505,"str_musicid":"505","musickey":"synthetic-test-only",
            "login_type":2,"refresh_key":"fixture","refresh_token":"fixture","openid":"fixture",
            "musickey_create_time":1700000000000,"key_expires_in":3600},
            "cookieHeader":"unused=fixture","expiresAtMs":1700003600000}"""

        override fun oauthCallbackContractJson() = wire.encodeToString(OAuthCallbackContract.serializer(), contract)
        override fun buildOAuthAuthorizeUrl(stateHex32: String): String {
            check(stateHex32.matches(Regex("[0-9a-f]{32}")))
            val redirect = "${contract.urlPrefix}?login_type=${contract.loginType}&surl=${contract.surl}"
            return "https://graph.qq.com/oauth2.0/authorize?display=mobile&client_id=100497308" +
                "&response_type=code&redirect_uri=" + URLEncoder.encode(redirect, "UTF-8") +
                "&state=$stateHex32&from=fixture"
        }

        override fun createAttempt() = LoginAttemptHandle().also {
            check(active == null)
            active = it
            created++
        }

        override fun exchangeOAuthCodeJson(
            attempt: LoginAttemptHandle, code: String, cookieHeader: String, nowMs: Long
        ): String {
            check(active === attempt && code == "test+code" && nowMs == 1_700_000_000_000L)
            check(cookieHeader == "fixture=v")
            exchanges++
            onExchange()
            return result
        }

        override fun cancelAttempt(attempt: LoginAttemptHandle) {
            check(active === attempt)
            cancelled++
            onCancel()
        }

        override fun destroyAttempt(attempt: LoginAttemptHandle?) {
            check(active === attempt)
            active = null
            destroyed++
        }

        override fun checkExpired(credentialJson: String) = false
    }

    private fun CoroutineScope.runtime() = AccountRuntime.assemble(
        vault = vault,
        workerScope = this,
        now = { now },
        nowEpochMs = { epoch },
        loginBridge = bridge,
        sender = AccountHttpSender { url, body, cookie ->
            assertEquals(Gateway.STANDARD.url, url)
            probes++
            check("qm_keyst=synthetic-test-only" in requireNotNull(cookie) && "unused=" !in cookie)
            val request = wire.parseToJsonElement(body).jsonObject
            val call = request.getValue("req_0").jsonObject
            val data = when (call.getValue("method").jsonPrimitive.content) {
                "CgiGetDiss" -> {
                    assertNotNull(cookie)
                    """{"dirinfo":{"id":10,"dirid":201,"title":"我喜欢","uin":"505",
                       "creator":{"musicid":505,"nick":"合成昵称"}},
                       "songlist":[],"songlist_size":0,"total_song_num":0,"hasmore":0}"""
                }
                "GetPlaylistByUin" -> {
                    assertNotNull(cookie)
                    """{"total":0,"bFinish":true,"v_playlist":[]}"""
                }
                else -> error("Unexpected method")
            }
            HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":$data}}""")
        }
    )

    private fun deliver(login: OAuthLogin, worker: Executor = login.worker) {
        val controller = LoginNavigationController(login.contract)
        val entry = login.mobileAuthorizationUrl
        assertTrue(controller.prepareInitialLoad(entry, login.machine.state) is InitialLoadDecision.Allow)
        assertEquals("https://graph.qq.com/oauth2.0/authorize", entry.substringBefore('?'))
        val params = URI(entry).rawQuery.split('&').associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        assertEquals("fixture", params["from"])
        assertEquals("mobile", params["display"])
        assertEquals("100497308", params["client_id"])
        assertEquals("code", params["response_type"])
        assertEquals(login.attempt.state, params["state"])
        val redirect = params.getValue("redirect_uri")
        val contract = bridge.contract
        assertEquals("${contract.urlPrefix}?login_type=${contract.loginType}&surl=${contract.surl}", redirect)
        val callback = "$redirect&state=${params.getValue("state")}&code=test+code"
        controller.onPageStarted(entry)
        controller.onPageFinished(entry, entry)
        val decision = controller.decideOverrideUrlLoading(callback, true, "GET", entry, login.machine.state)
            as NavigationDecision.ConsumeCallback
        dispatchOAuthCallback(login.machine, login.attempt, worker, decision.source, decision.target, { fail() }) {
            assertEquals(Gateway.STANDARD.url, it)
            "fixture=v"
        }
    }

    private suspend fun awaitStatus(login: OAuthLogin, ready: (OAuthStatus) -> Boolean) {
        withTimeout(5000) { while (!ready(login.status)) delay(5) }
    }

    @Test fun runtimeWaitsForExplicitConfirmationBeforeCommit() = runBlocking {
        val runtime = runtime()
        assertNull(runtime.accounts.current())
        val login = runtime.newOAuthLogin()
        assertEquals(OAuthStatus.Browsing, login.status)
        deliver(login)
        awaitStatus(login) { it is OAuthStatus.Confirm }
        val confirm = login.status as OAuthStatus.Confirm
        assertEquals("合成昵称", confirm.nickname)
        assertNull(runtime.accounts.current())
        assertEquals(2, probes)
        assertEquals(1, bridge.exchanges)
        assertEquals(0, bridge.destroyed)
        assertTrue(store.read().rows.isEmpty())
        confirm.accept()
        awaitStatus(login) { it == OAuthStatus.Committed }
        withTimeout(5000) { while (runtime.accounts.current()?.nickname != confirm.nickname) delay(5) }
        val restored = AccountVault(store, keys)
        assertEquals(Channel.QQ_OAUTH, restored.pointer().channel)
        assertEquals("505", restored.pointer().accountKey)
        assertEquals(1L, restored.pointer().generation)
        assertTrue(restored.withSession(restored.pointer()) {
            val session = decodeStoredSession(it).session
            assertEquals(2, session.loginType)
            assertEquals(1_700_000_000L, session.musickeyCreateTime)
            assertEquals(3600L, session.keyExpiresIn)
            assertFalse(it.decodeToString().contains("unused="))
        })
        assertEquals(1, bridge.cancelled)
        assertEquals(1, bridge.destroyed)
    }

    @Test fun cancelledConfirmationAndLateClickCannotPublish() = runBlocking {
        val login = runtime().newOAuthLogin()
        deliver(login)
        awaitStatus(login) { it is OAuthStatus.Confirm }
        val stale = login.status as OAuthStatus.Confirm
        login.cancel()
        stale.accept()
        assertEquals(LoginState.Cancelled, login.machine.state)
        assertEquals(OAuthStatus.Cancelled, login.status)
        assertEquals(Active(), vault.pointer())
    }

    @Test fun qrCommitWhileWaitingForConfirmationInvalidatesTheOAuthAttempt() = runBlocking {
        val login = runtime().newOAuthLogin()
        deliver(login)
        awaitStatus(login) { it is OAuthStatus.Confirm }
        val qr = vault.login(0, "synthetic-qr", Channel.QR, byteArrayOf(1))
        (login.status as OAuthStatus.Confirm).accept()
        awaitStatus(login) { it == OAuthStatus.Failed }
        assertEquals(qr, vault.pointer())
    }

    @Test fun oauthBusinessDetailsSurviveStopAndCancelIsSilent() = runBlocking {
        val runtime = runtime()
        bridge.onExchange = { throw LoginBridgeFailure(LoginBridgeError.LOGIN_BUSINESS, -13,
            """{"code":20279,"message":"private-marker"}""") }
        val login = runtime.newOAuthLogin()
        deliver(login)
        awaitStatus(login) { it == OAuthStatus.ChallengeStopped }
        assertEquals(my.elyms.music.domain.LoginIssue.DeviceLimit, login.issue)
        bridge.onExchange = { throw LoginBridgeFailure(LoginBridgeError.CANCELLED, -15) }
        val cancelled = runtime.newOAuthLogin()
        deliver(cancelled)
        awaitStatus(cancelled) { it == OAuthStatus.Cancelled }
        assertNull(cancelled.issue)
    }

    @Test fun exchangeFailureTimeoutAndRateLimitStayUncommitted() = runBlocking {
        val runtime = runtime()
        bridge.onExchange = { throw LoginBridgeFailure(LoginBridgeError.NETWORK, 503) }
        val failed = runtime.newOAuthLogin()
        deliver(failed)
        awaitStatus(failed) { it == OAuthStatus.Failed }
        assertEquals(LoginState.Failed, failed.machine.state)
        bridge.onExchange = { throw LoginBridgeFailure(LoginBridgeError.NETWORK, 429) }
        val stopped = runtime.newOAuthLogin()
        deliver(stopped)
        awaitStatus(stopped) { it == OAuthStatus.ChallengeStopped }
        val expired = runtime.newOAuthLogin()
        now = expired.attempt.deadline
        assertEquals(OAuthStatus.Failed, expired.status)
        assertNull(runtime.accounts.current())
    }

    @Test fun identityConflictAndExpiredErrorsNeverReachProbesOrStorage() = runBlocking {
        val runtime = runtime()
        for (failure in listOf(
            LoginBridgeFailure(LoginBridgeError.PROTOCOL, -16),
            LoginBridgeFailure(LoginBridgeError.CREDENTIAL_EXPIRED, -11)
        )) {
            bridge.onExchange = { throw failure }
            val login = runtime.newOAuthLogin()
            deliver(login)
            awaitStatus(login) { it == OAuthStatus.Failed }
        }
        bridge.onExchange = {}
        val original = bridge.result
        for (bad in listOf(
            original.replace("str_musicid\":\"505", "str_musicid\":\"506"),
            original.replace("1700003600000", "1700000000000")
        )) {
            bridge.result = bad
            val login = runtime.newOAuthLogin()
            deliver(login)
            awaitStatus(login) { it == OAuthStatus.Failed }
        }
        assertEquals(4, bridge.exchanges)
        assertEquals(4, bridge.destroyed)
        assertEquals(0, probes)
        assertTrue(store.read().rows.isEmpty())
    }

    @Test fun cancelDuringExchangeDropsLateSuccessAndClosesOnce() = runBlocking {
        val entered = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val done = CountDownLatch(1)
        bridge.onExchange = {
            entered.countDown()
            check(cancelled.await(5, TimeUnit.SECONDS))
        }
        bridge.onCancel = { cancelled.countDown() }
        val login = runtime().newOAuthLogin()
        deliver(login, Executor { task ->
            login.worker.execute {
                try { task.run() } finally { done.countDown() }
            }
        })
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        login.cancel()
        login.cancel()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(OAuthStatus.Cancelled, login.status)
        assertEquals(1, bridge.cancelled)
        assertEquals(1, bridge.destroyed)
        assertEquals(0, probes)
        assertTrue(store.read().rows.isEmpty())
    }

    @Test fun unavailableFailsBeforeBrowsingWithoutFallback() = runBlocking {
        bridge.isAvailable = false
        val runtime = runtime()
        val error = assertThrows(LoginBridgeFailure::class.java) { runtime.newOAuthLogin() }
        assertEquals(LoginBridgeError.UNAVAILABLE, error.reason)
        assertEquals(-17L, error.statusCode)
        assertEquals(0, bridge.created)
        assertEquals(0, probes)
        assertTrue(store.read().rows.isEmpty())
    }

    @Test fun bridgeContractDrivesBothNavigationAndMachineAndRejectsWrongStateBeforeCookies() = runBlocking {
        bridge.contract = OAuthCallbackContract(
            "callback.invalid", "/return", "7", "https://target.invalid/", "https://callback.invalid/return"
        )
        val login = runtime().newOAuthLogin()
        val controller = LoginNavigationController(login.contract)
        val wrong = "https://callback.invalid/return?login_type=7&surl=https://target.invalid/&state=wrong&code=test"
        assertTrue(controller.decideInterceptRequest(wrong, false, "GET") is RequestInterceptDecision.Block)
        var rejected = false
        dispatchOAuthCallback(login.machine, login.attempt, login.worker, login.mobileAuthorizationUrl,
            wrong, { rejected = true }) { error("状态不符时禁止读取 Cookie") }
        assertTrue(rejected)
        assertEquals(0, bridge.exchanges)
        deliver(login)
        awaitStatus(login) { it is OAuthStatus.Confirm }
        epoch += 3_600_000
        (login.status as OAuthStatus.Confirm).accept()
        awaitStatus(login) { it == OAuthStatus.Failed }
        assertTrue(store.read().rows.isEmpty())
    }
}
