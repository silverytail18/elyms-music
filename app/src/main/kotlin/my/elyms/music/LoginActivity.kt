package my.elyms.music

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import my.elyms.music.data.account.OAuthBrowser
import my.elyms.music.data.account.OAuthLogin
import my.elyms.music.data.account.OAuthStatus
import my.elyms.music.data.account.prepareLoginWebViewStart
import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginState
import my.elyms.music.domain.LoginIssue
import my.elyms.music.data.account.loginIssue
import my.elyms.music.rustbridge.LoginBridgeFailure
import my.elyms.music.ui.login.QrLoginScreen
import my.elyms.music.ui.theme.ElymsTheme

internal enum class LoginMethod { WebOAuth, Qr }

/** 切换只改变展示。两条路径各自持有原尝试，任一路提交都结束当前 Activity。 */
internal class LoginEntry(
    val qr: QrLoginPort,
    private val closeOAuth: () -> Unit,
    private val finish: () -> Unit
) {
    // 新端口默认网页授权。重挂时直接显示原二维码或待确认的候选账号。
    var method by mutableStateOf(if (qr.snapshot.attemptId == null) LoginMethod.WebOAuth else LoginMethod.Qr)
        private set

    fun switchMethod() {
        method = if (method == LoginMethod.WebOAuth) LoginMethod.Qr else LoginMethod.WebOAuth
    }

    fun finishIfCommitted(status: OAuthStatus?): Boolean {
        if (status != OAuthStatus.Committed && qr.snapshot.state != QrLoginState.Committed) return false
        finish()
        return true
    }

    fun onDestroy() = closeOAuth()

    fun onBack() {
        closeOAuth()
        qr.snapshot.attemptId?.let { qr.submit(QrLoginCommand.Cancel(it)) }
        finish()
    }
}

// Main thread only. A cold start or a destroyed login must never recreate an attempt for a deep link.
private var activeLogin = WeakReference<LoginActivity>(null)

