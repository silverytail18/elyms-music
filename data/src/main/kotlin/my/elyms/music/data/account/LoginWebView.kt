package my.elyms.music.data.account

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.util.concurrent.Executor

internal fun applyRestrictions(view: WebView, spec: WebViewRestrictionSpec) {
    WebView.setWebContentsDebuggingEnabled(spec.debugging)
    CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
    with(view.settings) {
        allowFileAccess = spec.fileAccess
        allowContentAccess = spec.contentAccess
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        javaScriptEnabled = spec.javascript
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        domStorageEnabled = false
        cacheMode = WebSettings.LOAD_NO_CACHE
        setGeolocationEnabled(false)
    }
    // Only used on a newly constructed view. No application bridge is registered.
    for (name in listOf("searchBoxJavaBridge_", "accessibility", "accessibilityTraversal")) {
        view.removeJavascriptInterface(name)
    }
}

internal class LoginClient(
    private val intercept: (String?, String) -> Unit
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame || request.method != "GET") return true
        val target = request.url.toString()
        if (allowedPage(target)) return false
        intercept(view.url, target)
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (request.method == "GET" && allowedPage(request.url.toString())) return null
        return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
    }
}

internal fun boundClient(machine: LoginMachine, attempt: Attempt, worker: Executor) =
    LoginClient { source, target ->
        worker.execute { machine.callback(attempt.attemptId, source, target, mainFrame = true) }
    }

// E2 placeholder has no session, start URL or network gateway.
fun newLoginPlaceholder(context: Context): WebView = WebView(context).apply {
    applyRestrictions(this, WebViewRestrictionSpec())
    webViewClient = LoginClient { _, _ -> }
}
