package my.elyms.music.data.account

import java.net.URLEncoder
import org.junit.Assert.*
import org.junit.Test

class QqLoginReturnTest {
    private val page = "https://xui.ptlogin2.qq.com/cgi-bin/xlogin"
    private val jump = "https://ssl.ptlogin2.qq.com/jump?u1=https%3A%2F%2Fconnect.qq.com" +
        "&pt_report=1&style=35&pt_browser=Chrome&pt_3rd_aid=100497308"
    private val outer = "wtloginmqq://ptlogin/qlogin?p="
    private val browser = "&schemacallback=googlechrome%3A%2F%2F"
    private val ticket = "&clientuin=7&clientkey=synthetic&keyindex=19"
    private val controller = LoginNavigationController(testOAuthContract)
    private val waiting = LoginState.AwaitingCallback

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun finishPage(url: String): ConfirmedMainFramePage {
        controller.onPageStarted(url)
        return (controller.onPageFinished(url, url) as PageFinishedDecision.Confirmed).page
    }

    private fun prefix(route: QqLoginReturn) =
        strictPercentDecode(route.launchUrl.substringAfter("&schemacallback="))!!

    @Test fun defaultLaunchPreservesBrowserHintAndDoesNotArmCustomReturn() {
        val origin = finishPage(page)
        for (raw in listOf(outer + encode(jump) + browser, outer + encode(jump))) {
            val decision = ExternalJumpCommitDecision.ReadyToLaunch(raw, EXTERNAL_JUMP_PACKAGES)
            val route = checkNotNull(prepareQqLaunch(decision, origin))
            assertEquals(raw, route.launchUrl)
            assertNull(route.pendingReturn)
        }
    }

    @Test fun browserHintIsReplacedOnceAndBoundToEachLaunch() {
        val origin = finishPage(page)
        val raw = outer + encode(jump)
        val first = QqLoginReturn.prepare(raw + browser, origin)!!
        val second = QqLoginReturn.prepare(raw, origin)!!
        for (route in listOf(first, second)) {
            assertTrue(isAllowedExternalJump(route.launchUrl))
            assertEquals(raw, route.launchUrl.substringBefore('&'))
            assertFalse(route.launchUrl.contains("googlechrome"))
            assertEquals(1, route.launchUrl.count { it == '&' })
            assertTrue(prefix(route).startsWith("my.elyms.music://ptlogin/jump?id="))
            assertTrue(prefix(route).endsWith("&url="))
        }
        assertNotEquals(prefix(first), prefix(second))
        assertNull(second.consume(prefix(first) + jump + ticket, controller, page, waiting))
    }

    @Test fun invalidLaunchCannotFallBackToTheOriginalBrowserHint() {
        val origin = finishPage(page)
        val raw = outer + encode(jump)
        for (bad in listOf(
            raw + browser + browser, raw + "&p=x", raw + "&other=x", raw.replace("ptlogin/", "other/"),
            outer + encode(jump.replace("connect.qq.com", "connect.qq.com.invalid")),
            outer + encode(jump.replace("/jump?", "/jump/extra?")),
            outer + encode(jump + "&pt_report=1"), outer + encode(jump + "&sig=x"),
            outer + encode(jump.replace("https:", "http:")), outer + encode(jump + "#")
        )) assertNull(QqLoginReturn.prepare(bad, origin))
    }

    @Test fun onlyExactIntermediateWithOriginalFieldsCanEnterWebViewOnce() {
        val origin = finishPage(page)
        val route = QqLoginReturn.prepare(outer + encode(jump), origin)!!
        val start = prefix(route)
        val valid = start + jump + ticket
        for (bad in listOf(
            valid.replace("://ptlogin/", "://ptlogin.invalid/"), valid.replace("/jump?id", "/jump/?id"),
            valid.replace("ssl.ptlogin2.qq.com", "ssl.ptlogin2.qq.com.invalid"),
            valid.replace(".com/jump", ".com:443/jump"), valid.replace("style=35", "style=1"),
            valid.replace("connect.qq.com", "evil.invalid"), valid + "&keyindex=1", valid + "#",
            valid + "&openid=x", valid + "&code=x", valid + "&url=x", start + jump,
            start + "https://y.qq.com/portal/wx_redirect.html", valid + "x".repeat(8192)
        )) assertNull(route.consume(bad, controller, page, waiting))
        assertNull(route.consume(valid, controller, page, LoginState.Cancelled))
        assertNull(route.consume(valid, controller, "https://graph.qq.com/", waiting))
        assertEquals(origin, controller.confirmedPage())
        val result = route.consume(start + encode(jump + ticket), controller, page, waiting)
        assertEquals(jump + ticket, result)
        assertNull(route.consume(valid, controller, page, waiting))
        assertTrue(controller.prepareInitialLoad(result, waiting) is InitialLoadDecision.Allow)
        assertNull(controller.confirmedPage())
        assertEquals(jump + ticket, controller.pendingTarget())
    }

