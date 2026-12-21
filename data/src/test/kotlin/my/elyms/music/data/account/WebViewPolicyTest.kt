package my.elyms.music.data.account

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM unit tests for revised T04 WebView navigation policy, Execution Points A–D,
 * `wtloginmqq://ptlogin/qlogin` external-jump decisions, and cross-attempt cleanup gating.
 *
 * Note: Android framework WebView API behaviors (`WebView.loadUrl`, Chromium redirect
 * dispatch, `CookieManager`/`WebStorage` platform bindings, and system `startActivity`)
 * are not directly executable in JVM unit tests and remain tracked for K80 real-device
 * verification per `docs/t04-webview-spec.md`.
 */
class WebViewPolicyTest {

    private val authUrl = "https://graph.qq.com/oauth2.0/authorize?display=mobile&state=0123456789abcdef"
    private val xloginUrl = "https://xui.ptlogin2.qq.com/cgi-bin/xlogin?style=35"
    private val validState = "0123456789abcdef0123456789abcdef"

    private fun validCallback(state: String = validState, code: String = "SAFE_CODE") =
        "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https%3A%2F%2Fy.qq.com%2F&state=$state&code=$code"

    @Test
    fun restrictionSpecEnablesControlledJsAndDomStorageWhileLockingHighRiskSwitches() {
        val defaults = WebViewRestrictionSpec()
        assertTrue(defaults.javascript)
        assertTrue(defaults.domStorage)
        assertFalse(defaults.fileAccess)
        assertFalse(defaults.contentAccess)
        assertFalse(defaults.mixedContent)
        assertFalse(defaults.debugging)
        assertFalse(defaults.javascriptBridge)
        assertFalse(defaults.thirdPartyCookies)

        // Explicit opt-out of JS/DOM Storage remains constructible without hard assertion.
        val disabled = WebViewRestrictionSpec(javascript = false, domStorage = false)
        assertFalse(disabled.javascript)
        assertFalse(disabled.domStorage)

        assertThrows(IllegalArgumentException::class.java) { WebViewRestrictionSpec(fileAccess = true) }
        assertThrows(IllegalArgumentException::class.java) { WebViewRestrictionSpec(contentAccess = true) }
        assertThrows(IllegalArgumentException::class.java) { WebViewRestrictionSpec(mixedContent = true) }
        assertThrows(IllegalArgumentException::class.java) { WebViewRestrictionSpec(debugging = true) }
        assertThrows(IllegalArgumentException::class.java) { WebViewRestrictionSpec(javascriptBridge = true) }
        assertThrows(IllegalArgumentException::class.java) { WebViewRestrictionSpec(thirdPartyCookies = true) }
    }

