package my.elyms.music.data.account

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import kotlinx.serialization.Serializable

internal const val MAX_OAUTH_URL_BYTES = 8 * 1024
private const val MAX_OAUTH_CODE_CHARS = 2048

/**
 * Controlled WebView security specification for T04 OAuth login.
 *
 * Supersedes the E2 offline placeholder (`require(!javascript)`): real QQ mobile OAuth pages
 * (`graph.qq.com/oauth2.0/authorize?display=mobile` -> `xui.ptlogin2.qq.com/cgi-bin/xlogin`)
 * require JavaScript and DOM Storage (`localStorage`) to render and submit. All high-risk
 * surfaces (file/content access, mixed content, remote debugging, JS bridge, third-party
 * cookies) remain hard-locked off.
 */
internal data class WebViewRestrictionSpec(
    val fileAccess: Boolean = false,
    val contentAccess: Boolean = false,
    val mixedContent: Boolean = false,
    val debugging: Boolean = false,
    val javascript: Boolean = true,
    val domStorage: Boolean = true,
    val javascriptBridge: Boolean = false,
    val thirdPartyCookies: Boolean = false
) {
    init {
        require(
            !fileAccess &&
                !contentAccess &&
                !mixedContent &&
                !debugging &&
                !javascriptBridge &&
                !thirdPartyCookies
        )
    }
}

/**
 * Exact 9-host HTTPS allowlist for QQ OAuth / ptlogin main-frame navigation
 * (aligned with E3 research §1.2(3) / §1.3 and YAQMC `oauth.rs` host facts).
 */
internal val ALLOWED_MAIN_FRAME_HOSTS: Set<String> = setOf(
    "graph.qq.com",
    "connect.qq.com",
    "openmobile.qq.com",
    "open.mobile.qq.com",
    "qm.qq.com",
    "xui.ptlogin2.qq.com",
    "ssl.ptlogin2.qq.com",
    "ssl.ptlogin2.graph.qq.com",
    "ui.ptlogin2.qq.com"
)

/** 每次授权从桥读取一次，导航与后台状态机共享同一份不可变契约。 */
@Serializable
internal class OAuthCallbackContract(
    val host: String,
    val path: String,
    val loginType: String,
    val surl: String,
    val urlPrefix: String
) {
    init {
        val endpoint = requireNotNull(official(urlPrefix))
        require(endpoint.host == host && endpoint.rawPath == path && endpoint.rawQuery == null)
        require(path.startsWith('/') && loginType.isNotBlank() && surl.isNotBlank())
    }
}

internal const val EXTERNAL_JUMP_SCHEME = "wtloginmqq"
internal const val EXTERNAL_JUMP_HOST = "ptlogin"
internal const val EXTERNAL_JUMP_PATH = "/qlogin"
internal val EXTERNAL_JUMP_PACKAGES: List<String> = listOf(
    "com.tencent.mobileqq",
    "com.tencent.tim"
)

internal val ALLOWED_MAIN_FRAME_METHODS: Set<String> = setOf("GET", "POST")
internal val ALLOWED_SUBRESOURCE_METHODS: Set<String> = setOf("GET", "POST", "HEAD", "OPTIONS")

private val ALLOWED_CALLBACK_KEYS: Set<String> = setOf("login_type", "surl", "state", "code")

private fun parseBoundedUri(raw: String?): URI? {
    if (raw.isNullOrBlank()) return null
    if (raw.any(Char::isISOControl)) return null
    if (raw.toByteArray(Charsets.UTF_8).size > MAX_OAUTH_URL_BYTES) return null
    return try {
        URI(raw)
    } catch (_: java.net.URISyntaxException) {
        null
    }
}

/**
 * Validates that a raw URI path has no traversal segments (`.` / `..`), no backslashes,
 * and no malformed or sensitive percent-encodings (`%2f`, `%5c`, `%2e`, `%00`, controls).
 */
private fun hasSafePath(rawPath: String): Boolean {
    if (rawPath.isNotEmpty() && !rawPath.startsWith('/')) return false
    if ('\\' in rawPath) return false
    var i = 0
    while (i < rawPath.length) {
        if (rawPath[i] == '%') {
            if (i + 2 >= rawPath.length) return false
            val hi = hexNibble(rawPath[i + 1])
            val lo = hexNibble(rawPath[i + 2])
            if (hi < 0 || lo < 0) return false
            val byteVal = (hi shl 4) or lo
            if (byteVal <= 0x1F || byteVal == 0x7F ||
                byteVal == '/'.code || byteVal == '\\'.code || byteVal == '.'.code
            ) {
                return false
            }
            i += 3
        } else {
            i++
        }
    }
    if (rawPath.isNotEmpty()) {
        for (segment in rawPath.split('/')) {
            if (segment == "." || segment == "..") return false
        }
    }
    return true
}

private fun official(raw: String?): URI? {
    val uri = parseBoundedUri(raw) ?: return null
    val host = uri.host ?: return null
    val rawPath = uri.rawPath ?: return null
    return uri.takeIf {
        it.scheme == "https" &&
            it.rawAuthority == host &&
            it.port == -1 &&
            it.rawUserInfo == null &&
            it.rawFragment == null &&
            hasSafePath(rawPath)
    }
}

/**
 * Exact 9-host HTTPS main-frame navigation allowlist.
 * Requires `https`, exact lowercase host match, default port (rejects explicit `:443`),
 * no userinfo, no fragment, safe path (no traversal / encoded slash), and length <= 8 KiB.
 */
internal fun allowedPage(raw: String?): Boolean {
    val uri = official(raw) ?: return false
    return uri.host in ALLOWED_MAIN_FRAME_HOSTS
}

