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
            if (decision is ExternalJumpDecision.PendingConfirmation) showPrompt(decision)
        }
        view.webViewClient = client
        check(client.loadInitialUrl(view, mobileAuthorizationUrl(login.attempt)) is InitialLoadDecision.Allow)
    }

    private fun alive() = !activity.isFinishing && !activity.isDestroyed && view.isShown

    private fun showPrompt(request: ExternalJumpDecision.PendingConfirmation) {
        if (!alive() || current() !== login) {
            dismissPrompt()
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
        val active = current() ?: return
        if (controller.activeExternalJump() !== request) return
        val generation = try {
            login.vault.pointer().generation
        } catch (_: Exception) {
            return
        }
        val attempt = login.attempt
        val decision = controller.confirmExternalJump(
            request, view.url, login.machine.state, active.attempt.attemptId, attempt.attemptId,
            alive(), login.now(), attempt.deadline, generation, attempt.generation
        )
        if (decision !is ExternalJumpCommitDecision.ReadyToLaunch) return
        for (target in decision.packages) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(decision.targetUrl))
                .setPackage(target).addCategory(Intent.CATEGORY_BROWSABLE)
            try {
                activity.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        Toast.makeText(activity, "无法打开 QQ 或 TIM，可继续网页登录或改用扫码登录", Toast.LENGTH_LONG).show()
    }

    fun close() {
        dismissPrompt()
        controller.invalidateOrigin()
        teardownLoginWebView(view)
    }
}
