package my.elyms.music.data.account

import org.junit.Assert.*
import org.junit.Test

class ExternalJumpPolicyTest {
    private val page = "https://xui.ptlogin2.qq.com/cgi-bin/xlogin"
    private val jump = "wtloginmqq://ptlogin/qlogin"

    private fun confirmed() = LoginNavigationController(testOAuthContract).apply {
        onPageStarted(page)
        assertTrue(onPageFinished(page, page) is PageFinishedDecision.Confirmed)
    }

    private fun LoginNavigationController.navigate(url: String, main: Boolean) =
        decideOverrideUrlLoading(url, main, "GET", page, LoginState.AwaitingCallback)

    @Test
    fun exactJumpRequiresConfirmationFromMainFrameAndHiddenIframe() {
        for (main in listOf(true, false)) {
            for (url in listOf(jump, "$jump?p=a%2Fb%23c&v=1")) {
                val controller = confirmed()
                val result = controller.navigate(url, main) as NavigationDecision.ExternalJump
                val pending = result.decision as ExternalJumpDecision.PendingConfirmation
                assertEquals(url, pending.targetUrl)
                assertEquals(listOf("com.tencent.mobileqq", "com.tencent.tim"), pending.packages)
                assertSame(pending, controller.activeExternalJump())
            }
        }
    }

    @Test
    fun malformedQqLinksReportRuleMismatchWithoutCreatingAPrompt() {
        val controller = confirmed()
        val rejected = NavigationDecision.ExternalJump(
            ExternalJumpDecision.Rejected(ExternalJumpRejectReason.RULE_MISMATCH)
        )
        for (url in listOf(
            "wtloginmqq://ptlogin.evil.com/qlogin",
            "wtloginmqq://user@ptlogin/qlogin",
            "wtloginmqq://ptlogin:443/qlogin",
            "WTLOGINMQQ://ptlogin/qlogin",
            "wtloginmqq://PTLOGIN/qlogin",
            "wtloginmqq://ptlogin/QLogin",
            "wtloginmqq://ptlogin/%71login",
            "$jump/", "$jump/extra", "$jump#", "$jump?p=1#fragment", "$jump\n"
        )) {
            assertFalse(url, isAllowedExternalJump(url))
            assertEquals(url, rejected, controller.navigate(url, main = true))
            assertEquals(url, rejected, controller.navigate(url, main = false))
            assertNull(controller.activeExternalJump())
        }
    }

    @Test
    fun similarSchemesAreBlockedBeforeAnyPrompt() {
        val controller = confirmed()
        for (url in listOf("wtloginmqq2://ptlogin/qlogin", "wtloginmq://ptlogin/qlogin", "intent://ptlogin/qlogin")) {
            assertFalse(isAllowedExternalJump(url))
            assertTrue(controller.navigate(url, main = true) is NavigationDecision.Reject)
            assertTrue(controller.navigate(url, main = false) is NavigationDecision.Reject)
            assertNull(controller.activeExternalJump())
        }
    }

    @Test
    fun limitCountsUtf8BytesIncludingTheQuery() {
        val prefix = "$jump?p="
        val atLimit = prefix + "a".repeat(8192 - prefix.length - 3) + "中"
        assertTrue(isAllowedExternalJump(atLimit))
        assertFalse(isAllowedExternalJump(atLimit + "a"))
    }

    @Test
    fun earlyIframeJumpIsRejectedAndOnlyAFreshRequestCanPromptAfterPageFinish() {
        val controller = LoginNavigationController(testOAuthContract)
        controller.onPageStarted(page)
        assertEquals(
            NavigationDecision.ExternalJump(
                ExternalJumpDecision.Rejected(ExternalJumpRejectReason.UNCONFIRMED_ORIGIN)
            ),
            controller.navigate(jump, main = false)
        )
        controller.onPageFinished(page, page)
        assertNull(controller.activeExternalJump())
        val retry = controller.navigate(jump, main = false) as NavigationDecision.ExternalJump
        assertTrue(retry.decision is ExternalJumpDecision.PendingConfirmation)
    }
}
