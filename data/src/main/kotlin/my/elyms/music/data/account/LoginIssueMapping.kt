package my.elyms.music.data.account

import kotlinx.serialization.Serializable
import my.elyms.music.data.protocol.wire
import my.elyms.music.domain.LoginIssue
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure

@Serializable
internal class LoginFailureDetails(
    val code: Long? = null,
    val reason: String? = null,
    val retryable: Boolean = false,
)

internal fun LoginBridgeFailure.details() = errorJson?.let {
    runCatching { wire.decodeFromString<LoginFailureDetails>(it) }.getOrNull()
}

internal fun businessIssue(code: Long?): LoginIssue = when (code) {
    1000L, 104401L, 104400L -> LoginIssue.Expired
    20277L, 20278L -> LoginIssue.Restricted
    20279L -> LoginIssue.DeviceLimit
    20450L -> LoginIssue.Banned
    104604L, 429L, 2001L -> LoginIssue.RateLimited
    20272L, 20274L -> LoginIssue.Binding
    else -> LoginIssue.Unsuccessful
}

/** 同时兼容 JNI 的状态码返回和读错误槽返回。主动取消没有错误提示。 */
fun LoginBridgeFailure.loginIssue(): LoginIssue? = when (reason) {
    LoginBridgeError.NETWORK -> LoginIssue.Network
    LoginBridgeError.CREDENTIAL_EXPIRED -> LoginIssue.Expired
    LoginBridgeError.CREDENTIAL_REFRESH -> LoginIssue.RefreshFailed
    LoginBridgeError.LOGIN_BUSINESS -> businessIssue(details()?.code ?: statusCode)
    LoginBridgeError.QR_FLOW -> when (details()?.reason) {
        "timeout", "expired" -> LoginIssue.QrExpired
        "refused", "rejected" -> LoginIssue.Refused
        "cancelled", "canceled" -> null
        else -> LoginIssue.Unsuccessful
    }
    LoginBridgeError.CANCELLED -> null
    LoginBridgeError.PROTOCOL -> LoginIssue.Unexpected
    LoginBridgeError.UNAVAILABLE -> LoginIssue.Unavailable
}
