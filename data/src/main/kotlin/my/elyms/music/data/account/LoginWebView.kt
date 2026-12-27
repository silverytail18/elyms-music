package my.elyms.music.data.account

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import my.elyms.music.data.protocol.Gateway

internal const val BLANK_CONTAINMENT_URL = "about:blank"

/**
 * Represents a main-frame allowlisted page that has actually finished loading without error
 * and matched the top-level WebView URL. Only a confirmed page may act as the source of an
 * OAuth callback or a `wtloginmqq://` external jump confirmation.
 */
internal data class ConfirmedMainFramePage(
    val url: String,
    val pageToken: Long
)

internal enum class InitialLoadRejectReason {
    NOT_AWAITING_CALLBACK,
    DISALLOWED_URL
}

internal sealed interface InitialLoadDecision {
    data class Allow(val url: String) : InitialLoadDecision
    data class Reject(val reason: InitialLoadRejectReason) : InitialLoadDecision
}

internal enum class ExternalJumpRejectReason {
    RULE_MISMATCH,
    NOT_AWAITING_CALLBACK,
    UNCONFIRMED_ORIGIN,
    ORIGIN_MISMATCH
}

/**
 * Structured decision for a `wtloginmqq://ptlogin/qlogin` request intercepted in [LoginClient].
 * [OAuthBrowser] consumes this structured decision to drive the confirmation prompt.
 */
internal sealed interface ExternalJumpDecision {
    /** Valid rule from a confirmed allowlisted origin; caller should show user confirmation. */
    data class PendingConfirmation(
        val targetUrl: String,
        val origin: ConfirmedMainFramePage,
        val packages: List<String>
    ) : ExternalJumpDecision

    /** Valid rule intercepted while another confirmation prompt is already active (deduplicated). */
    data class InterceptedDuplicate(
        val activeOrigin: ConfirmedMainFramePage
    ) : ExternalJumpDecision

    /** Rejected (unconfirmed origin, origin mismatch, wrong state, or rule mismatch). */
    data class Rejected(val reason: ExternalJumpRejectReason) : ExternalJumpDecision
}

internal enum class ExternalJumpCommitAbortReason {
    NO_PENDING_REQUEST,
    REQUEST_MISMATCH,
    ORIGIN_UNCONFIRMED_OR_MISMATCH,
    NOT_AWAITING_CALLBACK,
    ATTEMPT_MISMATCH,
    PAGE_DESTROYED,
    DEADLINE_EXCEEDED,
    GENERATION_CHANGED
}

internal sealed interface ExternalJumpCommitDecision {
    data class ReadyToLaunch(
        val targetUrl: String,
        val packages: List<String>
    ) : ExternalJumpCommitDecision

    data class Aborted(val reason: ExternalJumpCommitAbortReason) : ExternalJumpCommitDecision
}

internal enum class NavigationRejectReason {
    CALLBACK_SUBFRAME,
    CALLBACK_UNCONFIRMED_ORIGIN,
    CALLBACK_ORIGIN_MISMATCH,
    CALLBACK_INVALID_SHAPE,
    SUBFRAME_NAVIGATION_BLOCKED,
    UNSUPPORTED_METHOD,
    DISALLOWED_MAIN_FRAME_URL
}

internal sealed interface NavigationDecision {
    data class AllowMainFrame(val url: String) : NavigationDecision
    data class ConsumeCallback(val source: String, val target: String) : NavigationDecision
    data class ExternalJump(val decision: ExternalJumpDecision) : NavigationDecision
    data class Reject(val reason: NavigationRejectReason) : NavigationDecision
}

internal enum class RequestBlockReason {
    CALLBACK_CANDIDATE_BLOCKED,
    DISALLOWED_MAIN_FRAME_REQUEST,
    DISALLOWED_SUBRESOURCE_REQUEST
}

internal sealed interface RequestInterceptDecision {
    data object Allow : RequestInterceptDecision
    data class Block(val reason: RequestBlockReason) : RequestInterceptDecision
}

internal sealed interface PageStartedDecision {
    data class PendingAllowed(val url: String) : PageStartedDecision
    data object BlankContainment : PageStartedDecision
    data object MismatchBestEffortStop : PageStartedDecision
    data object AlreadyContainedStopOnly : PageStartedDecision
}

internal sealed interface PageFinishedDecision {
    data class Confirmed(val page: ConfirmedMainFramePage) : PageFinishedDecision
    data object BlankContainment : PageFinishedDecision
    data object StaleOrFailedUnconfirmed : PageFinishedDecision
    data object MismatchContainment : PageFinishedDecision
    data object AlreadyContained : PageFinishedDecision
}