    @Test
    fun nineHostExactHttpsAllowlistMatchesValidHostsAndRejectsSpoofingAndMalformedUrls() {
        val allowed = listOf(
            "https://graph.qq.com/oauth2.0/authorize?display=mobile",
            "https://graph.qq.com/oauth2.0/show?which=Login",
            "https://connect.qq.com",
            "https://connect.qq.com/toc/auth_manager",
            "https://openmobile.qq.com/oauth2.0/m_authorize?display=mobile",
            "https://open.mobile.qq.com/sdk/qqapi.js",
            "https://qm.qq.com/opensdkul/demo",
            "https://xui.ptlogin2.qq.com/cgi-bin/xlogin?style=35",
            "https://ssl.ptlogin2.qq.com/login",
            "https://ssl.ptlogin2.graph.qq.com/check_sig?pttype=1",
            "https://ui.ptlogin2.qq.com/cgi-bin/login"
        )
        for (url in allowed) {
            assertTrue("Expected allowed: $url", allowedPage(url))
        }

        val oversized = "https://graph.qq.com/oauth2.0/authorize?pad=" + "a".repeat(MAX_OAUTH_URL_BYTES)
        val rejected = listOf(
            null,
            "",
            "http://graph.qq.com/oauth2.0/authorize",
            "HTTPS://graph.qq.com/oauth2.0/authorize",
            "https://GRAPH.QQ.COM/oauth2.0/authorize",
            "https://evil.graph.qq.com/oauth2.0/authorize",
            "https://graph.qq.com.evil.invalid/oauth2.0/authorize",
            "https://a.xui.ptlogin2.qq.com/cgi-bin/xlogin",
            "https://y.qq.com/portal/wx_redirect.html",
            "https://qq.com/",
            "https://user@graph.qq.com/oauth2.0/authorize",
            "https://user:pass@xui.ptlogin2.qq.com/cgi-bin/xlogin",
            "https://graph.qq.com:443/oauth2.0/authorize",
            "https://graph.qq.com:8443/oauth2.0/authorize",
            "https://graph.qq.com/oauth2.0/authorize#frag",
            "https://graph.qq.com/oauth2.0/authorize/..",
            "https://graph.qq.com/oauth2.0/./authorize",
            "https://graph.qq.com/oauth2.0/authorize%2f",
            "https://graph.qq.com/oauth2.0/authorize%2F",
            "https://graph.qq.com/oauth2.0/authorize%5c",
            "https://graph.qq.com/oauth2.0/authorize%2e%2e",
            "https://graph.qq.com/oauth2.0/authorize%00",
            "https://graph.qq.com/oauth2.0/authorize%ZZ",
            "https://graph.qq.com/oauth2.0/authorize\n",
            oversized,
            "file:///etc/hosts",
            "content://my.elyms.music/secret",
            "javascript:alert(1)",
            "intent://scan/#Intent;end",
            "wtloginmqq://ptlogin/qlogin"
        )
        for (url in rejected) {
            assertFalse("Expected rejected: $url", allowedPage(url))
        }
    }

    @Test
    fun callbackCandidateAndStrictParamSetPreservePlusAndRejectMalformedInputs() {
        val valid = validCallback(code = "abc+def_123")
        assertTrue(isCallbackCandidate(valid))
        assertTrue(hasValidCallbackShape(valid))
        // Strict percent-decoding preserves literal '+' instead of turning it into space.
        assertEquals("abc+def_123", callbackCode(valid, validState))

        // Broad callback candidate detection catches malformed/trick URLs so they never slip past.
        for (candidate in listOf(
            "https://y.qq.com/portal/wx_redirect.html?bad=1",
            "http://y.qq.com/portal/wx_redirect.html?login_type=1",
            "https://y.qq.com:443/portal/wx_redirect.html?login_type=1",
            "https://y.qq.com/portal/wx_redirect.html#frag",
            "https://y.qq.com/portal/a/../wx_redirect.html",
            "https://y.qq.com/portal/a/..%2fwx_redirect.html"
        )) {
            assertTrue("Expected callback candidate: $candidate", isCallbackCandidate(candidate))
            assertNull("Expected callbackCode null: $candidate", callbackCode(candidate, validState))
        }

        assertFalse(isCallbackCandidate("https://y.qq.com/portal/other.html"))
        assertFalse(isCallbackCandidate("https://y.qq.com.evil.invalid/portal/wx_redirect.html"))

        val badCallbacks = listOf(
            "$valid&extra=1",
            "$valid&code=dup",
            "$valid&state=$validState",
            "$valid#fragment",
            valid.replace("login_type=1", "login_type=2"),
            valid.replace("surl=https%3A%2F%2Fy.qq.com%2F", "surl=https%3A%2F%2Fevil.invalid%2F"),
            valid.replace("code=abc+def_123", "code="),
            valid.replace("code=abc+def_123", "code=%ZZ"),
            valid.replace("code=abc+def_123", "code=%00bad"),
            valid.replace("https://y.qq.com", "https://y.qq.com:443"),
            valid.replace("https://y.qq.com", "http://y.qq.com"),
            valid.replace("wx_redirect.html", "wx_redirect.html/extra")
        )
        for (bad in badCallbacks) {
            assertNull("Expected callback rejected: $bad", callbackCode(bad, validState))
        }
        assertNull(callbackCode(valid, "wrong_state"))
        assertNull(callbackCode(valid, ""))
    }

