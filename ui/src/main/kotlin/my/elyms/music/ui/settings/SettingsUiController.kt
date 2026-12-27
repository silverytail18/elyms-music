package my.elyms.music.ui.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AccountSnapshot
import my.elyms.music.domain.CacheClearResult
import my.elyms.music.domain.SettingsPort

/**
 * 设置/关于页纯 Kotlin 状态控制器（对齐 `docs/t19-settings-contract.md`）：
 *
 * - [SettingsPort] 为阻塞 API，所有读写与清理操作统一在 [ioDispatcher] 执行；
 * - 每次异步调用返回后均核对 [AccountScope] 与内部代次 [lifecycleEpoch]，过期结果一律丢弃；
 * - 缓存上限仅在 [SettingsPort.setCacheLimitBytes] 返回 true 时更新展示，false 或异常进入错误提示；
 * - 清理媒体缓存分别映射 CLEARED / BUSY / FAILED，BUSY 明确呈现占用提示而非失败；
 * - 退出登录严格执行 P5 二次确认：未确认不调用 [AccountPort.logout]，确认时捕获当时的
 *   [AccountSnapshot.scope] 调用 `logout(expected)`，随后重读 `current()` 刷新呈现。
 */
class SettingsUiController(
    private val settingsPort: SettingsPort,
    private val accountPort: AccountPort,
    initialScope: AccountScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {

    private val stateLock = Any()
    private var lifecycleEpoch: Long = 0L
    private var limitRequestSeq: Long = 0L

    private val _state = MutableStateFlow(SettingsUiState(activeScope = initialScope))
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    /**
     * 加载当前代次的缓存上限与账号快照，驱动 Loading -> Ready / Error 三态转换。
     */
    suspend fun load() {
        val targetScope: AccountScope
        val epoch: Long
        synchronized(stateLock) {
            targetScope = _state.value.activeScope
            epoch = ++lifecycleEpoch
            _state.value = SettingsUiState(
                activeScope = targetScope,
                content = SettingsContentState.Loading(targetScope),
            )
        }

        val loaded = try {
            withContext(ioDispatcher) {
                val limitBytes = settingsPort.cacheLimitBytes(targetScope)
                val accountSnapshot = accountPort.current()
                Pair(limitBytes, accountSnapshot)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            synchronized(stateLock) {
                if (lifecycleEpoch == epoch && _state.value.activeScope == targetScope) {
                    _state.value = SettingsUiState(
                        activeScope = targetScope,
                        content = SettingsContentState.Error(
                            scope = targetScope,
                            message = SAFE_LOAD_ERROR_MESSAGE,
                        ),
                    )
                }
            }
            return
        }

        synchronized(stateLock) {
            if (lifecycleEpoch != epoch || _state.value.activeScope != targetScope) {
                return
            }
            val (limitBytes, accountSnapshot) = loaded
            val accountUi = mapAccountSnapshot(accountSnapshot)
            val expiredNotice = if (accountUi is AccountUiState.LoggedOut) {
                accountPort.sessionExpiredNotice()
            } else {
                null
            }
            _state.value = SettingsUiState(
                activeScope = targetScope,
                content = SettingsContentState.Ready(
                    scope = targetScope,
                    cache = CacheUiState(limitBytes = limitBytes),
                    account = accountUi,
                    accountErrorMessage = expiredNotice,
                ),
            )
        }
    }

    /**
     * 立即切到新代次并递增代次计数，使旧代在途请求返回后全部被丢弃。
     * 调用方随后应调用 [load] 加载新代数据。
     */
    fun onScopeChanged(newScope: AccountScope) {
        synchronized(stateLock) {
            if (_state.value.activeScope == newScope) return
            lifecycleEpoch++
            limitRequestSeq++
            _state.value = SettingsUiState(activeScope = newScope)
        }
    }

    override fun close() {
        synchronized(stateLock) {
            lifecycleEpoch++
            limitRequestSeq++
        }
    }

    /**
     * 选择 1/2/3/4 GiB 缓存上限档位并立即调用 [SettingsPort.setCacheLimitBytes]。
     * 仅返回 true 时更新展示；返回 false 或抛出异常时保留旧展示并呈现错误提示。
     */
    suspend fun selectCacheLimitGiB(gib: Int): Boolean {
        val targetBytes = try {
            cacheLimitBytesForGiB(gib)
        } catch (_: IllegalArgumentException) {
            synchronized(stateLock) {
                val ready = _state.value.ready ?: return false
                _state.value = _state.value.copy(
                    content = ready.copy(
                        cache = ready.cache.copy(limitErrorMessage = SAFE_SET_LIMIT_ERROR_MESSAGE),
                    ),
                )
            }
            return false
        }

        val targetScope: AccountScope
        val epoch: Long
        val seq: Long
        synchronized(stateLock) {
            val ready = _state.value.ready ?: return false
            if (ready.cache.isUpdatingLimit) return false
            targetScope = _state.value.activeScope
            epoch = lifecycleEpoch
            seq = ++limitRequestSeq
            _state.value = _state.value.copy(
                content = ready.copy(
                    cache = ready.cache.copy(
                        isUpdatingLimit = true,
                        limitErrorMessage = null,
                    ),
                ),
            )
        }

        val saved = try {
            withContext(ioDispatcher) {
                settingsPort.setCacheLimitBytes(targetScope, targetBytes)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }

        synchronized(stateLock) {
            if (lifecycleEpoch != epoch ||
                _state.value.activeScope != targetScope ||
                limitRequestSeq != seq
            ) {
                return false
            }
            val ready = _state.value.ready ?: return false
            val nextCache = if (saved) {
                ready.cache.copy(
                    limitBytes = targetBytes,
                    limitLabel = formatCacheLimitGiB(targetBytes),
                    selectedOptionGiB = resolveCacheLimitOptionGiB(targetBytes),
                    isUpdatingLimit = false,
                    limitErrorMessage = null,
                )
            } else {
                ready.cache.copy(
                    isUpdatingLimit = false,
                    limitErrorMessage = SAFE_SET_LIMIT_ERROR_MESSAGE,
                )
            }
            _state.value = _state.value.copy(content = ready.copy(cache = nextCache))
        }
        return saved
    }

    /**
     * 调用 [SettingsPort.clearMediaCache] 并按三结果分别呈现 CLEARED / BUSY / FAILED。
     */
    suspend fun clearMediaCache(): CacheClearResult? {
        val targetScope: AccountScope
        val epoch: Long
        synchronized(stateLock) {
            val ready = _state.value.ready ?: return null
            if (ready.cache.isClearingCache) return null
            targetScope = _state.value.activeScope
            epoch = lifecycleEpoch
            _state.value = _state.value.copy(
                content = ready.copy(
                    cache = ready.cache.copy(
                        isClearingCache = true,
                        clearNotice = null,
                    ),
                ),
            )
        }

        val result = try {
            withContext(ioDispatcher) {
                settingsPort.clearMediaCache(targetScope)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            CacheClearResult.FAILED
        }

        val notice = when (result) {
            CacheClearResult.CLEARED -> CacheClearNotice.Cleared()
            CacheClearResult.BUSY -> CacheClearNotice.Busy()
            CacheClearResult.FAILED -> CacheClearNotice.Failed()
        }

        synchronized(stateLock) {
            if (lifecycleEpoch != epoch || _state.value.activeScope != targetScope) {
                return null
            }
            val ready = _state.value.ready ?: return null
            _state.value = _state.value.copy(
                content = ready.copy(
                    cache = ready.cache.copy(
                        isClearingCache = false,
                        clearNotice = notice,
                    ),
                ),
            )
        }
        return result
    }

    /**
     * 打开 P5 退出确认框，仅登录态可触发，不调用 [AccountPort.logout]。
     */
    fun requestLogout(): Boolean = synchronized(stateLock) {
        val ready = _state.value.ready ?: return@synchronized false
        if (ready.account !is AccountUiState.LoggedIn ||
            ready.logoutConfirmState != LogoutConfirmState.Hidden
        ) {
            return@synchronized false
        }
        _state.value = _state.value.copy(
            content = ready.copy(
                logoutConfirmState = LogoutConfirmState.AwaitingConfirmation,
                accountErrorMessage = null,
            ),
        )
        true
    }

    /**
     * 取消 P5 退出确认框，不调用 [AccountPort.logout]。
     */
    fun cancelLogout() {
        synchronized(stateLock) {
            val ready = _state.value.ready ?: return
            if (ready.logoutConfirmState == LogoutConfirmState.AwaitingConfirmation) {
                _state.value = _state.value.copy(
                    content = ready.copy(logoutConfirmState = LogoutConfirmState.Hidden),
                )
            }
        }
    }

    /**
     * 在确认框已打开时捕获当前 [AccountSnapshot.scope] 调用 [AccountPort.logout]，
     * 完成后重读 [AccountPort.current] 刷新账号区呈现。未先确认时直接返回 false。
     */
    suspend fun confirmLogout(): Boolean {
        val targetScope: AccountScope
        val epoch: Long
        val expectedAccountScope: AccountScope
        synchronized(stateLock) {
            val ready = _state.value.ready ?: return false
            val loggedIn = ready.account as? AccountUiState.LoggedIn ?: return false
            if (ready.logoutConfirmState != LogoutConfirmState.AwaitingConfirmation) {
                return false
            }
            targetScope = _state.value.activeScope
            epoch = lifecycleEpoch
            expectedAccountScope = loggedIn.snapshot.scope
            _state.value = _state.value.copy(
                content = ready.copy(
                    logoutConfirmState = LogoutConfirmState.LoggingOut,
                    accountErrorMessage = null,
                ),
            )
        }

        var logoutSucceeded = true
        try {
            withContext(ioDispatcher) {
                accountPort.logout(expectedAccountScope)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            logoutSucceeded = false
        }

        var refreshFailed = false
        val refreshedAccount: AccountUiState? = try {
            withContext(ioDispatcher) {
                mapAccountSnapshot(accountPort.current())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            refreshFailed = true
            null
        }

        synchronized(stateLock) {
            if (lifecycleEpoch != epoch || _state.value.activeScope != targetScope) {
                return false
            }
            if (refreshFailed || refreshedAccount == null) {
                _state.value = SettingsUiState(
                    activeScope = targetScope,
                    content = SettingsContentState.Error(
                        scope = targetScope,
                        message = SAFE_LOGOUT_REFRESH_ERROR_MESSAGE,
                    ),
                )
                return false
            }
            val ready = _state.value.ready ?: return false
            _state.value = _state.value.copy(
                content = ready.copy(
                    account = refreshedAccount,
                    logoutConfirmState = LogoutConfirmState.Hidden,
                    accountErrorMessage = if (logoutSucceeded) null else SAFE_LOGOUT_ERROR_MESSAGE,
                ),
            )
        }
        return logoutSucceeded
    }

    fun dismissCacheLimitError() {
        synchronized(stateLock) {
            val ready = _state.value.ready ?: return
            _state.value = _state.value.copy(
                content = ready.copy(cache = ready.cache.copy(limitErrorMessage = null)),
            )
        }
    }

    fun dismissCacheClearNotice() {
        synchronized(stateLock) {
            val ready = _state.value.ready ?: return
            _state.value = _state.value.copy(
                content = ready.copy(cache = ready.cache.copy(clearNotice = null)),
            )
        }
    }

    fun dismissAccountError() {
        synchronized(stateLock) {
            val ready = _state.value.ready ?: return
            _state.value = _state.value.copy(
                content = ready.copy(accountErrorMessage = null),
            )
        }
    }

    companion object {
        const val SAFE_LOAD_ERROR_MESSAGE = "设置加载失败，请稍后重试"
        const val SAFE_SET_LIMIT_ERROR_MESSAGE = "缓存上限保存失败，请稍后重试"
        const val SAFE_LOGOUT_ERROR_MESSAGE = "退出登录失败，请稍后重试"
        const val SAFE_LOGOUT_REFRESH_ERROR_MESSAGE = "账号状态刷新失败，请稍后重试"
    }
}
