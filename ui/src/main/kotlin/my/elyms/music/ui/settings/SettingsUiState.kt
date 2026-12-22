package my.elyms.music.ui.settings

import java.util.Locale
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AccountSnapshot
import my.elyms.music.domain.SettingsPort

/**
 * 二进制单位换算常量（对齐 P12 与 `docs/t19-settings-contract.md`）：
 * 1 GiB = 1,073,741,824 字节，支持 1..4 GiB 四档，默认 2 GiB。
 */
const val BYTES_PER_GIB: Long = 1L shl 30
val CACHE_LIMIT_OPTIONS_GIB: List<Int> = listOf(1, 2, 3, 4)

const val CACHE_LIMIT_EFFECT_NOTE: String =
    "保存后对后续新建的缓存策略生效；已开库的播放服务沿用原值，暂停、切曲或定位不保证重新开库。"

const val P5_LOGOUT_DIALOG_TITLE: String = "确认退出登录"
const val P5_LOGOUT_CONFIRM_MESSAGE: String =
    "退出登录将销毁当前账号的旧代凭据、私有数据、缓存、设置、历史及队列断点，且不可恢复。确认继续吗？"

/**
 * 媒体缓存清理结果呈现。
 *
 * 严格区分 [Cleared]、[Busy] 与 [Failed]：
 * - [Busy] 属于播放服务占用提示，不是失败态（整个服务持有期间均返回 BUSY，含暂停和空闲）。
 */
sealed interface CacheClearNotice {
    val message: String

    data class Cleared(
        override val message: String = DEFAULT_CLEARED_MESSAGE,
    ) : CacheClearNotice

    data class Busy(
        override val message: String = DEFAULT_BUSY_MESSAGE,
    ) : CacheClearNotice

    data class Failed(
        override val message: String = DEFAULT_FAILED_MESSAGE,
    ) : CacheClearNotice

    companion object {
        const val DEFAULT_CLEARED_MESSAGE = "媒体缓存已清空（缓存上限、播放历史与队列断点均已保留）"
        const val DEFAULT_BUSY_MESSAGE =
            "播放服务占用缓存中（含暂停与空闲期间），请停止播放并等待播放服务结束后重试"
        const val DEFAULT_FAILED_MESSAGE = "缓存清理未完成（可能已部分清理），请稍后重试"
    }
}

data class CacheUiState(
    val limitBytes: Long = SettingsPort.DEFAULT_BYTES,
    val limitLabel: String = formatCacheLimitGiB(limitBytes),
    val selectedOptionGiB: Int? = resolveCacheLimitOptionGiB(limitBytes),
    val isUpdatingLimit: Boolean = false,
    val isClearingCache: Boolean = false,
    val clearNotice: CacheClearNotice? = null,
    val limitErrorMessage: String? = null,
)

/**
 * 账号区呈现状态。
 *
 * 仅由 `AccountPort.current()` 驱动：`null` 一律映射为 [LoggedOut]，
 * 访客作用域（如 `AccountScope("guest", 0)`）不代表已登录账号。
 */
sealed interface AccountUiState {
    data object LoggedOut : AccountUiState

    data class LoggedIn(
        val snapshot: AccountSnapshot,
        val displayNickname: String = snapshot.nickname.trim().ifEmpty { DEFAULT_LOGGED_IN_NICKNAME },
    ) : AccountUiState

    companion object {
        const val DEFAULT_LOGGED_IN_NICKNAME = "已登录账号"
    }
}

sealed interface LogoutConfirmState {
    data object Hidden : LogoutConfirmState
    data object AwaitingConfirmation : LogoutConfirmState
    data object LoggingOut : LogoutConfirmState
}

sealed interface SettingsContentState {
    val scope: AccountScope

    data class Loading(
        override val scope: AccountScope,
    ) : SettingsContentState

    data class Ready(
        override val scope: AccountScope,
        val cache: CacheUiState,
        val account: AccountUiState,
        val logoutConfirmState: LogoutConfirmState = LogoutConfirmState.Hidden,
        val accountErrorMessage: String? = null,
    ) : SettingsContentState

    data class Error(
        override val scope: AccountScope,
        val message: String,
    ) : SettingsContentState
}

data class SettingsUiState(
    val activeScope: AccountScope,
    val content: SettingsContentState = SettingsContentState.Loading(activeScope),
) {
    val ready: SettingsContentState.Ready?
        get() = content as? SettingsContentState.Ready

    val canLogout: Boolean
        get() {
            val current = ready ?: return false
            return current.account is AccountUiState.LoggedIn &&
                current.logoutConfirmState == LogoutConfirmState.Hidden
        }

    val isLogoutDialogVisible: Boolean
        get() = ready?.logoutConfirmState == LogoutConfirmState.AwaitingConfirmation

    val isLoggingOut: Boolean
        get() = ready?.logoutConfirmState == LogoutConfirmState.LoggingOut
}

/**
 * 同步拦截账号代次切换首帧，防止上一代次的设置、账号或确认框短暂渲染。
 */
fun resolveScopedSettingsUiState(
    expectedScope: AccountScope,
    state: SettingsUiState,
): SettingsUiState {
    if (state.activeScope == expectedScope && state.content.scope == expectedScope) {
        return state
    }
    return SettingsUiState(activeScope = expectedScope)
}

