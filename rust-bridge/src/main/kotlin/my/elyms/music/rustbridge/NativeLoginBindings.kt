// SPDX-License-Identifier: GPL-3.0-or-later
package my.elyms.music.rustbridge

/** 仅供桥内抽象登录域原生调用，便于 JVM 单元测试覆盖状态码映射与缺库降级语义。 */
internal interface NativeLoginOps {
    val isAvailable: Boolean
    fun loginAttemptCreate(): Long
    fun loginAttemptCancel(attempt: Long): Long
    fun loginAttemptDestroy(attempt: Long): Long
    fun loginPollEvents(attempt: Long): String
    fun loginLastError(attempt: Long): String
    fun loginOAuthAuthorizeUrl(stateHex32: String): String
    fun loginOAuthCallbackContract(): String
    fun loginMobileQrLaunchUrl(qrcodeId: String): String
    fun loginMobileQrCreate(attempt: Long): String
    fun loginMobileQrRun(attempt: Long, timeoutMs: Long): Long
    fun loginDesktopQrCreate(attempt: Long): String
    fun loginDesktopQrPoll(attempt: Long): String
    fun loginOAuthExchange(attempt: Long, code: String, cookieHeader: String, nowMs: Long): String
    fun loginRefresh(credentialJson: String): String
    fun loginCheckExpired(credentialJson: String): Long
    fun loginLogout(credentialJson: String): Long
}

/**
 * 原生库 `libelyms_bridge.so` 的登录域 JNI 绑定（与解密域 [NativeBindings] 同 `.so` 并列）。
 *
 * 独立状态码段 `-10..-17`，与解密面 `0/-1/-2/-3` 互不相识。
 * 所有 `external fun` 保持默认可见性（外层 `object` 为 `internal`），
 * 避免 Kotlin `internal` 名称修饰破坏 `Java_my_elyms_music_rustbridge_NativeLoginBindings_*` 符号匹配。
 */
internal object NativeLoginBindings {
    const val STATUS_OK: Long = 0L
    const val STATUS_CHECK_ALIVE: Long = 0L
    const val STATUS_CHECK_EXPIRED: Long = 1L

    const val STATUS_NETWORK: Long = -10L
    const val STATUS_CREDENTIAL_EXPIRED: Long = -11L
    const val STATUS_CREDENTIAL_REFRESH: Long = -12L
    const val STATUS_LOGIN_BUSINESS: Long = -13L
    const val STATUS_QR_FLOW: Long = -14L
    const val STATUS_CANCELLED: Long = -15L
    const val STATUS_PROTOCOL: Long = -16L
    const val STATUS_UNAVAILABLE: Long = -17L

    val isAvailable: Boolean
        get() = NativeBindings.isAvailable

    external fun loginAttemptCreate(): Long
    external fun loginAttemptCancel(attempt: Long): Long
    external fun loginAttemptDestroy(attempt: Long): Long
    external fun loginPollEvents(attempt: Long): String
    external fun loginLastError(attempt: Long): String
    external fun loginOAuthAuthorizeUrl(stateHex32: String): String
    external fun loginOAuthCallbackContract(): String
    external fun loginMobileQrLaunchUrl(qrcodeId: String): String
    external fun loginMobileQrCreate(attempt: Long): String
    external fun loginMobileQrRun(attempt: Long, timeoutMs: Long): Long
    external fun loginDesktopQrCreate(attempt: Long): String
    external fun loginDesktopQrPoll(attempt: Long): String
    external fun loginOAuthExchange(attempt: Long, code: String, cookieHeader: String, nowMs: Long): String
    external fun loginRefresh(credentialJson: String): String
    external fun loginCheckExpired(credentialJson: String): Long
    external fun loginLogout(credentialJson: String): Long
}

private object JniNativeLoginOps : NativeLoginOps {
    override val isAvailable: Boolean
        get() = NativeLoginBindings.isAvailable

    override fun loginAttemptCreate(): Long = NativeLoginBindings.loginAttemptCreate()

    override fun loginAttemptCancel(attempt: Long): Long =
        NativeLoginBindings.loginAttemptCancel(attempt)