/**
 * Pure-JVM testable policy & origin-state controller implementing T04 Execution Points A–D
 * and `wtloginmqq://ptlogin/qlogin` external-jump gating (E3 research §1.3 & §2.3).
 *
 * Platform residual risks (documented explicitly, NOT overstated as hard platform guarantees):
 * 1. `WebViewClient.shouldOverrideUrlLoading` does NOT receive `POST` requests or app-initiated
 *    `WebView.loadUrl()` calls (mitigated by Execution Points A and C).
 * 2. `WebViewClient.shouldInterceptRequest` only observes the first hop of a network request;
 *    cross-origin `307`/`308` method-preserving redirects cannot be blocked at the network layer
 *    before transmission.
 * 3. `WebResourceRequest.isForMainFrame == false` cannot reliably distinguish an `<iframe>`
 *    subframe navigation/POST from ordinary HTTPS subresources; while callback candidates are
 *    blocked unconditionally before branching, non-callback subframe HTTPS `POST` to non-allowlisted
 *    domains remains a platform API residual risk.
 * 4. `onPageStarted` is not guaranteed to fire for every redirect hop, and `WebView.stopLoading()`
 *    is best-effort only; non-display of disallowed redirect targets is an empirical verification
 *    target backed by failure containment, whereas never consuming callbacks and never launching
 *    external jumps remain application-layer hard invariants.
 */
