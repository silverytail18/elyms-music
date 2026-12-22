package my.elyms.music.ui.settings

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CacheClearResult
import my.elyms.music.domain.SettingsPort

/**
 * 内存版 [SettingsPort] 替身，供 UI 预览与 JVM 单测使用。
 *
 * 行为语义对齐 `docs/t19-settings-contract.md`：
 * - 缓存上限按 [AccountScope] 隔离，缺失时返回 [SettingsPort.DEFAULT_BYTES]（2 GiB）；
 * - 写入越界（非 1..MAX_BYTES）抛出 [IllegalArgumentException]；
 * - 可注入返回 false、异常及 [CacheClearResult] 三种结果以覆盖全部错误与占用分支。
 */
class FakeSettingsPort(
    initialLimits: Map<AccountScope, Long> = emptyMap(),
) : SettingsPort {

    private val lock = Any()
    private val limitsByScope = initialLimits.toMutableMap()
    private val setLimitLog = mutableListOf<Pair<AccountScope, Long>>()
    private val clearCacheLog = mutableListOf<AccountScope>()

    @Volatile
    var readError: Throwable? = null

    @Volatile
    var setLimitShouldSucceed: Boolean = true

    @Volatile
    var setLimitError: Throwable? = null

    @Volatile
    var clearResult: CacheClearResult = CacheClearResult.CLEARED

    @Volatile
    var clearError: Throwable? = null

    val recordedSetLimits: List<Pair<AccountScope, Long>>
        get() = synchronized(lock) { setLimitLog.toList() }

    val recordedClearScopes: List<AccountScope>
        get() = synchronized(lock) { clearCacheLog.toList() }

    fun setStoredLimit(scope: AccountScope, bytes: Long) {
        synchronized(lock) {
            limitsByScope[scope] = bytes
        }
    }

    override fun cacheLimitBytes(scope: AccountScope): Long {
        readError?.let { throw it }
        return synchronized(lock) {
            limitsByScope[scope] ?: SettingsPort.DEFAULT_BYTES
        }
    }

    override fun setCacheLimitBytes(scope: AccountScope, bytes: Long): Boolean {
        if (bytes !in 1L..SettingsPort.MAX_BYTES) {
            throw IllegalArgumentException("缓存上限超出合法范围：$bytes")
        }
        synchronized(lock) {
            setLimitLog += scope to bytes
        }
        setLimitError?.let { throw it }
        if (!setLimitShouldSucceed) {
            return false
        }
        synchronized(lock) {
            limitsByScope[scope] = bytes
        }
        return true
    }

    override fun clearMediaCache(scope: AccountScope): CacheClearResult {
        synchronized(lock) {
            clearCacheLog += scope
        }
        clearError?.let { throw it }
        return clearResult
    }
}
