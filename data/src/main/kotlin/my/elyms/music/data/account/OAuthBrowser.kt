package my.elyms.music.data.account

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast

// FIX3 回程仅供真机对照时手动启用，默认完整保留授权页给出的拉起地址。
private const val USE_CUSTOM_QQ_RETURN = false

internal class QqLaunchRoute(val launchUrl: String, val pendingReturn: QqLoginReturn?)

/** 只接受已经过用户确认、来源与代次复查的外跳。 */
internal fun prepareQqLaunch(
    decision: ExternalJumpCommitDecision.ReadyToLaunch,
    origin: ConfirmedMainFramePage
): QqLaunchRoute? {
    if (!USE_CUSTOM_QQ_RETURN) return QqLaunchRoute(decision.targetUrl, null)
    val route = QqLoginReturn.prepare(decision.targetUrl, origin) ?: return null
    return QqLaunchRoute(route.launchUrl, route)
}

/** 只执行 T04 放行的启动与外跳决策。会话结束后不可重用。 */
class OAuthBrowser(
    private val activity: Activity,
    private val login: OAuthLogin,
    private val current: () -> OAuthLogin?
) {
    private var dialog: AlertDialog? = null
    private var pendingReturn: QqLoginReturn? = null
    private val controller = LoginNavigationController(login.contract) { dismissPrompt() }
    private lateinit var client: LoginClient
    val view = WebView(activity)

    fun start() {
        view.isSaveEnabled = false
        view.isSaveFromParentEnabled = false
        applyRestrictions(view, WebViewRestrictionSpec())
        client = boundClient(
            login.machine, login.attempt, login.worker, controller,
            onInvalidCallback = { notifyFailure("QQ 授权回调校验失败，请重试") }
        ) { decision ->
            when (decision) {
                is ExternalJumpDecision.PendingConfirmation -> showPrompt(decision)
                is ExternalJumpDecision.InterceptedDuplicate -> Unit
                is ExternalJumpDecision.Rejected -> when (decision.reason) {
                    ExternalJumpRejectReason.RULE_MISMATCH -> notifyFailure("不支持此 QQ 授权链接，可继续网页登录")
                    ExternalJumpRejectReason.UNCONFIRMED_ORIGIN -> notifyFailure("请等授权页加载完成后重试")
                    else -> notifyFailure("授权页已变化，请重试")
                }
            }
        }
        view.webViewClient = client
        check(client.loadInitialUrl(view, login.mobileAuthorizationUrl) is InitialLoadDecision.Allow)
    }

    private fun alive() = !activity.isFinishing && !activity.isDestroyed && view.isShown

    private fun notifyFailure(message: String) {
        // A hidden, still mounting WebView can retry. Never toast over QR or a later login.
        if (activity.isFinishing || activity.isDestroyed || current() !== login) return
        Toast.makeText(activity, "$message，或改用扫码登录", Toast.LENGTH_LONG).show()
    }

    private fun showPrompt(request: ExternalJumpDecision.PendingConfirmation) {
        if (!alive() || current() !== login) {
            dismissPrompt()
            notifyFailure("请等授权页显示后重试")
            return
        }
        dialog = AlertDialog.Builder(activity)
            .setMessage("打开 QQ 或 TIM 继续授权？")
            .setNegativeButton("留在网页", null)
            .setPositiveButton("继续") { _, _ -> launch(request) }
            .setOnDismissListener {
                if (dialog === it) dismissPrompt()
            }
            .show()
    }

    private fun dismissPrompt() {
        controller.dismissExternalJumpPrompt()
        val old = dialog
        dialog = null
        old?.dismiss()
    }

    private fun launch(request: ExternalJumpDecision.PendingConfirmation) {
        val active = current()?.takeIf { it === login } ?: return
        if (controller.activeExternalJump() !== request) {
            notifyFailure("授权请求已失效，请重试")
            return
        }
        val generation = try {
            login.vault.pointer().generation
        } catch (_: Exception) {
            notifyFailure("无法核验登录状态，请重试")
            return
        }
        val attempt = login.attempt
        val decision = controller.confirmExternalJump(
            request, view.url, login.machine.state, active.attempt.attemptId, attempt.attemptId,
            alive(), login.now(), attempt.deadline, generation, attempt.generation
        )
        if (decision !is ExternalJumpCommitDecision.ReadyToLaunch) {
            notifyFailure("授权请求已失效，请重试")
            return
        }
        pendingReturn = null
        val route = prepareQqLaunch(decision, request.origin)
        if (route == null) {
            notifyFailure("不支持此 QQ 授权回程，可继续网页登录")
            return
        }
        if (route.pendingReturn != null && !hasExclusiveReturnHandler()) {
            notifyFailure("无法确认 QQ 授权回程由本应用接收，可继续网页登录")
            return
        }
        var resolved = false
        var denied = false
        for (target in EXTERNAL_JUMP_PACKAGES) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(route.launchUrl))
                .setPackage(target).addCategory(Intent.CATEGORY_BROWSABLE)
            try {
                // Package visibility can filter queries even when Android allows a direct
                // launch. Use resolution for diagnostics, never drop the package restriction.
                if (intent.resolveActivity(activity.packageManager) != null) resolved = true
                activity.startActivity(intent)
                pendingReturn = route.pendingReturn
                return
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                denied = true
            }
        }
        val failure = when {
            denied -> "系统限制了 QQ 或 TIM 跳转，请检查权限"
            resolved -> "无法打开 QQ 或 TIM，可继续网页登录"
            else -> "未找到可用的 QQ 或 TIM，请检查安装"
        }
        notifyFailure(failure)
    }

    // Query only, with no account data. A competing handler may receive the login URL.
    @Suppress("DEPRECATION")
    private fun hasExclusiveReturnHandler(): Boolean = try {
        val probe = Intent().setData(Uri.parse(QQ_RETURN_ENDPOINT))
        val handlers = activity.packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
        handlers.singleOrNull()?.activityInfo?.packageName == activity.packageName
    } catch (_: SecurityException) {
        false
    }

    /** Only reload the verified intermediate page in the original, still attached WebView. */
    fun resumeQqLogin(raw: String): Boolean {
        val route = pendingReturn ?: return false
        if (activity.isFinishing || activity.isDestroyed || !view.isAttachedToWindow ||
            current() !== login || login.now() >= login.attempt.deadline ||
            login.vault.pointer().generation != login.attempt.generation
        ) return false
        val target = route.consume(raw, controller, view.url, login.machine.state) ?: return false
        pendingReturn = null
        return client.loadInitialUrl(view, target) is InitialLoadDecision.Allow
    }

    fun close() {
        pendingReturn = null
        dismissPrompt()
        controller.invalidateOrigin()
        teardownLoginWebView(view)
    }
}
