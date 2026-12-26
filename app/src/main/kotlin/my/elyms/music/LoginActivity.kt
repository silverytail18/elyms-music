package my.elyms.music

import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import my.elyms.music.data.account.newLoginPlaceholder
import my.elyms.music.data.account.prepareLoginWebViewStart
import my.elyms.music.data.account.teardownLoginWebView
import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginState
import my.elyms.music.ui.login.QrLoginScreen
import my.elyms.music.ui.theme.ElymsTheme

class LoginActivity : ComponentActivity() {
    private var login: QrLoginPort? = null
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
            val port = (application as ElymsApplication).newQrLogin()
            if (port == null) {
                Toast.makeText(this, "登录服务尚未接入，可在推荐中浏览公开歌单", Toast.LENGTH_LONG).show()
                finish()
            } else {
                login = port
                setContent {
                    val theme by (application as ElymsApplication).themes.state.collectAsState()
                    ElymsTheme(theme.config) { QrLoginScreen(port, Modifier.safeDrawingPadding()) }
                    LaunchedEffect(port) {
                        while (port.snapshot.state != QrLoginState.Committed) delay(500)
                        finish()
                    }
                }
            }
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
        login?.let { port ->
            port.snapshot.attemptId?.let { port.submit(QrLoginCommand.Cancel(it)) }
        }
        login = null
        if (::browser.isInitialized) {
            teardownLoginWebView(browser)
        }
    }
}
