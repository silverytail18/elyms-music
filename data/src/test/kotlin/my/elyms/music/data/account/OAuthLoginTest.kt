package my.elyms.music.data.account

import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import my.elyms.music.data.protocol.Gateway
import my.elyms.music.data.protocol.wire
import org.junit.Assert.*
import org.junit.Test

class OAuthLoginTest {
    private val store = MemoryStore()
    private val keys = TestKeys()
    private val vault = AccountVault(store, keys)
    private var now = 0L
    private var exchangeStatus = 200

    private fun CoroutineScope.runtime() = AccountRuntime.assemble(
        vault = vault,
        workerScope = this,
        now = { now },
        socketFactory = QrSocketFactory { _, _ -> error("Unexpected QR socket") },
        sender = AccountHttpSender { url, body, cookie ->
            assertEquals(Gateway.STANDARD.url, url)
            val request = wire.parseToJsonElement(body).jsonObject
            val call = request.getValue("req_0").jsonObject
            val data = when (call.getValue("method").jsonPrimitive.content) {
                "QQLogin" -> {
                    assertNull(cookie)
                    assertEquals("QQConnectLogin.LoginServer", call.getValue("module").jsonPrimitive.content)
                    assertEquals("2", request.getValue("comm").jsonObject.getValue("tmeLoginType").jsonPrimitive.content)
                    assertEquals("test+code", call.getValue("param").jsonObject.getValue("code").jsonPrimitive.content)
                    if (exchangeStatus != 200) return@AccountHttpSender HttpResponse(exchangeStatus, "")
                    """{"musicid":505,"musickey":"synthetic-test-only"}"""
                }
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

    private fun deliver(login: OAuthLogin) {
        val controller = LoginNavigationController()
        val entry = mobileAuthorizationUrl(login.attempt)
        assertTrue(controller.prepareInitialLoad(entry, login.machine.state) is InitialLoadDecision.Allow)
        assertEquals("https://graph.qq.com/oauth2.0/authorize", entry.substringBefore('?'))
        val params = URI(entry).rawQuery.split('&').associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        assertEquals("mobile", params["display"])
        assertEquals("100497308", params["client_id"])
        assertEquals("code", params["response_type"])
        assertEquals(login.attempt.state, params["state"])
        val redirect = params.getValue("redirect_uri")
        assertEquals("https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/", redirect)
        val callback = "$redirect&state=${params.getValue("state")}&code=test+code"
        controller.onPageStarted(entry)
        controller.onPageFinished(entry, entry)
        val decision = controller.decideOverrideUrlLoading(callback, true, "GET", entry, login.machine.state)
            as NavigationDecision.ConsumeCallback
        login.worker.execute {
            login.machine.callback(login.attempt.attemptId, decision.source, decision.target, true)
        }
    }

    private suspend fun awaitStatus(login: OAuthLogin, ready: (OAuthStatus) -> Boolean) {
        withTimeout(5000) { while (!ready(login.status)) delay(5) }
    }

    @Test fun runtimeWaitsForExplicitConfirmationBeforeCommit() = runBlocking {
        val runtime = runtime()
        val login = runtime.newOAuthLogin()
        assertEquals(OAuthStatus.Browsing, login.status)
        deliver(login)
        awaitStatus(login) { it is OAuthStatus.Confirm }
        val confirm = login.status as OAuthStatus.Confirm
        assertEquals("合成昵称", confirm.nickname)
        assertNull(runtime.accounts.current())
        confirm.accept()
        awaitStatus(login) { it == OAuthStatus.Committed }
        withTimeout(5000) { while (runtime.accounts.current()?.nickname != confirm.nickname) delay(5) }
        val restored = AccountVault(store, keys)
        assertEquals(Channel.QQ_OAUTH, restored.pointer().channel)
        assertEquals("505", restored.pointer().accountKey)
        assertEquals(1L, restored.pointer().generation)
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

    @Test fun exchangeFailureTimeoutAndRateLimitStayUncommitted() = runBlocking {
        val runtime = runtime()
        exchangeStatus = 503
        val failed = runtime.newOAuthLogin()
        deliver(failed)
        awaitStatus(failed) { it == OAuthStatus.Failed }
        assertEquals(LoginState.Failed, failed.machine.state)
        exchangeStatus = 429
        val stopped = runtime.newOAuthLogin()
        deliver(stopped)
        awaitStatus(stopped) { it == OAuthStatus.ChallengeStopped }
        val expired = runtime.newOAuthLogin()
        now = expired.attempt.deadline
        assertEquals(OAuthStatus.Failed, expired.status)
        assertNull(runtime.accounts.current())
    }
}
