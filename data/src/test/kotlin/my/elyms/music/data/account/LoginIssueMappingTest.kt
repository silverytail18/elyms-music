package my.elyms.music.data.account

import my.elyms.music.domain.LoginIssue
import my.elyms.music.rustbridge.LoginBridgeError.*
import my.elyms.music.rustbridge.LoginBridgeFailure
import org.junit.Assert.*
import org.junit.Test

class LoginIssueMappingTest {
    @Test fun bridgeCategoriesOnlyExposeFixedCopy() {
        for ((failure, expected) in listOf(
            NETWORK to "网络连接失败，请检查网络后重试",
            CREDENTIAL_EXPIRED to "登录已过期，请重新登录",
            CREDENTIAL_REFRESH to "登录状态刷新失败，请重新登录",
            PROTOCOL to "登录出现异常，请稍后重试",
            UNAVAILABLE to "登录组件暂不可用，请安装包含完整登录组件的版本",
            CANCELLED to null,
        )) {
            val error = LoginBridgeFailure(failure, errorJson = """{"message":"private-marker"}""")
            assertEquals(expected, error.loginIssue()?.message)
        }
    }

    @Test fun businessCodesUseDetailsOrDirectCodeAndIgnoreUpstreamText() {
        for ((code, expected) in mapOf(
            1000 to LoginIssue.Expired, 104401 to LoginIssue.Expired, 104400 to LoginIssue.Expired,
            20277 to LoginIssue.Restricted, 20278 to LoginIssue.Restricted, 20279 to LoginIssue.DeviceLimit,
            20450 to LoginIssue.Banned, 104604 to LoginIssue.RateLimited, 20272 to LoginIssue.Binding,
            20274 to LoginIssue.Binding, 20271 to LoginIssue.Unsuccessful,
        )) {
            val json = """{"code":$code,"message":"private-marker"}"""
            assertEquals(expected, LoginBridgeFailure(LOGIN_BUSINESS, -13, json).loginIssue())
            assertEquals(expected, LoginBridgeFailure(LOGIN_BUSINESS, code.toLong()).loginIssue())
            assertFalse(expected.message.contains(code.toString()))
        }
        assertEquals(LoginIssue.Unsuccessful, LoginBridgeFailure(LOGIN_BUSINESS, -13, "{broken").loginIssue())
    }

    @Test fun qrFlowDistinguishesTimeoutRefusalCancellationAndUnknown() {
        for ((reason, expected) in mapOf(
            "timeout" to LoginIssue.QrExpired, "refused" to LoginIssue.Refused, "cancelled" to null,
            "flow_ended" to LoginIssue.Unsuccessful, "private-marker" to LoginIssue.Unsuccessful,
        )) {
            assertEquals(expected, LoginBridgeFailure(QR_FLOW, -14, """{"reason":"$reason"}""").loginIssue())
        }
    }
}