    @Test
    fun executionPointAInitialLoadRequiresAwaitingCallbackAndNeverPreConfirmsOrigin() {
        val controller = LoginNavigationController()
        assertEquals(
            InitialLoadDecision.Reject(InitialLoadRejectReason.NOT_AWAITING_CALLBACK),
            controller.prepareInitialLoad(authUrl, LoginState.Idle)
        )
        assertEquals(
            InitialLoadDecision.Reject(InitialLoadRejectReason.DISALLOWED_URL),
            controller.prepareInitialLoad("https://evil.invalid/oauth", LoginState.AwaitingCallback)
        )
        assertEquals(
            InitialLoadDecision.Allow(authUrl),
            controller.prepareInitialLoad(authUrl, LoginState.AwaitingCallback)
        )
        assertEquals(authUrl, controller.pendingTarget())
        assertNull(controller.confirmedPage())
    }

    @Test
    fun executionPointBEnforcesConfirmedOriginCallbackIsolationAndSubframeBan() {
        var dismissed = 0
        val controller = LoginNavigationController(onDismissExternalJumpPrompt = { dismissed++ })
        val cb = validCallback()

        // Pending target alone is NOT a confirmed origin -> callback rejected.
        controller.prepareInitialLoad(authUrl, LoginState.AwaitingCallback)
        controller.onPageStarted(authUrl)
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.CALLBACK_UNCONFIRMED_ORIGIN),
            controller.decideOverrideUrlLoading(cb, true, "GET", authUrl, LoginState.AwaitingCallback)
        )

        // After onPageFinished with matching view.url -> confirmed origin established.
        val confirmed1 = controller.onPageFinished(authUrl, authUrl)
        assertNotNull(confirmed1)
        assertEquals(1L, confirmed1!!.pageToken)

        // Callback from subframe is rejected unconditionally.
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.CALLBACK_SUBFRAME),
            controller.decideOverrideUrlLoading(cb, false, "GET", authUrl, LoginState.AwaitingCallback)
        )

        // Callback when actual view.url mismatches confirmed page -> rejected.
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.CALLBACK_ORIGIN_MISMATCH),
            controller.decideOverrideUrlLoading(cb, true, "GET", xloginUrl, LoginState.AwaitingCallback)
        )

        // Callback with malformed params -> rejected (never falls through to generic allow).
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.CALLBACK_INVALID_SHAPE),
            controller.decideOverrideUrlLoading(
                "$cb&code=dup",
                true,
                "GET",
                authUrl,
                LoginState.AwaitingCallback
            )
        )

        // Valid main-frame callback from confirmed matching origin -> consumed.
        assertEquals(
            NavigationDecision.ConsumeCallback(source = authUrl, target = cb),
            controller.decideOverrideUrlLoading(cb, true, "GET", authUrl, LoginState.AwaitingCallback)
        )

        // Generic subframe HTTPS navigation (even to an allowlisted host) is blocked.
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.SUBFRAME_NAVIGATION_BLOCKED),
            controller.decideOverrideUrlLoading(xloginUrl, false, "GET", authUrl, LoginState.AwaitingCallback)
        )
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.SUBFRAME_NAVIGATION_BLOCKED),
            controller.decideOverrideUrlLoading(
                "https://evil.invalid/frame",
                false,
                "GET",
                authUrl,
                LoginState.AwaitingCallback
            )
        )

        // Active external jump prompt is dismissed on main-frame navigation to next allowlisted page.
        val jump = controller.decideOverrideUrlLoading(
            "wtloginmqq://ptlogin/qlogin?p=demo",
            false,
            "GET",
            authUrl,
            LoginState.AwaitingCallback
        )
        assertTrue(jump is NavigationDecision.ExternalJump && jump.decision is ExternalJumpDecision.PendingConfirmation)

        // Main-frame GET to allowlisted host -> allowed, invalidates confirmed origin & dismisses prompt.
        assertEquals(
            NavigationDecision.AllowMainFrame(xloginUrl),
            controller.decideOverrideUrlLoading(xloginUrl, true, "GET", authUrl, LoginState.AwaitingCallback)
        )
        assertNull(controller.confirmedPage())
        assertEquals(xloginUrl, controller.pendingTarget())
        assertEquals(1, dismissed)

        // Main-frame non-GET or disallowed host -> rejected.
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.UNSUPPORTED_METHOD),
            controller.decideOverrideUrlLoading(xloginUrl, true, "POST", authUrl, LoginState.AwaitingCallback)
        )
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.DISALLOWED_MAIN_FRAME_URL),
            controller.decideOverrideUrlLoading(
                "https://evil.invalid/login",
                true,
                "GET",
                authUrl,
                LoginState.AwaitingCallback
            )
        )
    }

    @Test
    fun executionPointCHandlesMainFramePostCallbackBlockingAndSubresourcePolicy() {
        val controller = LoginNavigationController()
        val cb = validCallback()

        // Main-frame GET and POST within 9-host allowlist -> allowed (first hop).
        assertEquals(
            RequestInterceptDecision.Allow,
            controller.decideInterceptRequest(authUrl, isForMainFrame = true, method = "GET")
        )
        assertEquals(
            RequestInterceptDecision.Allow,
            controller.decideInterceptRequest(
                "https://ssl.ptlogin2.qq.com/login",
                isForMainFrame = true,
                method = "POST"
            )
        )

        // Acceptance Case 1: Main-frame POST to non-allowlisted HTTPS host -> blocked before network send.
        assertEquals(
            RequestInterceptDecision.Block(RequestBlockReason.DISALLOWED_MAIN_FRAME_REQUEST),
            controller.decideInterceptRequest(
                "https://evil.invalid/steal",
                isForMainFrame = true,
                method = "POST"
            )
        )
        // Main-frame unsupported method even on allowlisted host -> blocked.
        assertEquals(
            RequestInterceptDecision.Block(RequestBlockReason.DISALLOWED_MAIN_FRAME_REQUEST),
            controller.decideInterceptRequest(authUrl, isForMainFrame = true, method = "DELETE")
        )

        // Acceptance Case 3a: Callback candidate blocked unconditionally in both main frame & subframe (GET/POST).
        for (mainFrame in listOf(true, false)) {
            for (method in listOf("GET", "POST")) {
                assertEquals(
                    RequestInterceptDecision.Block(RequestBlockReason.CALLBACK_CANDIDATE_BLOCKED),
                    controller.decideInterceptRequest(cb, isForMainFrame = mainFrame, method = method)
                )
            }
        }

        // Non-main-frame HTTPS CDN/captcha subresources -> allowed for GET/POST/HEAD/OPTIONS.
        for (method in listOf("GET", "POST", "HEAD", "OPTIONS")) {
            assertEquals(
                RequestInterceptDecision.Allow,
                controller.decideInterceptRequest(
                    "https://qq-web.cdn-go.cn/monorepo/526f1ebd/ptlogin/js/login_10.js",
                    isForMainFrame = false,
                    method = method
                )
            )
        }
        assertEquals(
            RequestInterceptDecision.Allow,
            controller.decideInterceptRequest(
                "https://captcha.gtimg.com/1/tcaptcha-frame",
                isForMainFrame = false,
                method = "GET"
            )
        )

        // Non-main-frame non-HTTPS, userinfo, oversized, or unsupported method -> blocked.
        for ((url, method) in listOf(
            "http://qq-web.cdn-go.cn/a.js" to "GET",
            "file:///etc/passwd" to "GET",
            "content://my.elyms.music/data" to "GET",
            "https://user@qq-web.cdn-go.cn/a.js" to "GET",
            "https://qq-web.cdn-go.cn/a.js" to "DELETE",
            ("https://qq-web.cdn-go.cn/" + "x".repeat(MAX_OAUTH_URL_BYTES)) to "GET"
        )) {
            assertEquals(
                RequestInterceptDecision.Block(RequestBlockReason.DISALLOWED_SUBRESOURCE_REQUEST),
                controller.decideInterceptRequest(url, isForMainFrame = false, method = method)
            )
        }

        // Acceptance Case 3b (documented platform residual risk): non-callback subframe HTTPS POST
        // cannot be separated from ordinary HTTPS subresources at Execution Point C, so C allows it,
        // while confirming it does NOT pollute confirmedMainFramePage or allow subframe GET/callback.
        assertEquals(
            RequestInterceptDecision.Allow,
            controller.decideInterceptRequest(
                "https://thirdparty.invalid/subframe-post",
                isForMainFrame = false,
                method = "POST"
            )
        )
        assertNull(controller.confirmedPage())
    }

    @Test
    fun executionPointDInvalidatesOriginOnRedirectMismatchAndLoadErrors() {
        var dismissed = 0
        val controller = LoginNavigationController(onDismissExternalJumpPrompt = { dismissed++ })

        // Confirm page 1 (token = 1).
        controller.prepareInitialLoad(authUrl, LoginState.AwaitingCallback)
        assertEquals(PageStartedDecision.PendingAllowed(authUrl), controller.onPageStarted(authUrl))
        val p1 = controller.onPageFinished(authUrl, authUrl)
        assertEquals(ConfirmedMainFramePage(authUrl, 1L), p1)

        // Duplicate onPageFinished for same already-confirmed URL preserves token.
        assertEquals(p1, controller.onPageFinished(authUrl, authUrl))

        // Open an external-jump confirmation prompt bound to p1.
        val jumpReq = (controller.evaluateExternalJump(
            "wtloginmqq://ptlogin/qlogin?p=1",
            authUrl,
            LoginState.AwaitingCallback
        ) as ExternalJumpDecision.PendingConfirmation)
        assertNotNull(controller.activeExternalJump())

        // Acceptance Case 2 (cross-origin 307/308 redirect reaches disallowed URL in onPageStarted):
        // origin and in-flight prompt are immediately invalidated; best-effort stop returned.
        assertEquals(
            PageStartedDecision.MismatchBestEffortStop,
            controller.onPageStarted("https://evil.invalid/redirected")
        )
        assertNull(controller.confirmedPage())
        assertNull(controller.activeExternalJump())
        assertEquals(1, dismissed)
        // Application-layer hard invariants: callback & external jump both rejected.
        assertEquals(
            NavigationDecision.Reject(NavigationRejectReason.CALLBACK_UNCONFIRMED_ORIGIN),
            controller.decideOverrideUrlLoading(
                validCallback(),
                true,
                "GET",
                "https://evil.invalid/redirected",
                LoginState.AwaitingCallback
            )
        )
        assertEquals(
            ExternalJumpDecision.Rejected(ExternalJumpRejectReason.UNCONFIRMED_ORIGIN),
            controller.evaluateExternalJump(
                "wtloginmqq://ptlogin/qlogin?p=1",
                "https://evil.invalid/redirected",
                LoginState.AwaitingCallback
            )
        )
        // Failure containment loads about:blank -> BlankContainment without restoring origin.
        assertEquals(PageStartedDecision.BlankContainment, controller.onPageStarted(BLANK_CONTAINMENT_URL))
        assertNull(controller.onPageFinished(BLANK_CONTAINMENT_URL, BLANK_CONTAINMENT_URL))
        assertNull(controller.confirmedPage())

        // Main-frame load failure prevents subsequent onPageFinished from confirming origin.
        controller.prepareInitialLoad(xloginUrl, LoginState.AwaitingCallback)
        controller.onPageStarted(xloginUrl)
        controller.onMainFrameLoadFailure()
        assertNull(controller.onPageFinished(xloginUrl, xloginUrl))
        assertNull(controller.confirmedPage())

        // Clean reload confirms page with next monotonic pageToken = 2.
        controller.prepareInitialLoad(xloginUrl, LoginState.AwaitingCallback)
        controller.onPageStarted(xloginUrl)
        val p2 = controller.onPageFinished(xloginUrl, xloginUrl)
        assertEquals(ConfirmedMainFramePage(xloginUrl, 2L), p2)
        // Old confirmation bound to p1 can no longer be committed.
        val id = UUID.randomUUID()
        assertEquals(
            ExternalJumpCommitDecision.Aborted(ExternalJumpCommitAbortReason.NO_PENDING_REQUEST),
            controller.confirmExternalJump(
                request = jumpReq,
                currentViewUrl = xloginUrl,
                loginState = LoginState.AwaitingCallback,
                attemptId = id,
                expectedAttemptId = id,
                pageAlive = true,
                nowMs = 100L,
                deadlineMs = 120_000L,
                currentGeneration = 0L,
                expectedGeneration = 0L
            )
        )
    }

    @Test
    fun wtloginmqqExternalJumpDecisionsDeduplicationAndFivePointRecheck() {
        val validJump = "wtloginmqq://ptlogin/qlogin?p=demo"
        assertTrue(isAllowedExternalJump("wtloginmqq://ptlogin/qlogin"))
        assertTrue(isAllowedExternalJump(validJump))
        for (bad in listOf(
            null,
            "",
            "wtloginmqq://ptlogin/other",
            "wtloginmqq://evil/qlogin",
            "wtloginmqq://ptlogin:80/qlogin",
            "wtloginmqq://user@ptlogin/qlogin",
            "wtloginmqq://ptlogin/qlogin#frag",
            "wtloginmqq://ptlogin/qlogin\n",
            "wtloginmqq://ptlogin/qlogin?p=" + "a".repeat(MAX_OAUTH_URL_BYTES),
            "intent://ptlogin/qlogin#Intent;scheme=wtloginmqq;end",
            "https://ptlogin/qlogin",
            "http://ptlogin/qlogin",
            "weixin://dl/business/"
        )) {
            assertFalse("Expected rejected external jump: $bad", isAllowedExternalJump(bad))
        }

        val controller = LoginNavigationController()
        // Unconfirmed origin -> rejected.
        assertEquals(
            ExternalJumpDecision.Rejected(ExternalJumpRejectReason.UNCONFIRMED_ORIGIN),
            controller.evaluateExternalJump(validJump, xloginUrl, LoginState.AwaitingCallback)
        )

        // Confirm xlogin page.
        controller.prepareInitialLoad(xloginUrl, LoginState.AwaitingCallback)
        controller.onPageStarted(xloginUrl)
        val origin = controller.onPageFinished(xloginUrl, xloginUrl)!!

        // Wrong login state -> rejected.
        assertEquals(
            ExternalJumpDecision.Rejected(ExternalJumpRejectReason.NOT_AWAITING_CALLBACK),
            controller.evaluateExternalJump(validJump, xloginUrl, LoginState.Exchanging)
        )
        // Top-level URL mismatch -> rejected.
        assertEquals(
            ExternalJumpDecision.Rejected(ExternalJumpRejectReason.ORIGIN_MISMATCH),
            controller.evaluateExternalJump(validJump, authUrl, LoginState.AwaitingCallback)
        )

        // Subframe trigger from confirmed origin -> PendingConfirmation with target packages.
        val navDecision = controller.decideOverrideUrlLoading(
            targetUrl = validJump,
            isForMainFrame = false,
            method = "GET",
            currentViewUrl = xloginUrl,
            loginState = LoginState.AwaitingCallback
        )
        assertTrue(navDecision is NavigationDecision.ExternalJump)
        val pending = (navDecision as NavigationDecision.ExternalJump).decision
            as ExternalJumpDecision.PendingConfirmation
        assertEquals(validJump, pending.targetUrl)
        assertEquals(origin, pending.origin)
        assertEquals(listOf("com.tencent.mobileqq", "com.tencent.tim"), pending.packages)

        // Duplicate trigger while dialog is open -> deduplicated (intercepted, no stacked prompt).
        assertEquals(
            ExternalJumpDecision.InterceptedDuplicate(origin),
            controller.evaluateExternalJump(validJump, xloginUrl, LoginState.AwaitingCallback)
        )

        // 5-point re-check: verify every abort branch individually.
        val attemptId = UUID.randomUUID()
        fun reTrigger(): ExternalJumpDecision.PendingConfirmation =
            controller.evaluateExternalJump(validJump, xloginUrl, LoginState.AwaitingCallback)
                as ExternalJumpDecision.PendingConfirmation

        // 1) Top-level view URL changed before commit.
        assertEquals(
            ExternalJumpCommitDecision.Aborted(ExternalJumpCommitAbortReason.ORIGIN_UNCONFIRMED_OR_MISMATCH),
            controller.confirmExternalJump(
                pending, authUrl, LoginState.AwaitingCallback, attemptId, attemptId, true, 10L, 100L, 1L, 1L
            )
        )
        // 2) LoginState no longer AwaitingCallback.
        assertEquals(
            ExternalJumpCommitDecision.Aborted(ExternalJumpCommitAbortReason.NOT_AWAITING_CALLBACK),
            controller.confirmExternalJump(
                reTrigger(), xloginUrl, LoginState.Cancelled, attemptId, attemptId, true, 10L, 100L, 1L, 1L
            )
        )
        // 3a) Attempt ID changed.
        assertEquals(
            ExternalJumpCommitDecision.Aborted(ExternalJumpCommitAbortReason.ATTEMPT_MISMATCH),
            controller.confirmExternalJump(
                reTrigger(), xloginUrl, LoginState.AwaitingCallback, attemptId, UUID.randomUUID(), true, 10L, 100L, 1L, 1L
            )
        )
        // 3b) Page destroyed.
        assertEquals(
            ExternalJumpCommitDecision.Aborted(ExternalJumpCommitAbortReason.PAGE_DESTROYED),
            controller.confirmExternalJump(
                reTrigger(), xloginUrl, LoginState.AwaitingCallback, attemptId, attemptId, false, 10L, 100L, 1L, 1L
            )
        )
        // 4) Deadline exceeded.
        assertEquals(
            ExternalJumpCommitDecision.Aborted(ExternalJumpCommitAbortReason.DEADLINE_EXCEEDED),
            controller.confirmExternalJump(
                reTrigger(), xloginUrl, LoginState.AwaitingCallback, attemptId, attemptId, true, 100L, 100L, 1L, 1L
            )
        )
        // 5) AccountVault generation changed.
        assertEquals(
            ExternalJumpCommitDecision.Aborted(ExternalJumpCommitAbortReason.GENERATION_CHANGED),
            controller.confirmExternalJump(
                reTrigger(), xloginUrl, LoginState.AwaitingCallback, attemptId, attemptId, true, 10L, 100L, 2L, 1L
            )
        )

        // All 5 conditions satisfied -> ReadyToLaunch.
        assertEquals(
            ExternalJumpCommitDecision.ReadyToLaunch(
                targetUrl = validJump,
                packages = listOf("com.tencent.mobileqq", "com.tencent.tim")
            ),
            controller.confirmExternalJump(
                reTrigger(), xloginUrl, LoginState.AwaitingCallback, attemptId, attemptId, true, 10L, 100L, 1L, 1L
            )
        )
    }

    @Test
    fun cleanupGateSerializesDelayedTeardownAcrossReentryAndIsolatesT03Vault() {
        val events = mutableListOf<String>()
        val pendingCookieCallbacks = ArrayDeque<() -> Unit>()
        val cleaner = object : WebViewStorageCleaner {
            override fun clearWebStorage() {
                events.add("clearWebStorage")
            }

            override fun removeAllCookies(onComplete: () -> Unit) {
                events.add("removeAllCookies:start")
                pendingCookieCallbacks.addLast {
                    events.add("removeAllCookies:done")
                    onComplete()
                }
            }

            override fun flushCookies() {
                events.add("flushCookies")
            }
        }
        val gate = WebViewCleanupGate(cleaner)

        // T03 vault with an already committed session (generation = 1).
        val keys = TestKeys()
        val store = MemoryStore()
        val vault = AccountVault(store, keys)
        val committed = vault.login(0, "acct", Channel.QR, byteArrayOf(9, 8))
        assertEquals(1L, committed.generation)

        // 1. Old session ends; teardown removeAllCookies callback is delayed.
        var oldActivityAlive = true
        gate.beginSessionEndCleanup()
        oldActivityAlive = false // Old Activity destroyed before teardown callback fires.
        assertFalse(oldActivityAlive)
        assertEquals(listOf("clearWebStorage", "removeAllCookies:start"), events)
        assertEquals(1, pendingCookieCallbacks.size)

        // 2. New attempt immediately re-enters before old teardown completes -> waits at gate.
        var newActivityAlive = true
        var newReadyCount = 0
        gate.runBeforeStart({ newActivityAlive }) {
            events.add("newAttempt:ready")
            newReadyCount++
        }
        assertEquals(0, newReadyCount)
        assertEquals(1, pendingCookieCallbacks.size)

        // 3. Delayed old teardown callback fires despite old Activity being destroyed ->
        // flushes cookies, releases gate (no deadlock), and triggers new attempt's pre-start cleanup.
        pendingCookieCallbacks.removeFirst().invoke()
        assertEquals(0, newReadyCount)
        assertEquals(
            listOf(
                "clearWebStorage",
                "removeAllCookies:start",
                "removeAllCookies:done",
                "flushCookies",
                "clearWebStorage",
                "removeAllCookies:start"
            ),
            events
        )
        assertEquals(1, pendingCookieCallbacks.size)

        // 4. New attempt's pre-start removeAllCookies finishes -> onReady invoked once (no pre-start flush).
        pendingCookieCallbacks.removeFirst().invoke()
        assertEquals(1, newReadyCount)
        assertEquals(
            listOf(
                "clearWebStorage",
                "removeAllCookies:start",
                "removeAllCookies:done",
                "flushCookies",
                "clearWebStorage",
                "removeAllCookies:start",
                "removeAllCookies:done",
                "newAttempt:ready"
            ),
            events
        )

        // 5. Stale business callback dropped when Activity is destroyed before pre-start completes.
        var staleReadyCalled = false
        var staleAlive = true
        gate.runBeforeStart({ staleAlive }) { staleReadyCalled = true }
        staleAlive = false
        pendingCookieCallbacks.removeFirst().invoke()
        assertFalse(staleReadyCalled)

        // 6. T03 isolation: cleanup never touched committed credentials or advanced generation.
        assertEquals(committed, vault.pointer())
        assertTrue(vault.withSession(committed) { assertArrayEquals(byteArrayOf(9, 8), it) })
    }

    @Test
    fun controllerAndLoginMachineRejectStaleCallbackAfterT03GenerationChange() {
        val keys = TestKeys()
        val store = MemoryStore()
        val vault = AccountVault(store, keys)
        var exchanges = 0
        val gateway = object : AuthGateway {
            override fun exchange(code: String): Candidate {
                exchanges++
                return Candidate("u1", byteArrayOf(1, 2))
            }

            override fun read(candidate: Candidate): IdentityEvidence? = fakeIdentity()
        }
        val now = 0L
        val machine = LoginMachine(vault, gateway) { now }
        val controller = LoginNavigationController()

        // Start OAuth attempt at generation 0 and confirm xlogin origin.
        val attempt = machine.begin()
        assertEquals(InitialLoadDecision.Allow(xloginUrl), controller.prepareInitialLoad(xloginUrl, machine.state))
        controller.onPageStarted(xloginUrl)
        assertNotNull(controller.onPageFinished(xloginUrl, xloginUrl))

        // Concurrent T05 QR login commits generation 1 before OAuth callback arrives.
        val qrSession = vault.login(0, "qr-user", Channel.QR, byteArrayOf(5, 6))
        assertEquals(1L, qrSession.generation)

        // Controller emits ConsumeCallback, but LoginMachine rejects it via generation guard.
        val cb = validCallback(state = attempt.state, code = "code+with+plus")
        val decision = controller.decideOverrideUrlLoading(cb, true, "GET", xloginUrl, machine.state)
        assertEquals(NavigationDecision.ConsumeCallback(source = xloginUrl, target = cb), decision)
        val consumed = decision as NavigationDecision.ConsumeCallback
        assertFalse(machine.callback(attempt.attemptId, consumed.source, consumed.target, mainFrame = true))
        assertEquals(LoginState.Failed, machine.state)
        assertEquals(0, exchanges)
        assertEquals(qrSession, vault.pointer())
    }
}