    @Test fun reloadAndContainmentInvalidateReturnEvenForTheSameUrl() {
        val route = QqLoginReturn.prepare(outer + encode(jump), finishPage(page))!!
        val next = QqLoginReturn.prepare(outer + encode(jump), finishPage(page))!!
        assertNull(route.consume(prefix(route) + jump + ticket, controller, page, waiting))
        controller.onPageStarted("https://invalid.example/")
        assertNull(next.consume(prefix(next) + jump + ticket, controller, page, waiting))
        assertTrue(controller.isContainmentTriggered())
    }

    @Test fun confirmedIframeJumpReturnsViaWebViewAndOnlyMatchingStateExchanges() {
        val gateway = object : AuthGateway {
            var exchanges = 0
            override fun exchange(code: String, cookieHeader: String): Candidate {
                assertEquals("demo+value", code)
                exchanges++
                return Candidate("7", byteArrayOf(1))
            }
            override fun read(candidate: Candidate) = fakeIdentity()
        }
        val machine = LoginMachine(AccountVault(MemoryStore(), TestKeys()), gateway, testOAuthContract) { 0L }
        val attempt = machine.begin()
        finishPage(page)
        val request = controller.decideOverrideUrlLoading(
            outer + encode(jump) + browser, false, "GET", page, machine.state
        ) as NavigationDecision.ExternalJump
        val pending = request.decision as ExternalJumpDecision.PendingConfirmation
        val launch = controller.confirmExternalJump(
            pending, page, machine.state, attempt.attemptId, attempt.attemptId, true, 0L,
            attempt.deadline, attempt.generation, attempt.generation
        ) as ExternalJumpCommitDecision.ReadyToLaunch
        assertNull(controller.activeExternalJump())
        assertFalse(controller.isContainmentTriggered())
        val route = QqLoginReturn.prepare(launch.targetUrl, pending.origin)!!
        var current = route.consume(prefix(route) + jump + ticket, controller, page, machine.state)!!
        assertTrue(controller.prepareInitialLoad(current, machine.state) is InitialLoadDecision.Allow)
        fun navigate(url: String) = controller.decideOverrideUrlLoading(url, true, "GET", current, machine.state)
        val callback = "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https%3A%2F%2Fy.qq.com%2F" +
            "&code=demo+value&state=${attempt.state}"
        assertTrue(navigate(callback) is NavigationDecision.Reject)
        finishPage(current)
        for (next in listOf("https://ssl.ptlogin2.graph.qq.com/check_sig", "https://connect.qq.com/")) {
            assertTrue(navigate(next) is NavigationDecision.AllowMainFrame)
            assertSame(RequestInterceptDecision.Allow, controller.decideInterceptRequest(next, true, "GET"))
            finishPage(next)
            current = next
        }
        for (bad in listOf(
            callback.replace("y.qq.com/", "y.qq.com.invalid/"), callback + "&sig=x",
            callback + "&openid=x", callback + "&state=x", callback + "#fragment"
        )) assertTrue(navigate(bad) is NavigationDecision.Reject)
        fun deliver(url: String): Boolean {
            val decision = navigate(url) as NavigationDecision.ConsumeCallback
            return machine.callback(attempt.attemptId, decision.source, decision.target, true)
        }
        assertFalse(deliver(callback.replace(attempt.state, "wrong")))
        assertEquals(0, gateway.exchanges)
        assertTrue(deliver(callback))
        assertEquals(1, gateway.exchanges)
        assertEquals(LoginState.Committed, machine.state)
    }
}