    override fun loginAttemptDestroy(attempt: Long): Long =
        NativeLoginBindings.loginAttemptDestroy(attempt)

    override fun loginPollEvents(attempt: Long): String =
        NativeLoginBindings.loginPollEvents(attempt)

    override fun loginLastError(attempt: Long): String =
        NativeLoginBindings.loginLastError(attempt)

    override fun loginOAuthAuthorizeUrl(stateHex32: String): String =
        NativeLoginBindings.loginOAuthAuthorizeUrl(stateHex32)

    override fun loginOAuthCallbackContract(): String =
        NativeLoginBindings.loginOAuthCallbackContract()

    override fun loginMobileQrLaunchUrl(qrcodeId: String): String =
        NativeLoginBindings.loginMobileQrLaunchUrl(qrcodeId)

    override fun loginMobileQrCreate(attempt: Long): String =
        NativeLoginBindings.loginMobileQrCreate(attempt)

    override fun loginMobileQrRun(attempt: Long, timeoutMs: Long): Long =
        NativeLoginBindings.loginMobileQrRun(attempt, timeoutMs)

    override fun loginDesktopQrCreate(attempt: Long): String =
        NativeLoginBindings.loginDesktopQrCreate(attempt)

    override fun loginDesktopQrPoll(attempt: Long): String =
        NativeLoginBindings.loginDesktopQrPoll(attempt)

    override fun loginOAuthExchange(
        attempt: Long,
        code: String,
        cookieHeader: String,
        nowMs: Long,
    ): String = NativeLoginBindings.loginOAuthExchange(attempt, code, cookieHeader, nowMs)

    override fun loginRefresh(credentialJson: String): String =
        NativeLoginBindings.loginRefresh(credentialJson)

    override fun loginCheckExpired(credentialJson: String): Long =
        NativeLoginBindings.loginCheckExpired(credentialJson)

    override fun loginLogout(credentialJson: String): Long =
        NativeLoginBindings.loginLogout(credentialJson)
}

/** 不透明登录 attempt 句柄，禁止向日志或上层泄露底层编号。 */
// 替身可构造自己的句柄，生产桥只接受自身注册表中按引用登记的实例。
class LoginAttemptHandle {
    override fun toString(): String = "LoginAttemptHandle"
}

/** 登录域独立错误类型（与解密域 [BridgeError] 完全隔离）。 */
enum class LoginBridgeError {
    NETWORK,
    CREDENTIAL_EXPIRED,
    CREDENTIAL_REFRESH,
    LOGIN_BUSINESS,
    QR_FLOW,
    CANCELLED,
    PROTOCOL,
    UNAVAILABLE,
}

/**
 * 登录桥受控异常：不附原始底层异常（`cause == null`），仅携带映射后的错误类别、
 * 可选状态码与桥内已脱敏的结构化错误 JSON。
 */
class LoginBridgeFailure(
    val reason: LoginBridgeError,
    val statusCode: Long? = null,
    val errorJson: String? = null,
) : Exception(reason.name)

/**
 * 登录桥门面契约。`.so` 缺失时 [isAvailable] 为 `false`，且所有登录入口显式抛出
 * `LoginBridgeFailure(LoginBridgeError.UNAVAILABLE)`，不崩溃、不假装可登。
 */
interface LoginBridge {
    val isAvailable: Boolean

    fun createAttempt(): LoginAttemptHandle
    fun cancelAttempt(attempt: LoginAttemptHandle)
    fun destroyAttempt(attempt: LoginAttemptHandle?)
    fun pollEventsJson(attempt: LoginAttemptHandle): String
    fun lastErrorJson(attempt: LoginAttemptHandle? = null): String

    fun buildOAuthAuthorizeUrl(stateHex32: String): String
    fun oauthCallbackContractJson(): String
    fun buildMobileQrLaunchUrl(qrcodeId: String): String

    fun createMobileQrJson(attempt: LoginAttemptHandle): String
    fun runMobileQr(attempt: LoginAttemptHandle, timeoutMs: Long)
    fun createDesktopQrJson(attempt: LoginAttemptHandle): String
    fun pollDesktopQrJson(attempt: LoginAttemptHandle): String
    fun exchangeOAuthCodeJson(
        attempt: LoginAttemptHandle,
        code: String,
        cookieHeader: String,
        nowMs: Long,
    ): String

