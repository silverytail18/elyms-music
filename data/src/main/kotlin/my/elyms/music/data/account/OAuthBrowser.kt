package my.elyms.music.data.account

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast

/** 只执行 T04 放行的启动与外跳决策。会话结束后不可重用。 */
class OAuthBrowser(
    private val activity: Activity,
    private val login: OAuthLogin,
    private val current: () -> OAuthLogin?
) {
    private var dialog: AlertDialog? = null
    private val controller = LoginNavigationController { dismissPrompt() }
    val view = WebView(activity)

    fun start() {
        view.isSaveEnabled = false
        view.isSaveFromParentEnabled = false
        applyRestrictions(view, WebViewRestrictionSpec())
        val client = boundClient(login.machine, login.attempt, login.worker, controller) { decision ->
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
        check(client.loadInitialUrl(view, mobileAuthorizationUrl(login.attempt)) is InitialLoadDecision.Allow)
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
        var resolved = false
        var denied = false
        for (target in decision.packages) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(decision.targetUrl))
                .setPackage(target).addCategory(Intent.CATEGORY_BROWSABLE)
            try {
                // Package visibility can filter queries even when Android allows a direct
                // launch. Use resolution for diagnostics, never drop the package restriction.
                if (intent.resolveActivity(activity.packageManager) != null) resolved = true
                activity.startActivity(intent)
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

    fun close() {
        dismissPrompt()
        controller.invalidateOrigin()
        teardownLoginWebView(view)
    }
}