/** No UI, no forwarding of untrusted intents, no URL stored in the login task. */
class QqReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accepted = try {
            val login = activeLogin.get()
            val raw = intent.dataString
            if (intent.action == Intent.ACTION_VIEW && raw != null && login != null &&
                login.resumeQqLogin(raw)
            ) {
                val task = getSystemService(ActivityManager::class.java)?.appTasks
                    ?.firstOrNull { it.taskInfo.taskId == login.taskId }
                task?.moveToFront()
                task != null
            } else false
        } catch (_: Exception) {
            false
        }
        if (!accepted) {
            Toast.makeText(this, "无法恢复 QQ 授权，请返回应用重试，或改用扫码登录", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}

class LoginActivity : ComponentActivity() {
    private val app get() = application as ElymsApplication
    private lateinit var entry: LoginEntry
    private lateinit var container: FrameLayout
    private var oauth: OAuthLogin? = null
    private var browser: OAuthBrowser? = null
    private var issue by mutableStateOf<LoginIssue?>(null)
    private var status by mutableStateOf<OAuthStatus?>(null)

    internal fun resumeQqLogin(raw: String) = browser?.resumeQqLogin(raw) == true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = FrameLayout(this)
        val qr = app.newQrLogin()
        if (qr == null) {
            Toast.makeText(this, "登录服务尚未接入，可在推荐中浏览公开歌单", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        entry = LoginEntry(qr, ::closeOAuth, ::finish)
        setContent {
            val theme by app.themes.state.collectAsState()
            var retry by remember { mutableIntStateOf(0) }
            BackHandler(onBack = entry::onBack)
            LaunchedEffect(retry) { startOAuth() }
            LaunchedEffect(entry) {
                while (!isFinishing) {
                    val active = oauth
                    if (active != null) {
                        status = active.status
                        issue = active.issue
                    }
                    if (entry.finishIfCommitted(status)) break
                    if (active != null) when (status) {
                        OAuthStatus.Cancelled, OAuthStatus.Failed, OAuthStatus.Unavailable,
                        OAuthStatus.ChallengeStopped -> closeOAuth()
                        else -> Unit
                    }
                    delay(250)
                }
            }
            ElymsTheme(theme.config) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding()) {
                        val web = entry.method == LoginMethod.WebOAuth
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (web) "QQ 授权登录" else "扫码登录")
                            TextButton(onClick = entry::switchMethod) {
                                Text(if (web) "改用扫码登录" else "返回 QQ 授权")
                            }
                        }
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            // 保持原 WebView 挂载，切回时不重载授权页，也不重置扫码端口。
                            AndroidView(factory = { container }, modifier = Modifier.fillMaxSize()) {
                                it.visibility = if (web && status == OAuthStatus.Browsing)
                                    View.VISIBLE else View.GONE
                            }
                            if (!web) {
                                QrLoginScreen(entry.qr)
                            } else {
                                OAuthContent(status, issue, onCancel = { oauth?.cancel() }, onRetry = {
                                    status = null
                                    retry++
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun startOAuth() {
        issue = null
        // CookieManager 是进程共享的。清理之前就占用唯一入口，防止并行页面混用 Cookie。
        if (activeLogin.get() != null) {
            status = OAuthStatus.Unavailable
            return
        }
        activeLogin = WeakReference(this)
        var opening: OAuthLogin? = null
        try {
            suspendCancellableCoroutine<Unit> { ready ->
                prepareLoginWebViewStart(
                    isStillActive = { ready.isActive && !isFinishing && !isDestroyed }
                ) { ready.resume(Unit) }
            }
            val login = withContext(Dispatchers.IO) {
                checkNotNull(app.newOAuthLogin()).also { opening = it }
            }
            if (isFinishing || isDestroyed) return
            oauth = login
            opening = null
            val page = OAuthBrowser(this, login) { oauth.takeIf { entry.method == LoginMethod.WebOAuth } }
            browser = page
            container.addView(page.view)
            page.start()
            status = login.status
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            closeOAuth()
            issue = if (error is LoginBridgeFailure) error.loginIssue() else LoginIssue.Unexpected
            status = when (issue) {
                null -> OAuthStatus.Cancelled
                LoginIssue.Unavailable -> OAuthStatus.Unavailable
                else -> OAuthStatus.Failed
            }
        } finally {
            // IO 创建成功但切回主线程前页面已销毁时，仍须释放原生句柄。
            opening?.cancel()
        }
    }

    private fun closeOAuth() {
        if (activeLogin.get() === this) activeLogin.clear()
        oauth?.cancel()
        oauth = null
        browser?.close()
        browser = null
    }

    override fun onDestroy() {
        if (::entry.isInitialized) entry.onDestroy()
        super.onDestroy()
    }
}

@Composable
private fun OAuthContent(status: OAuthStatus?, issue: LoginIssue?, onCancel: () -> Unit, onRetry: () -> Unit) {
    Column(
        Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (status) {
            null, OAuthStatus.Committed -> CircularProgressIndicator()
            OAuthStatus.Browsing -> Unit
            OAuthStatus.Verifying -> {
                CircularProgressIndicator()
                Text("正在验证登录账号")
                TextButton(onClick = onCancel) { Text("取消登录") }
            }
            is OAuthStatus.Confirm -> {
                Text("确认登录「${status.nickname}」？")
                Button(onClick = status.accept) { Text("确认登录") }
                TextButton(onClick = onCancel) { Text("取消登录") }
            }
            OAuthStatus.Unavailable -> {
                Text(issue?.message ?: "QQ 授权登录不可用")
                Button(onClick = onRetry) { Text("重新授权") }
            }
            OAuthStatus.ChallengeStopped -> Text(issue?.message ?: "授权受限，登录已停止")
            OAuthStatus.Cancelled, OAuthStatus.Failed -> {
                Text(if (status == OAuthStatus.Cancelled) "已取消授权" else issue?.message ?: "授权失败或已超时")
                Button(onClick = onRetry) { Text("重新授权") }
            }
        }
    }
}
