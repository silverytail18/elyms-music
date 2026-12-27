package my.elyms.music.data.account

import java.net.URI
import java.net.URLEncoder
import java.util.UUID

internal const val QQ_RETURN_ENDPOINT = "my.elyms.music://ptlogin/jump"
private const val JUMP = "https://ssl.ptlogin2.qq.com/jump?"
private val pageKeys = setOf(
    "u1", "pt_report", "ptdrvs", "pt_ttype", "pt_aid", "daid", "low_login_enable",
    "low_login_hour", "style", "pt_ua", "pt_browser", "pt_appname", "pt_package",
    "pt_3rd_aid", "pt_openlogin_data"
)
private val clientKeys = setOf("clientuin", "clientkey", "keyindex")

private fun uniqueParams(query: String): Map<String, String>? {
    val params = mutableMapOf<String, String>()
    for (part in query.split('&')) {
        val key = part.substringBefore('=')
        if (key.isEmpty() || '=' !in part || key in params) return null
        val value = strictPercentDecode(part.substringAfter('=')) ?: return null
        if (value.isBlank() || value.any(Char::isISOControl)) return null
        params[key] = value
    }
    return params
}

/** One confirmed qlogin launch. Never persist the return URL or use it as an OAuth callback. */
internal class QqLoginReturn private constructor(
    val launchUrl: String,
    private val prefix: String,
    private val expected: Map<String, String>,
    private val origin: ConfirmedMainFramePage
) {
    private var consumed = false

    // Called on the UI thread, only by the browser that launched this request.
    fun consume(
        raw: String,
        controller: LoginNavigationController,
        currentUrl: String?,
        state: LoginState
    ): String? {
        if (consumed || state != LoginState.AwaitingCallback || controller.isContainmentTriggered() ||
            controller.confirmedPage() != origin || currentUrl != origin.url ||
            raw.length > MAX_OAUTH_URL_BYTES || raw.toByteArray().size > MAX_OAUTH_URL_BYTES ||
            !raw.startsWith(prefix)
        ) return null
        val payload = raw.removePrefix(prefix)
        val target = if (payload.startsWith(JUMP)) payload else strictPercentDecode(payload) ?: return null
        if (!target.startsWith(JUMP) || !allowedPage(target)) return null
        val params = uniqueParams(target.removePrefix(JUMP)) ?: return null
        if (params.keys != expected.keys + clientKeys || !params.entries.containsAll(expected.entries)) return null
        // The caller must submit this URL through LoginClient.loadInitialUrl (gate A).
        consumed = true
        return target
    }

    companion object {
        fun prepare(raw: String, origin: ConfirmedMainFramePage): QqLoginReturn? {
            if (!isAllowedExternalJump(raw) || !allowedPage(origin.url)) return null
            val query = URI(raw).rawQuery ?: return null
            val outer = uniqueParams(query) ?: return null
            if (outer.keys.any { it != "p" && it != "schemacallback" }) return null
            val jump = outer["p"] ?: return null
            if (!jump.startsWith(JUMP) || !allowedPage(jump)) return null
            val expected = uniqueParams(jump.removePrefix(JUMP)) ?: return null
            if (expected.keys.any { it !in pageKeys } || expected["pt_report"] != "1" ||
                expected["u1"] != "https://connect.qq.com"
            ) return null

            // login_10.js selects a browser callback from the UA. Keep p byte-for-byte,
            // replace the entire outer query, and bind this return to one launch, not just one login.
            val p = query.split('&').single { it.startsWith("p=") }
            val prefix = "$QQ_RETURN_ENDPOINT?id=${UUID.randomUUID()}&url="
            val launch = raw.substringBefore('?') + "?" + p +
                "&schemacallback=" + URLEncoder.encode(prefix, "UTF-8")
            if (!isAllowedExternalJump(launch)) return null
            return QqLoginReturn(launch, prefix, expected, origin)
        }
    }
}
