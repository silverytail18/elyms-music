package my.elyms.music

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import my.elyms.music.data.account.newLoginPlaceholder

class LoginActivity : Activity() {
    private lateinit var container: FrameLayout
    private lateinit var browser: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        container = FrameLayout(this)
        browser = newLoginPlaceholder(this)
        container.addView(browser)
        setContentView(container)
    }

    override fun onDestroy() {
        browser.stopLoading()
        container.removeView(browser)
        browser.destroy()
        super.onDestroy()
    }
}