internal class LoginNavigationController(
    private val contract: OAuthCallbackContract?,
    private val onDismissExternalJumpPrompt: () -> Unit = {}
) {
    // 没有登录契约的占位页一律阻断导航和资源请求。
    fun isCallbackCandidate(url: String?) = contract?.isCallbackCandidate(url) ?: true

    private var pendingMainFrameTarget: String? = null
    private var confirmedMainFramePage: ConfirmedMainFramePage? = null
    private var pendingLoadFailed: Boolean = false
    private var containmentTriggered: Boolean = false
    private var nextPageToken: Long = 0L
    private var pendingExternalJump: ExternalJumpDecision.PendingConfirmation? = null

    @Synchronized
    fun pendingTarget(): String? = pendingMainFrameTarget

    @Synchronized
    fun confirmedPage(): ConfirmedMainFramePage? = confirmedMainFramePage

    @Synchronized
    fun activeExternalJump(): ExternalJumpDecision.PendingConfirmation? = pendingExternalJump

    @Synchronized
    fun isContainmentTriggered(): Boolean = containmentTriggered

    /**
     * Invalidates any previously confirmed page origin and dismisses any in-flight external jump
     * confirmation prompt. Called on every page transition, load error, or allowlist mismatch.
     */
    fun invalidateOrigin() {
        val shouldDismiss: Boolean
        synchronized(this) {
            confirmedMainFramePage = null
            shouldDismiss = pendingExternalJump != null
            pendingExternalJump = null
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
    }

    /**
     * Execution Point A — Application-layer gate prior to calling `WebView.loadUrl()`.
     * Only records `pendingMainFrameTarget`; NEVER promotes it to `confirmedMainFramePage`.
     */
    fun prepareInitialLoad(targetUrl: String?, loginState: LoginState): InitialLoadDecision {
        if (loginState != LoginState.AwaitingCallback) {
            return InitialLoadDecision.Reject(InitialLoadRejectReason.NOT_AWAITING_CALLBACK)
        }
        if (targetUrl == null || !allowedPage(targetUrl)) {
            return InitialLoadDecision.Reject(InitialLoadRejectReason.DISALLOWED_URL)
        }
        val shouldDismiss: Boolean
        synchronized(this) {
            confirmedMainFramePage = null
            shouldDismiss = pendingExternalJump != null
            pendingExternalJump = null
            pendingMainFrameTarget = targetUrl
            pendingLoadFailed = false
            containmentTriggered = false
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
        return InitialLoadDecision.Allow(targetUrl)
    }

    /**
     * Execution Point B — `shouldOverrideUrlLoading` decision (strict order):
     * 1. Callback candidate — never falls through;
     *    only consumed from main frame with confirmed matching allowlisted origin & valid shape.
     *    Top-level origin mismatch immediately invalidates confirmed origin and any active prompt.
     * 2. Controlled external jump (`wtloginmqq://ptlogin/qlogin`, allowed from hidden subframe) —
     *    requires `AwaitingCallback` and confirmed matching allowlisted origin; single-dialog dedup.
     * 3. Subframe generic navigation ban — all other `!isForMainFrame` navigations rejected.
     * 4. Main-frame `GET` 9-host allowlist — invalidates old origin and sets pending target.
     */
    fun decideOverrideUrlLoading(
        targetUrl: String?,
        isForMainFrame: Boolean,
        method: String,
        currentViewUrl: String?,
        loginState: LoginState
    ): NavigationDecision {
        if (targetUrl == null) {
            return NavigationDecision.Reject(NavigationRejectReason.DISALLOWED_MAIN_FRAME_URL)
        }

        // 1. Callback candidate (exact endpoint, no prefix allow).
        if (isCallbackCandidate(targetUrl)) {
            if (!isForMainFrame) {
                return NavigationDecision.Reject(NavigationRejectReason.CALLBACK_SUBFRAME)
            }
            if (method != "GET") {
                return NavigationDecision.Reject(NavigationRejectReason.UNSUPPORTED_METHOD)
            }
            val shouldDismiss: Boolean
            val mismatch: Boolean
            val confirmedUrl: String?
            synchronized(this) {
                val confirmed = confirmedMainFramePage
                if (confirmed == null) {
                    return NavigationDecision.Reject(NavigationRejectReason.CALLBACK_UNCONFIRMED_ORIGIN)
                }
                if (currentViewUrl == null || currentViewUrl != confirmed.url || !allowedPage(confirmed.url)) {
                    confirmedMainFramePage = null
                    shouldDismiss = pendingExternalJump != null
                    pendingExternalJump = null
                    mismatch = true
                    confirmedUrl = null
                } else {
                    shouldDismiss = false
                    mismatch = false
                    confirmedUrl = confirmed.url
                }
            }
            if (shouldDismiss) onDismissExternalJumpPrompt()
            if (mismatch) {
                return NavigationDecision.Reject(NavigationRejectReason.CALLBACK_ORIGIN_MISMATCH)
            }
            if (contract?.hasValidCallbackShape(targetUrl) != true) {
                return NavigationDecision.Reject(NavigationRejectReason.CALLBACK_INVALID_SHAPE)
            }
            return NavigationDecision.ConsumeCallback(source = confirmedUrl!!, target = targetUrl)
        }

        // Route even malformed QQ jumps for failure feedback. Only the exact rule in
        // evaluateExternalJump can create a pending confirmation, including from a subframe.
        if (targetUrl.startsWith("$EXTERNAL_JUMP_SCHEME:", ignoreCase = true)) {
            val decision = evaluateExternalJump(targetUrl, currentViewUrl, loginState)
            return NavigationDecision.ExternalJump(decision)
        }

        // 3. Reject all other subframe navigations (no generic HTTPS allow for subframes).
        if (!isForMainFrame) {
            return NavigationDecision.Reject(NavigationRejectReason.SUBFRAME_NAVIGATION_BLOCKED)
        }

        // 4. Main-frame GET allowlist.
        if (method != "GET") {
            return NavigationDecision.Reject(NavigationRejectReason.UNSUPPORTED_METHOD)
        }
        if (synchronized(this) { containmentTriggered } || !allowedPage(targetUrl)) {
            return NavigationDecision.Reject(NavigationRejectReason.DISALLOWED_MAIN_FRAME_URL)
        }
        val shouldDismiss: Boolean
        synchronized(this) {
            confirmedMainFramePage = null
            shouldDismiss = pendingExternalJump != null
            pendingExternalJump = null
            pendingMainFrameTarget = targetUrl
            pendingLoadFailed = false
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
        return NavigationDecision.AllowMainFrame(targetUrl)
    }

    /**
     * Direct helper for evaluating `wtloginmqq://ptlogin/qlogin` external-jump requests.
     * Any mismatch between actual top-level `currentViewUrl` and `confirmedMainFramePage`
     * immediately invalidates the old confirmed origin, clears any pending confirmation,
     * and notifies dismissal so stale origin/confirmation cannot be reused later.
     */
    fun evaluateExternalJump(
        targetUrl: String?,
        currentViewUrl: String?,
        loginState: LoginState
    ): ExternalJumpDecision {
        if (!isAllowedExternalJump(targetUrl) || targetUrl == null) {
            return ExternalJumpDecision.Rejected(ExternalJumpRejectReason.RULE_MISMATCH)
        }
        if (loginState != LoginState.AwaitingCallback) {
            return ExternalJumpDecision.Rejected(ExternalJumpRejectReason.NOT_AWAITING_CALLBACK)
        }
        val shouldDismiss: Boolean
        val decision: ExternalJumpDecision
        synchronized(this) {
            val confirmed = confirmedMainFramePage
            if (confirmed == null) {
                shouldDismiss = false
                decision = ExternalJumpDecision.Rejected(ExternalJumpRejectReason.UNCONFIRMED_ORIGIN)
            } else if (currentViewUrl == null || currentViewUrl != confirmed.url || !allowedPage(confirmed.url)) {
                confirmedMainFramePage = null
                shouldDismiss = pendingExternalJump != null
                pendingExternalJump = null
                decision = ExternalJumpDecision.Rejected(ExternalJumpRejectReason.ORIGIN_MISMATCH)
            } else {
                shouldDismiss = false
                val active = pendingExternalJump
                decision = if (active != null) {
                    ExternalJumpDecision.InterceptedDuplicate(active.origin)
                } else {
                    ExternalJumpDecision.PendingConfirmation(
                        targetUrl = targetUrl,
                        origin = confirmed,
                        packages = EXTERNAL_JUMP_PACKAGES
                    ).also { pendingExternalJump = it }
                }
            }
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
        return decision
    }

    @Synchronized
    fun dismissExternalJumpPrompt() {
        pendingExternalJump = null
    }

    /**
     * Five-point atomic re-check executed when the user taps "Continue" on the external-jump
     * confirmation dialog (E3 research §2.2(3) & §2.3):
     * 1. Current top-level URL and `confirmedMainFramePage` both non-null, allowlisted, and matching
     *    the prompt's bound origin URL + `pageToken` (any mismatch also immediately invalidates
     *    `confirmedMainFramePage` so stale origin cannot be reused);
     * 2. `loginState == LoginState.AwaitingCallback`;
     * 3. `attemptId == expectedAttemptId` and `pageAlive == true`;
     * 4. `nowMs < deadlineMs` (within 120s deadline);
     * 5. `currentGeneration == expectedGeneration` (`AccountVault` generation unchanged).
     */
    fun confirmExternalJump(
        request: ExternalJumpDecision.PendingConfirmation,
        currentViewUrl: String?,
        loginState: LoginState,
        attemptId: UUID,
        expectedAttemptId: UUID,
        pageAlive: Boolean,
        nowMs: Long,
        deadlineMs: Long,
        currentGeneration: Long,
        expectedGeneration: Long
    ): ExternalJumpCommitDecision {
        val shouldDismiss: Boolean
        val decision: ExternalJumpCommitDecision
        synchronized(this) {
            val active = pendingExternalJump
                ?: return ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.NO_PENDING_REQUEST
                )
            if (active != request) {
                return ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.REQUEST_MISMATCH
                )
            }
            pendingExternalJump = null
            val confirmed = confirmedMainFramePage
            if (confirmed == null ||
                confirmed != request.origin ||
                currentViewUrl == null ||
                currentViewUrl != confirmed.url ||
                !allowedPage(confirmed.url)
            ) {
                confirmedMainFramePage = null
                shouldDismiss = true
                decision = ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.ORIGIN_UNCONFIRMED_OR_MISMATCH
                )
            } else if (loginState != LoginState.AwaitingCallback) {
                shouldDismiss = false
                decision = ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.NOT_AWAITING_CALLBACK
                )
            } else if (attemptId != expectedAttemptId) {
                shouldDismiss = false
                decision = ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.ATTEMPT_MISMATCH
                )
            } else if (!pageAlive) {
                shouldDismiss = false
                decision = ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.PAGE_DESTROYED
                )
            } else if (nowMs >= deadlineMs) {
                shouldDismiss = false
                decision = ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.DEADLINE_EXCEEDED
                )
            } else if (currentGeneration != expectedGeneration) {
                shouldDismiss = false
                decision = ExternalJumpCommitDecision.Aborted(
                    ExternalJumpCommitAbortReason.GENERATION_CHANGED
                )
            } else {
                shouldDismiss = false
                decision = ExternalJumpCommitDecision.ReadyToLaunch(
                    targetUrl = request.targetUrl,
                    packages = request.packages
                )
            }
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
        return decision
    }

    /**
     * Execution Point C — `shouldInterceptRequest` decision (stateless, safe on WebView IO thread):
     * 1. Priority block ALL callback candidates regardless of `isForMainFrame` (prevents network
     *    transmission of the callback from main frame or iframe).
     * 2. Main-frame branch: allow ONLY `GET`/`POST` to the 9-host HTTPS allowlist (first hop).
     * 3. Non-main-frame branch: allow ONLY `https` requests without userinfo within 8 KiB for
     *    `GET`/`POST`/`HEAD`/`OPTIONS`; block `http:`, `file:`, `content:`, etc.
     *
     * Platform residual risk: only sees the first network hop (`307`/`308` redirects are not
     * re-delivered here), and `isForMainFrame == false` cannot distinguish iframe non-callback
     * HTTPS POST from ordinary HTTPS subresources.
     */
    fun decideInterceptRequest(
        targetUrl: String?,
        isForMainFrame: Boolean,
        method: String
    ): RequestInterceptDecision {
        if (isCallbackCandidate(targetUrl)) {
            return RequestInterceptDecision.Block(RequestBlockReason.CALLBACK_CANDIDATE_BLOCKED)
        }
        if (isForMainFrame) {
            return if (method in ALLOWED_MAIN_FRAME_METHODS && allowedPage(targetUrl)) {
                RequestInterceptDecision.Allow
            } else {
                RequestInterceptDecision.Block(RequestBlockReason.DISALLOWED_MAIN_FRAME_REQUEST)
            }
        }
        return if (contract?.allowedSubresourceRequest(targetUrl, method) == true) {
            RequestInterceptDecision.Allow
        } else {
            RequestInterceptDecision.Block(RequestBlockReason.DISALLOWED_SUBRESOURCE_REQUEST)
        }
    }

    /**
     * Execution Point D — `onPageStarted` origin invalidation & best-effort mismatch stop.
     * Never uses the target `url` as a callback source. Always clears `confirmedMainFramePage`
     * and dismisses any in-flight external-jump prompt when a new main-frame load starts.
     * Distinguishes our own `about:blank` containment load (no recursion) from unexpected
     * disallowed URLs (including unexpected non-self `about:blank`), triggering one-shot
     * containment on the first mismatch.
     */
    fun onPageStarted(url: String?): PageStartedDecision {
        val shouldDismiss: Boolean
        val decision: PageStartedDecision
        synchronized(this) {
            confirmedMainFramePage = null
            shouldDismiss = pendingExternalJump != null
            pendingExternalJump = null
            when {
                containmentTriggered && url == BLANK_CONTAINMENT_URL -> {
                    pendingMainFrameTarget = null
                    pendingLoadFailed = true
                    decision = PageStartedDecision.BlankContainment
                }
                !containmentTriggered && url != null && allowedPage(url) -> {
                    pendingMainFrameTarget = url
                    pendingLoadFailed = false
                    decision = PageStartedDecision.PendingAllowed(url)
                }
                containmentTriggered -> {
                    pendingMainFrameTarget = null
                    pendingLoadFailed = true
                    decision = PageStartedDecision.AlreadyContainedStopOnly
                }
                else -> {
                    pendingMainFrameTarget = null
                    pendingLoadFailed = true
                    containmentTriggered = true
                    decision = PageStartedDecision.MismatchBestEffortStop
                }
            }
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
        return decision
    }

    /**
     * Execution Point D completion & missed-`onPageStarted` containment check:
     * Distinguishes by actual top-level `currentViewUrl`:
     * - Self `about:blank` containment (`containmentTriggered && url == about:blank` with matching
     *   or null `currentViewUrl`) -> `BlankContainment` (never recurses).
     * - Clean allowlisted finish matching pending target (or duplicate finish for already-confirmed
     *   page) and matching `currentViewUrl` -> `Confirmed(page)`.
     * - Disallowed actual top-level `currentViewUrl` (or null `currentViewUrl` with disallowed/null
     *   `url`, e.g. redirect whose final `onPageStarted` was missed) -> invalidates origin and
     *   returns one-shot `MismatchContainment` (or `AlreadyContained` if already triggered).
     * - Late/stale notification or allowlisted-page load error (actual top-level is allowlisted,
     *   or `currentViewUrl` is null while `url` is allowlisted) -> keeps origin unconfirmed without
     *   wiping an in-flight allowlisted `pendingMainFrameTarget` or triggering blank containment.
     */
    fun onPageFinished(url: String?, currentViewUrl: String?): PageFinishedDecision {
        val shouldDismiss: Boolean
        val decision: PageFinishedDecision
        synchronized(this) {
            val isSelfBlank = containmentTriggered &&
                url == BLANK_CONTAINMENT_URL &&
                (currentViewUrl == null || currentViewUrl == BLANK_CONTAINMENT_URL)
            if (isSelfBlank) {
                pendingMainFrameTarget = null
                confirmedMainFramePage = null
                shouldDismiss = pendingExternalJump != null
                pendingExternalJump = null
                decision = PageFinishedDecision.BlankContainment
            } else {
                val topLevelDisallowed = when {
                    currentViewUrl != null -> !allowedPage(currentViewUrl)
                    url != null -> !allowedPage(url)
                    else -> true
                }
                if (topLevelDisallowed) {
                    pendingMainFrameTarget = null
                    confirmedMainFramePage = null
                    pendingLoadFailed = true
                    shouldDismiss = pendingExternalJump != null
                    pendingExternalJump = null
                    if (!containmentTriggered) {
                        containmentTriggered = true
                        decision = PageFinishedDecision.MismatchContainment
                    } else {
                        decision = PageFinishedDecision.AlreadyContained
                    }
                } else if (containmentTriggered) {
                    pendingMainFrameTarget = null
                    confirmedMainFramePage = null
                    shouldDismiss = pendingExternalJump != null
                    pendingExternalJump = null
                    decision = PageFinishedDecision.AlreadyContained
                } else {
                    val existing = confirmedMainFramePage
                    val freshConfirm = !pendingLoadFailed &&
                        url != null &&
                        pendingMainFrameTarget == url &&
                        currentViewUrl != null &&
                        currentViewUrl == url &&
                        allowedPage(url)
                    val duplicateConfirm = !pendingLoadFailed &&
                        pendingMainFrameTarget == null &&
                        existing != null &&
                        url != null &&
                        existing.url == url &&
                        currentViewUrl == url &&
                        allowedPage(url)
                    when {
                        freshConfirm -> {
                            pendingMainFrameTarget = null
                            val page = ConfirmedMainFramePage(url = url!!, pageToken = ++nextPageToken)
                            confirmedMainFramePage = page
                            shouldDismiss = false
                            decision = PageFinishedDecision.Confirmed(page)
                        }
                        duplicateConfirm -> {
                            shouldDismiss = false
                            decision = PageFinishedDecision.Confirmed(existing!!)
                        }
                        else -> {
                            // Late notification for a superseded page or post-error finish on an
                            // allowlisted top-level URL: keep origin unconfirmed, do not clobber a
                            // separate allowlisted pending target, and do not trigger containment.
                            confirmedMainFramePage = null
                            if (pendingMainFrameTarget == url || pendingLoadFailed) {
                                pendingMainFrameTarget = null
                            }
                            shouldDismiss = pendingExternalJump != null
                            pendingExternalJump = null
                            decision = PageFinishedDecision.StaleOrFailedUnconfirmed
                        }
                    }
                }
            }
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
        return decision
    }

    /**
     * Dispatches [onPageStarted] into best-effort stop and one-shot containment hooks.
     * Shared directly by [LoginClient.onPageStarted] and JVM unit tests.
     */
    fun handlePageStarted(
        url: String?,
        stopLoading: () -> Unit,
        onDisallowedPage: () -> Unit
    ): PageStartedDecision {
        val decision = onPageStarted(url)
        when (decision) {
            is PageStartedDecision.PendingAllowed -> Unit
            PageStartedDecision.BlankContainment -> Unit
            PageStartedDecision.MismatchBestEffortStop -> {
                stopLoading()
                onDisallowedPage()
            }
            PageStartedDecision.AlreadyContainedStopOnly -> stopLoading()
        }
        return decision
    }

    /**
     * Dispatches [onPageFinished] into one-shot containment hooks when actual top-level is
     * disallowed (including paths where final `onPageStarted` was not observed).
     * Shared directly by [LoginClient.onPageFinished] and JVM unit tests.
     */
    fun handlePageFinished(
        url: String?,
        currentViewUrl: String?,
        stopLoading: () -> Unit,
        onDisallowedPage: () -> Unit
    ): PageFinishedDecision {
        val decision = onPageFinished(url = url, currentViewUrl = currentViewUrl)
        when (decision) {
            is PageFinishedDecision.Confirmed -> Unit
            PageFinishedDecision.BlankContainment -> Unit
            PageFinishedDecision.StaleOrFailedUnconfirmed -> Unit
            PageFinishedDecision.AlreadyContained -> Unit
            PageFinishedDecision.MismatchContainment -> {
                stopLoading()
                onDisallowedPage()
            }
        }
        return decision
    }

    /**
     * Called on main-frame `onReceivedError`, `onReceivedHttpError`, `onReceivedSslError`,
     * or `onRenderProcessGone`. Immediately invalidates origin and prevents `onPageFinished`
     * from promoting a failed page.
     */
    fun onMainFrameLoadFailure() {
        val shouldDismiss: Boolean
        synchronized(this) {
            pendingLoadFailed = true
            pendingMainFrameTarget = null
            confirmedMainFramePage = null
            shouldDismiss = pendingExternalJump != null
            pendingExternalJump = null
        }
        if (shouldDismiss) onDismissExternalJumpPrompt()
    }
}

/**
 * Abstraction over Android WebView shared storage cleanup for unit testing and cross-attempt
 * serialization.
 */
internal interface WebViewStorageCleaner {
    /** Best-effort DOM storage clear (`WebStorage.deleteAllData()` has no completion callback). */
    fun clearWebStorage()

    /** Async cookie removal; [onComplete] is owned by [WebViewCleanupGate], not by an Activity. */
    fun removeAllCookies(onComplete: () -> Unit)

    /** Flushes cookies after async removal finishes during teardown. */
    fun flushCookies()
}

private object AndroidWebViewStorageCleaner : WebViewStorageCleaner {
    override fun clearWebStorage() {
        WebStorage.getInstance().deleteAllData()
    }

    override fun removeAllCookies(onComplete: () -> Unit) {
        CookieManager.getInstance().removeAllCookies { onComplete() }
    }

    override fun flushCookies() {
        CookieManager.getInstance().flush()
    }
}

/**
 * Process-wide cross-attempt cleanup gate decoupling teardown completion signals from Activity
 * lifecycles (E3 research §1.3(3)):
 * - On session end / Activity destroy: acquires gate, invokes best-effort `WebStorage.deleteAllData()`,
 *   awaits non-null `CookieManager.removeAllCookies` callback, calls `CookieManager.flush()`, then
 *   releases the gate even if the old Activity is already destroyed.
 * - Before starting a new attempt: waits for any in-flight teardown cleanup to release the gate,
 *   then runs pre-start `WebStorage.deleteAllData()` + `CookieManager.removeAllCookies` and invokes
 *   `onReady` only if the new Activity/attempt is still active (no blocking `flush()` before start).
 * - Isolation with T03 (`AccountVault` / `LoginMachine`): browser storage cleanup NEVER touches
 *   committed credentials in `AccountVault` and NEVER advances T03 `generation`; stale callbacks
 *   from logout/account-switch/T05-QR transitions remain blocked by `LoginMachine.callback` and
 *   `AccountVault.login` generation guards.
 * - Platform semantics: `WebStorage.deleteAllData()` offers no completion guarantee (best-effort
 *   only), so absolute zero-residual is NOT claimed.
 */
internal class WebViewCleanupGate(
    private val cleaner: WebViewStorageCleaner
) {
    private data class PendingStart(
        val isStillActive: () -> Boolean,
        val onReady: () -> Unit
    )

    private val lock = Any()
    private var teardownInFlight = 0
    private val pendingStarts = ArrayDeque<PendingStart>()

    fun beginSessionEndCleanup() {
        synchronized(lock) {
            teardownInFlight++
        }
        val released = AtomicBoolean(false)
        fun releaseGate() {
            if (!released.compareAndSet(false, true)) return
            val startersToRun: List<PendingStart> = synchronized(lock) {
                teardownInFlight--
                if (teardownInFlight == 0 && pendingStarts.isNotEmpty()) {
                    pendingStarts.toList().also { pendingStarts.clear() }
                } else {
                    emptyList()
                }
            }
            for (starter in startersToRun) {
                executePreStart(starter)
            }
        }
        try {
            cleaner.clearWebStorage()
            cleaner.removeAllCookies {
                try {
                    cleaner.flushCookies()
                } finally {
                    releaseGate()
                }
            }
        } catch (t: Throwable) {
            releaseGate()
            throw t
        }
    }

    fun runBeforeStart(isStillActive: () -> Boolean, onReady: () -> Unit) {
        val starter = PendingStart(isStillActive, onReady)
        val shouldStartNow = synchronized(lock) {
            if (teardownInFlight > 0) {
                pendingStarts.addLast(starter)
                false
            } else {
                true
            }
        }
        if (shouldStartNow) {
            executePreStart(starter)
        }
    }

    private fun executePreStart(starter: PendingStart) {
        if (!starter.isStillActive()) return
        cleaner.clearWebStorage()
        cleaner.removeAllCookies {
            if (starter.isStillActive()) {
                starter.onReady()
            }
        }
    }

    companion object {
        val shared: WebViewCleanupGate = WebViewCleanupGate(AndroidWebViewStorageCleaner)
    }
}

internal fun applyRestrictions(view: WebView, spec: WebViewRestrictionSpec) {
    WebView.setWebContentsDebuggingEnabled(spec.debugging)
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(view, spec.thirdPartyCookies)
    }
    with(view.settings) {
        allowFileAccess = spec.fileAccess
        allowContentAccess = spec.contentAccess
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        javaScriptEnabled = spec.javascript
        domStorageEnabled = spec.domStorage
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        safeBrowsingEnabled = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        useWideViewPort = true
        setGeolocationEnabled(false)
    }
    view.setDownloadListener { _, _, _, _, _ -> view.stopLoading() }
    // Only used on a newly constructed view. No application bridge is registered.
    for (name in listOf("searchBoxJavaBridge_", "accessibility", "accessibilityTraversal")) {
        view.removeJavascriptInterface(name)
    }
}