    fun refreshCredentialJson(credentialJson: String): String
    fun checkExpired(credentialJson: String): Boolean
    fun logout(credentialJson: String)
}

/**
 * 基于 `libelyms_bridge` 的生产 [LoginBridge] 实现。
 *
 * - `.so` 缺失或符号加载失败时严格以 [LoginBridgeError.UNAVAILABLE] 降级，不崩溃。
 * - 锁顺序固定为 `slot -> tableLock`（与解密桥独立），互不干扰。
 * - 桥内不持久化任何凭据或会话；`qrsig` 永不离开 Rust 侧。
 */
class RustLoginBridge internal constructor(
    private val backend: NativeLoginOps,
) : LoginBridge {
    constructor() : this(JniNativeLoginOps)

    private enum class SlotState {
        ACTIVE,
        REVOKED,
        RELEASED,
    }

    private class AttemptSlot(val id: Long) {
        var state: SlotState = SlotState.ACTIVE
    }

    private val tableLock = Any()
    private val attempts = HashMap<LoginAttemptHandle, AttemptSlot>()

    override val isAvailable: Boolean
        get() = backend.isAvailable

    private fun requireAvailable() {
        if (!backend.isAvailable) {
            throw LoginBridgeFailure(
                reason = LoginBridgeError.UNAVAILABLE,
                statusCode = NativeLoginBindings.STATUS_UNAVAILABLE,
            )
        }
    }

    private fun lookup(attempt: LoginAttemptHandle): AttemptSlot? = synchronized(tableLock) {
        attempts[attempt]
    }

    private fun requireActiveSlot(attempt: LoginAttemptHandle): AttemptSlot {
        val slot = lookup(attempt) ?: throw LoginBridgeFailure(
            reason = LoginBridgeError.PROTOCOL,
            statusCode = NativeLoginBindings.STATUS_PROTOCOL,
        )
        synchronized(slot) {
            if (slot.state != SlotState.ACTIVE) {
                throw LoginBridgeFailure(
                    reason = LoginBridgeError.PROTOCOL,
                    statusCode = NativeLoginBindings.STATUS_PROTOCOL,
                )
            }
        }
        return slot
    }

    private inline fun <T> invokeNative(block: () -> T): T {
        requireAvailable()
        return try {
            block()
        } catch (_: LinkageError) {
            throw LoginBridgeFailure(
                reason = LoginBridgeError.UNAVAILABLE,
                statusCode = NativeLoginBindings.STATUS_UNAVAILABLE,
            )
        } catch (_: SecurityException) {
            throw LoginBridgeFailure(
                reason = LoginBridgeError.UNAVAILABLE,
                statusCode = NativeLoginBindings.STATUS_UNAVAILABLE,
            )
        } catch (failure: LoginBridgeFailure) {
            throw failure
        } catch (_: RuntimeException) {
            throw LoginBridgeFailure(
                reason = LoginBridgeError.PROTOCOL,
                statusCode = NativeLoginBindings.STATUS_PROTOCOL,
            )
        }
    }

    private fun readErrorQuietly(attemptId: Long): String? {
        val raw = try {
            backend.loginLastError(attemptId)
        } catch (_: Throwable) {
            ""
        }
        return raw.ifEmpty { null }
    }

    private fun failFromStatus(status: Long, attemptId: Long): Nothing {
        val errJson = readErrorQuietly(attemptId)
        throw LoginBridgeFailure(
            reason = mapStatusCode(status),
            statusCode = status,
            errorJson = errJson,
        )
    }

    private fun failFromErrorSlot(attemptId: Long): Nothing {
        val errJson = readErrorQuietly(attemptId)
        val parsedCode = errJson?.let { extractErrorCode(it) }
        val mapped = errJson?.let { mapErrorCategory(it) }
            ?: parsedCode?.let { mapStatusCode(it) }
            ?: LoginBridgeError.PROTOCOL
        throw LoginBridgeFailure(
            reason = mapped,
            statusCode = parsedCode ?: NativeLoginBindings.STATUS_PROTOCOL,
            errorJson = errJson,
        )
    }

    override fun createAttempt(): LoginAttemptHandle {
        val id = invokeNative { backend.loginAttemptCreate() }
        if (id <= 0L) {
            failFromStatus(id, 0L)
        }
        val handle = LoginAttemptHandle()
        synchronized(tableLock) {
            attempts[handle] = AttemptSlot(id)
        }
        return handle
    }

    override fun cancelAttempt(attempt: LoginAttemptHandle) {
        val slot = requireActiveSlot(attempt)
        synchronized(slot) {
            if (slot.state != SlotState.ACTIVE) {
                throw LoginBridgeFailure(
                    reason = LoginBridgeError.PROTOCOL,
                    statusCode = NativeLoginBindings.STATUS_PROTOCOL,
                )
            }
            val status = invokeNative { backend.loginAttemptCancel(slot.id) }
            if (status != NativeLoginBindings.STATUS_OK) {
                failFromStatus(status, slot.id)
            }
        }
    }

    override fun destroyAttempt(attempt: LoginAttemptHandle?) {
        if (attempt == null) return
        val slot = lookup(attempt) ?: return
        synchronized(slot) {
            if (slot.state == SlotState.RELEASED) return
            slot.state = SlotState.REVOKED
            val status = invokeNative { backend.loginAttemptDestroy(slot.id) }
            if (status != NativeLoginBindings.STATUS_OK) {
                failFromStatus(status, slot.id)
            }
            slot.state = SlotState.RELEASED
            synchronized(tableLock) {
                attempts.remove(attempt)
            }
        }
    }

    override fun pollEventsJson(attempt: LoginAttemptHandle): String {
        val slot = requireActiveSlot(attempt)
        return synchronized(slot) {
            if (slot.state != SlotState.ACTIVE) {
                throw LoginBridgeFailure(
                    reason = LoginBridgeError.PROTOCOL,
                    statusCode = NativeLoginBindings.STATUS_PROTOCOL,
                )
            }
            invokeNative { backend.loginPollEvents(slot.id) }.ifEmpty { "[]" }
        }
    }

    override fun lastErrorJson(attempt: LoginAttemptHandle?): String {
        if (attempt == null) {
            return invokeNative { backend.loginLastError(0L) }
        }
        val slot = requireActiveSlot(attempt)
        return synchronized(slot) {
            if (slot.state != SlotState.ACTIVE) {
                throw LoginBridgeFailure(
                    reason = LoginBridgeError.PROTOCOL,
                    statusCode = NativeLoginBindings.STATUS_PROTOCOL,
                )
            }
            invokeNative { backend.loginLastError(slot.id) }
        }
    }

    override fun buildOAuthAuthorizeUrl(stateHex32: String): String {
        val url = invokeNative { backend.loginOAuthAuthorizeUrl(stateHex32) }
        if (url.isEmpty()) {
            failFromErrorSlot(0L)
        }
        return url
    }

    override fun oauthCallbackContractJson(): String {
        val json = invokeNative { backend.loginOAuthCallbackContract() }
        if (json.isEmpty()) {
            failFromErrorSlot(0L)
        }
        return json
    }

    override fun buildMobileQrLaunchUrl(qrcodeId: String): String {
        val url = invokeNative { backend.loginMobileQrLaunchUrl(qrcodeId) }
        if (url.isEmpty()) {
            failFromErrorSlot(0L)
        }
        return url
    }

    override fun createMobileQrJson(attempt: LoginAttemptHandle): String {
        val slot = requireActiveSlot(attempt)
        val result = invokeNative { backend.loginMobileQrCreate(slot.id) }
        if (result.isEmpty()) {
            failFromErrorSlot(slot.id)
        }
        return result
    }

    override fun runMobileQr(attempt: LoginAttemptHandle, timeoutMs: Long) {
        val slot = requireActiveSlot(attempt)
        val status = invokeNative { backend.loginMobileQrRun(slot.id, timeoutMs) }
        if (status != NativeLoginBindings.STATUS_OK) {
            failFromStatus(status, slot.id)
        }
    }

    override fun createDesktopQrJson(attempt: LoginAttemptHandle): String {
        val slot = requireActiveSlot(attempt)
        val result = invokeNative { backend.loginDesktopQrCreate(slot.id) }
        if (result.isEmpty()) {
            failFromErrorSlot(slot.id)
        }
        return result
    }

    override fun pollDesktopQrJson(attempt: LoginAttemptHandle): String {
        val slot = requireActiveSlot(attempt)
        val result = invokeNative { backend.loginDesktopQrPoll(slot.id) }
        if (result.isEmpty()) {
            failFromErrorSlot(slot.id)
        }
        return result
    }

    override fun exchangeOAuthCodeJson(
        attempt: LoginAttemptHandle,
        code: String,
        cookieHeader: String,
        nowMs: Long,
    ): String {
        val slot = requireActiveSlot(attempt)
        val result = invokeNative {
            backend.loginOAuthExchange(slot.id, code, cookieHeader, nowMs)
        }
        if (result.isEmpty()) {
            failFromErrorSlot(slot.id)
        }
        return result
    }

    override fun refreshCredentialJson(credentialJson: String): String {
        val result = invokeNative { backend.loginRefresh(credentialJson) }
        if (result.isEmpty()) {
            failFromErrorSlot(0L)
        }
        return result
    }

    override fun checkExpired(credentialJson: String): Boolean {
        val status = invokeNative { backend.loginCheckExpired(credentialJson) }
        return when (status) {
            NativeLoginBindings.STATUS_CHECK_ALIVE -> false
            NativeLoginBindings.STATUS_CHECK_EXPIRED -> true
            else -> failFromStatus(status, 0L)
        }
    }

    override fun logout(credentialJson: String) {
        val status = invokeNative { backend.loginLogout(credentialJson) }
        if (status != NativeLoginBindings.STATUS_OK) {
            failFromStatus(status, 0L)
        }
    }

    internal companion object {
        private val CATEGORY_REGEX = Regex(""""category"\s*:\s*"([a-z_]+)"""")
        private val CODE_REGEX = Regex(""""code"\s*:\s*(-?\d+)""")

        fun mapStatusCode(status: Long): LoginBridgeError = when (status) {
            NativeLoginBindings.STATUS_NETWORK -> LoginBridgeError.NETWORK
            NativeLoginBindings.STATUS_CREDENTIAL_EXPIRED -> LoginBridgeError.CREDENTIAL_EXPIRED
            NativeLoginBindings.STATUS_CREDENTIAL_REFRESH -> LoginBridgeError.CREDENTIAL_REFRESH
            NativeLoginBindings.STATUS_LOGIN_BUSINESS -> LoginBridgeError.LOGIN_BUSINESS
            NativeLoginBindings.STATUS_QR_FLOW -> LoginBridgeError.QR_FLOW
            NativeLoginBindings.STATUS_CANCELLED -> LoginBridgeError.CANCELLED
            NativeLoginBindings.STATUS_PROTOCOL -> LoginBridgeError.PROTOCOL
            NativeLoginBindings.STATUS_UNAVAILABLE -> LoginBridgeError.UNAVAILABLE
            else -> LoginBridgeError.PROTOCOL
        }

        fun mapErrorCategory(errorJson: String): LoginBridgeError? =
            when (CATEGORY_REGEX.find(errorJson)?.groupValues?.getOrNull(1)) {
                "network" -> LoginBridgeError.NETWORK
                "credential_expired" -> LoginBridgeError.CREDENTIAL_EXPIRED
                "credential_refresh" -> LoginBridgeError.CREDENTIAL_REFRESH
                "login_business" -> LoginBridgeError.LOGIN_BUSINESS
                "qr_flow" -> LoginBridgeError.QR_FLOW
                "cancelled" -> LoginBridgeError.CANCELLED
                "protocol" -> LoginBridgeError.PROTOCOL
                "unavailable" -> LoginBridgeError.UNAVAILABLE
                else -> null
            }

        fun extractErrorCode(errorJson: String): Long? =
            CODE_REGEX.find(errorJson)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }
}
