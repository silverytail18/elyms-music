package my.elyms.music.data.account

import java.net.URI
import java.net.URLDecoder

internal data class WebViewRestrictionSpec(
    val fileAccess: Boolean = false, val contentAccess: Boolean = false,
    val mixedContent: Boolean = false, val debugging: Boolean = false,
    val javascript: Boolean = false, val javascriptBridge: Boolean = false
) {
    init {
        require(!fileAccess && !contentAccess && !mixedContent && !debugging && !javascript && !javascriptBridge)
    }
}

private val pages = setOf(
    "graph.qq.com/oauth2.0/authorize", "graph.qq.com/oauth2.0/show",
    "openmobile.qq.com/oauth2.0/m_authorize", "xui.ptlogin2.qq.com/cgi-bin/xlogin",
    "ssl.ptlogin2.qq.com/login", "ssl.ptlogin2.graph.qq.com/check_sig"
)

private fun official(raw: String?): URI? {
    if (raw == null) return null
    val uri = try { URI(raw) } catch (_: java.net.URISyntaxException) { return null }
    return uri.takeIf {
        it.scheme == "https" && it.host != null && it.rawAuthority == it.host &&
            it.rawFragment == null && it.rawPath != null
    }
}

internal fun allowedPage(raw: String?): Boolean {
    val uri = official(raw) ?: return false
    return uri.host + uri.rawPath in pages
}

internal fun callbackCode(raw: String, state: String): String? {
    val uri = official(raw) ?: return null
    if (uri.host != "y.qq.com" || uri.rawPath != "/portal/wx_redirect.html") return null
    val values = mutableMapOf<String, String>()
    for (part in (uri.rawQuery ?: return null).split('&')) {
        val key = part.substringBefore('=')
        if (key !in setOf("login_type", "surl", "state", "code") || key in values) return null
        values[key] = URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
    }
    if (values["login_type"] != "1" || values["surl"] != "https://y.qq.com/" ||
        values["state"] != state) return null
    return values["code"]?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
}