internal class LoginClient(
    internal val controller: LoginNavigationController = LoginNavigationController(null),
    private val loginState: () -> LoginState = { LoginState.AwaitingCallback },
    private val intercept: (String, String) -> Unit = { _, _ -> },
    private val onInvalidCallback: () -> Unit = {},
    private val onExternalJump: (ExternalJumpDecision) -> Unit = {},
    private val onDisallowedPage: (WebView) -> Unit = { it.loadUrl(BLANK_CONTAINMENT_URL) },
    private val onRenderProcessCrashed: (WebView) -> Unit = {
        (it.parent as? ViewGroup)?.removeView(it)
    }
) : WebViewClient() {

    /**
     * Execution Point A helper for app-initiated `loadUrl()`.
     * Must be used instead of calling `view.loadUrl()` directly.
     */
    fun loadInitialUrl(view: WebView, targetUrl: String?): InitialLoadDecision {
        val decision = controller.prepareInitialLoad(targetUrl, loginState())
        if (decision is InitialLoadDecision.Allow) {
            view.loadUrl(decision.url)
        }
        return decision
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val decision = controller.decideOverrideUrlLoading(
            targetUrl = request.url?.toString(),
            isForMainFrame = request.isForMainFrame,
            method = request.method.orEmpty(),
            currentViewUrl = view.url,
            loginState = loginState()
        )
        return when (decision) {
            is NavigationDecision.AllowMainFrame -> false
            is NavigationDecision.ConsumeCallback -> {
                intercept(decision.source, decision.target)
                true
            }
            is NavigationDecision.ExternalJump -> {
                // The browser host owns user confirmation and the final re-check.
                onExternalJump(decision.decision)
                true
            }
            is NavigationDecision.Reject -> {
                if (request.isForMainFrame && controller.isCallbackCandidate(request.url?.toString())) {
                    onInvalidCallback()
                }
                true
            }
        }
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val decision = controller.decideInterceptRequest(
            targetUrl = request.url?.toString(),
            isForMainFrame = request.isForMainFrame,
            method = request.method.orEmpty()
        )
        return when (decision) {
            RequestInterceptDecision.Allow -> null
            is RequestInterceptDecision.Block -> emptyResponse()
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        // Best-effort stop + one-shot containment; non-display is an empirical
        // verification target backed by failure containment, not a hard platform guarantee.
        controller.handlePageStarted(
            url = url,
            stopLoading = { view.stopLoading() },
            onDisallowedPage = { onDisallowedPage(view) }
        )
    }

    override fun onPageFinished(view: WebView, url: String?) {
        // Missed final onPageStarted or disallowed top-level finished: one-shot mask + cancel.
        controller.handlePageFinished(
            url = url,
            currentViewUrl = view.url,
            stopLoading = { view.stopLoading() },
            onDisallowedPage = { onDisallowedPage(view) }
        )
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError
    ) {
        if (request.isForMainFrame) {
            controller.onMainFrameLoadFailure()
        }
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse
    ) {
        if (request.isForMainFrame) {
            controller.onMainFrameLoadFailure()
        }
    }

    override fun onReceivedSslError(
        view: WebView,
        handler: SslErrorHandler,
        error: SslError
    ) {
        handler.cancel()
        controller.onMainFrameLoadFailure()
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail
    ): Boolean {
        controller.onMainFrameLoadFailure()
        onRenderProcessCrashed(view)
        return true
    }

    private fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
}

/** 在已确认的主框架回调处取一次快照。只读取换票目标可见的 Cookie，禁止跨域拼接。 */
internal fun dispatchOAuthCallback(
    machine: LoginMachine, attempt: Attempt, worker: Executor,
    source: String, target: String, onInvalidCallback: () -> Unit,
    readCookies: (String) -> String?
) {
    if (machine.state != LoginState.AwaitingCallback) return
    if (machine.contract.callbackCode(target, attempt.state) == null) {
        onInvalidCallback()
        return
    }
    val cookies = try {
        readCookies(Gateway.STANDARD.url).orEmpty()
    } catch (_: RuntimeException) {
        ""
    }
    // 后台再次核对来源、state、代次和时限，缺 Cookie 时本次换票失败。
    worker.execute { machine.callback(attempt.attemptId, source, target, true, cookies) }
}

internal fun boundClient(
    machine: LoginMachine,
    attempt: Attempt,
    worker: Executor,
    controller: LoginNavigationController,
    onInvalidCallback: () -> Unit = {},
    onExternalJump: (ExternalJumpDecision) -> Unit = {}
): LoginClient = LoginClient(
    controller = controller,
    loginState = { machine.state },
    intercept = { source, target ->
        dispatchOAuthCallback(machine, attempt, worker, source, target, onInvalidCallback) {
            CookieManager.getInstance().getCookie(it)
        }
    },
    onInvalidCallback = onInvalidCallback,
    onExternalJump = onExternalJump,
    onDisallowedPage = { view ->
        view.loadUrl(BLANK_CONTAINMENT_URL)
        worker.execute { machine.cancel(attempt.attemptId) }
    },
    onRenderProcessCrashed = { view ->
        (view.parent as? ViewGroup)?.removeView(view)
        worker.execute { machine.cancel(attempt.attemptId) }
    }
)

// Unbound, restricted placeholder. Production sessions use OAuthBrowser and boundClient.
fun newLoginPlaceholder(context: Context): WebView = WebView(context).apply {
    applyRestrictions(this, WebViewRestrictionSpec())
    webViewClient = LoginClient()
}

/**
 * Gates a new login WebView start behind the process-wide [WebViewCleanupGate] and pre-start
 * cookie/storage cleanup. Stale business callbacks are dropped if [isStillActive] becomes false.
 */
fun prepareLoginWebViewStart(isStillActive: () -> Boolean, onReady: () -> Unit) {
    WebViewCleanupGate.shared.runBeforeStart(isStillActive, onReady)
}

/**
 * Tears down a login [WebView] on session end / cancel / Activity destroy and schedules
 * cross-attempt serialized Cookie + best-effort WebStorage cleanup.
 * Does NOT touch T03 `AccountVault` credentials or advance account generation.
 */
fun teardownLoginWebView(view: WebView) {
    (view.parent as? ViewGroup)?.removeView(view)
    view.stopLoading()
    view.clearHistory()
    view.clearCache(true)
    view.clearFormData()
    view.webViewClient = WebViewClient()
    view.destroy()
    WebViewCleanupGate.shared.beginSessionEndCleanup()
}
