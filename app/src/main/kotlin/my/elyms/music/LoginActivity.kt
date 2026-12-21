package my.elyms.music

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import my.elyms.music.data.account.newLoginPlaceholder
import my.elyms.music.data.account.prepareLoginWebViewStart
import my.elyms.music.data.account.teardownLoginWebView

class LoginActivity : Activity() {
    private lateinit var container: FrameLayout
    private lateinit var browser: WebView

    @Volatile
    private var sessionActive = false
    private var cleanedUp = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        container = FrameLayout(this)
        browser = newLoginPlaceholder(this)
        container.addView(browser)
        setContentView(container)
        sessionActive = true

        // Pre-start serialized cleanup gate: waits for any prior session's teardown
        // CookieManager.removeAllCookies + flush() to finish, then runs pre-start cleanup.
        // Real OAuth entry URL + LoginMachine + AuthGateway wiring belongs to §4实登前置.
        prepareLoginWebViewStart(
            isStillActive = { sessionActive && !isFinishing && !isDestroyed }
        ) {
            // Ready for Execution Point A `LoginClient.loadInitialUrl(...)` once §4 is wired.
        }
    }

    override fun onDestroy() {
        cleanupSession()
        super.onDestroy()
    }

    private fun cleanupSession() {
        if (cleanedUp) return
        cleanedUp = true
        sessionActive = false
        if (::browser.isInitialized) {
            teardownLoginWebView(browser)
        }
    }
}