fun cacheLimitBytesForGiB(gib: Int): Long {
    require(gib in CACHE_LIMIT_OPTIONS_GIB) { "缓存上限档位仅支持 1..4 GiB" }
    return gib.toLong() * BYTES_PER_GIB
}

fun resolveCacheLimitOptionGiB(bytes: Long): Int? {
    if (bytes <= 0L || bytes % BYTES_PER_GIB != 0L) return null
    val gib = (bytes / BYTES_PER_GIB).toInt()
    return gib.takeIf { it in CACHE_LIMIT_OPTIONS_GIB }
}

fun formatCacheLimitGiB(bytes: Long): String {
    if (bytes <= 0L) return "0 GiB"
    if (bytes % BYTES_PER_GIB == 0L) {
        return "${bytes / BYTES_PER_GIB} GiB"
    }
    val gib = bytes.toDouble() / BYTES_PER_GIB.toDouble()
    return String.format(Locale.US, "%.2f GiB", gib)
}

val GUEST_ACCOUNT_SCOPE: AccountScope = AccountScope("guest", 0L)

fun isGuestAccountScope(scope: AccountScope): Boolean = scope == GUEST_ACCOUNT_SCOPE

fun mapAccountSnapshot(snapshot: AccountSnapshot?): AccountUiState =
    if (snapshot == null || isGuestAccountScope(snapshot.scope)) {
        AccountUiState.LoggedOut
    } else {
        AccountUiState.LoggedIn(snapshot = snapshot)
    }

data class ThirdPartyLicenseItem(
    val name: String,
    val version: String,
    val license: String,
    val note: String,
)

/**
 * 关于区静态声明数据源。
 *
 * 版本号与许可结论严格来自：
 * - 根 `LICENSE`（GNU General Public License v3.0）
 * - `design-draft-2026-12-21/LICENSE-CHECK-qm-api-rs.md`
 * - `design-draft-2026-12-21/LICENSE-CHECK-qm-api-rs-transitive.md`
 * - `gradle/libs.versions.toml` 与 `rust-bridge/native/elyms-bridge/Cargo.toml`
 */
object SettingsAboutCatalog {
    const val APP_NAME: String = "Elyms Music"
    const val APP_LICENSE_SPDX: String = "GPL-3.0-or-later"
    const val APP_LICENSE_TITLE: String = "GNU General Public License v3.0 或更高版本"

    val APP_LICENSE_HIGHLIGHTS: List<String> = listOf(
        "本应用整体依据 GNU General Public License Version 3（2007 年 6 月 29 日）或其后版本（GPL-3.0-or-later）发布。",
        "你有权出于任何目的运行本程序、研读并修改其源代码，以及按相同许可条件再分发原版或修改版本。",
        "若向他人分发本程序或其衍生作品，须保留版权与许可声明，并向接收者提供对应源代码，且衍生作品须继续适用 GPL-3.0-or-later。",
        "本程序按「现状」提供，不附带任何明示或默示担保（详见仓库根目录 LICENSE 全文）。",
    )

    val THIRD_PARTY_LICENSES: List<ThirdPartyLicenseItem> = listOf(
        ThirdPartyLicenseItem(
            name = "qm-api-rs (qqmusic-api)",
            version = "0.1.0 (rev 9ee79d074bd17cc7c4b4057027a11b975f66ae9d)",
            license = "GPL-3.0-or-later",
            note = "QQ 音乐接口与 QMC 解密核心依赖（经 :rust-bridge 链接）；已按离线锁复核 226 个解析传递依赖均为宽松或宽松数据许可（MIT / Apache-2.0 / BSD-3-Clause / ISC / Unicode-3.0 / CDLA-Permissive-2.0 等），含 quick-xml 0.41.0 (MIT) 及独立重写参考 QMCDecode (MIT) 声明。",
        ),
        ThirdPartyLicenseItem(
            name = "AndroidX Media3",
            version = "1.5.1",
            license = "Apache-2.0",
            note = "media3-exoplayer、media3-session、media3-datasource、media3-database。",
        ),
        ThirdPartyLicenseItem(
            name = "AndroidX Jetpack Compose",
            version = "BOM 2024.12.01",
            license = "Apache-2.0",
            note = "compose-ui、compose-foundation、compose-material3。",
        ),
        ThirdPartyLicenseItem(
            name = "Kotlin & Kotlinx",
            version = "Kotlin 2.0.21 / Coroutines 1.9.0 / Serialization 1.7.3",
            license = "Apache-2.0",
            note = "kotlin-android、kotlinx-coroutines-android、kotlinx-serialization-json。",
        ),
        ThirdPartyLicenseItem(
            name = "OkHttp",
            version = "4.12.0",
            license = "Apache-2.0",
            note = "com.squareup.okhttp3:okhttp。",
        ),
        ThirdPartyLicenseItem(
            name = "Rust JNI Bridge (jni / zeroize)",
            version = "jni 0.21.1 / zeroize 1.9.2",
            license = "MIT OR Apache-2.0",
            note = "用于 :rust-bridge 原生桥接与敏感缓冲清零。",
        ),
    )

    fun formatVersion(versionName: String, versionCode: Int): String {
        val cleanName = versionName.trim().ifEmpty { "0.0.0" }
        return "$cleanName ($versionCode)"
    }
}