/**
 * Broadly identifies any request targeting the QQ OAuth callback endpoint
 * regardless of scheme, port, query validity, or
 * path normalization tricks, so callback candidates are always intercepted and never fall
 * through to generic navigation or non-main-frame HTTPS resource allow rules.
 */
internal fun OAuthCallbackContract.isCallbackCandidate(raw: String?): Boolean {
    if (raw.isNullOrBlank()) return false
    val uri = try {
        URI(raw)
    } catch (_: java.net.URISyntaxException) {
        return false
    }
    val host = uri.host ?: return false
    if (!host.equals(this.host, ignoreCase = true)) return false
    val rawPath = uri.rawPath ?: return false
    if (rawPath == path || uri.normalize().rawPath == path) return true
    val decoded = strictPercentDecode(rawPath) ?: return false
    if (decoded == path) return true
    return try {
        URI(null, null, decoded, null).normalize().rawPath == path
    } catch (_: java.net.URISyntaxException) {
        false
    }
}

/**
 * Strict RFC 3986 percent-decoder that preserves literal `+` (unlike `URLDecoder.decode`),
 * rejects malformed `%xx` sequences, and enforces strict UTF-8 decoding.
 */
internal fun strictPercentDecode(raw: String): String? {
    val bytes = java.io.ByteArrayOutputStream(raw.length)
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        if (ch == '%') {
            if (i + 2 >= raw.length) return null
            val hi = hexNibble(raw[i + 1])
            val lo = hexNibble(raw[i + 2])
            if (hi < 0 || lo < 0) return null
            bytes.write((hi shl 4) or lo)
            i += 3
        } else if (ch.code <= 0x7F) {
            bytes.write(ch.code)
            i++
        } else {
            bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
            i++
        }
    }
    val arr = bytes.toByteArray()
    return decodeStrictUtf8(arr, arr.size)
}

private fun decodeStrictUtf8(bytes: ByteArray, length: Int): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes, 0, length))
        .toString()
} catch (_: CharacterCodingException) {
    null
}

private fun hexNibble(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

private fun OAuthCallbackContract.parseCallbackParams(raw: String): Map<String, String>? {
    val uri = official(raw) ?: return null
    if (uri.host != host || uri.rawPath != path) return null
    val query = uri.rawQuery ?: return null
    if (query.isEmpty()) return null
    val values = mutableMapOf<String, String>()
    for (part in query.split('&')) {
        val eq = part.indexOf('=')
        if (eq <= 0) return null
        val key = part.substring(0, eq)
        if (key !in ALLOWED_CALLBACK_KEYS || key in values) return null
        val decoded = strictPercentDecode(part.substring(eq + 1)) ?: return null
        values[key] = decoded
    }
    if (values["login_type"] != loginType || values["surl"] != surl) return null
    val state = values["state"] ?: return null
    if (state.isBlank() || state.any(Char::isISOControl)) return null
    val code = values["code"] ?: return null
    if (code.isBlank() || code.length > MAX_OAUTH_CODE_CHARS || code.any(Char::isISOControl)) {
        return null
    }
    return values
}

/**
 * Validates exact callback URL shape and parameter set without checking expected `state`.
 */
internal fun OAuthCallbackContract.hasValidCallbackShape(raw: String): Boolean = parseCallbackParams(raw) != null

/**
 * Validates exact callback URL path, unique parameter set, constant-time `state` match,
 * and returns the strictly percent-decoded authorization `code` (preserving literal `+`).
 */
internal fun OAuthCallbackContract.callbackCode(raw: String, state: String): String? {
    if (state.isBlank()) return null
    val values = parseCallbackParams(raw) ?: return null
    val actualState = values["state"] ?: return null
    if (!MessageDigest.isEqual(
            actualState.toByteArray(Charsets.UTF_8),
            state.toByteArray(Charsets.UTF_8)
        )
    ) {
        return null
    }
    return values["code"]
}

/**
 * Execution Point C non-main-frame resource rule:
 * Rejects callback candidates first, then allows only `https` requests without userinfo,
 * within 8 KiB, with safe methods (`GET`, `POST`, `HEAD`, `OPTIONS`).
 */
internal fun OAuthCallbackContract.allowedSubresourceRequest(raw: String?, method: String): Boolean {
    if (isCallbackCandidate(raw)) return false
    if (method !in ALLOWED_SUBRESOURCE_METHODS) return false
    val uri = parseBoundedUri(raw) ?: return false
    val host = uri.host ?: return false
    if (host.isBlank()) return false
    return uri.scheme == "https" &&
        uri.rawUserInfo == null &&
        (uri.port == -1 || uri.port == 443)
}

/**
 * Single allowlisted external jump rule for QQ mobile one-tap login:
 * exact `wtloginmqq://ptlogin/qlogin`, no userinfo, no port, no fragment, <= 8 KiB,
 * no control characters. Explicitly rejects `http`, `https`, `intent`, and all other schemes.
 */
internal fun isAllowedExternalJump(raw: String?): Boolean {
    val uri = parseBoundedUri(raw) ?: return false
    val scheme = uri.scheme ?: return false
    if (scheme == "http" || scheme == "https" || scheme == "intent") return false
    return scheme == EXTERNAL_JUMP_SCHEME &&
        uri.host == EXTERNAL_JUMP_HOST &&
        uri.rawAuthority == EXTERNAL_JUMP_HOST &&
        uri.rawUserInfo == null &&
        uri.port == -1 &&
        uri.rawPath == EXTERNAL_JUMP_PATH &&
        uri.rawFragment == null
}
