package my.elyms.music.ui.login

import android.net.Uri
import java.net.URLDecoder
import java.net.URLEncoder
import org.json.JSONObject

private const val AUTHORIZATION = "https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id="
private val encodedId = Regex("(?:[a-zA-Z0-9.*_~+-]|%[0-9a-fA-F]{2})++")

/** Only a single identifier from the bridge may be handed to QQ Music's in-app browser. */
internal fun musicAuthorizationUrl(url: String): String? {
    if (url.length > 2048 || !url.startsWith(AUTHORIZATION)) return null
    val raw = url.substring(AUTHORIZATION.length)
    if (!encodedId.matches(raw)) return null
    val id = URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    if (id.isBlank() || id != id.trim() || id.toByteArray().size > 512 ||
        id.any { it.isISOControl() || it == '\uFFFD' }
    ) return null
    val encoded = URLEncoder.encode(id, "UTF-8").replace("+", "%20").replace("%7E", "~")
    return AUTHORIZATION + encoded
}

internal fun musicAuthorizationUri(authorization: String): Uri =
    Uri.parse("qqmusic://qq.com/ui/openUrl").buildUpon()
        .appendQueryParameter("p", JSONObject().put("url", authorization).toString())
        .build()
