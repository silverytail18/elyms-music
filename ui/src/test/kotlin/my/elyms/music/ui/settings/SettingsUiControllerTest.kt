@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.ui.settings

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AccountSnapshot
import my.elyms.music.domain.CacheClearResult
import my.elyms.music.domain.SettingsPort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiControllerTest {

    private val guestScope = AccountScope("guest", 0L)
    private val scopeA1 = AccountScope("account-a", 1L)
    private val scopeA2 = AccountScope("account-a", 2L)

    /**
     * 手动 FIFO IO 调度器，用于在 [runTest] 中精确注入跨代次与乱序竞态。
     */
    private class ManualIoDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        val pendingTaskCount: Int
            get() = queue.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runNext() {
            check(queue.isNotEmpty()) { "预期存在待执行的 IO 任务，但队列为空" }
            queue.removeFirst().run()
        }
    }

    @Test fun expiredNoticeRemainsVisibleAcrossSettingsReloads() = runTest {
        val port = object : AccountPort by FakeAccountPort(initialSnapshot = null) {
            override fun sessionExpiredNotice() = "登录已过期，请重新登录"
        }
        val controller = SettingsUiController(
            settingsPort = FakeSettingsPort(), accountPort = port, initialScope = guestScope,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        repeat(2) {
            controller.load()
            val ready = controller.state.value.content as SettingsContentState.Ready
            assertEquals(AccountUiState.LoggedOut, ready.account)
            assertEquals("登录已过期，请重新登录", ready.accountErrorMessage)
        }
        controller.close()
    }

    @Test
    fun defaultPresentationLoadsDefault2GiBAndGuestRemainsLoggedOut() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsPort = FakeSettingsPort()
        val accountPort = FakeAccountPort(initialSnapshot = null)
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = guestScope,
            ioDispatcher = dispatcher,
        )

        assertTrue(controller.state.value.content is SettingsContentState.Loading)
        assertFalse(controller.state.value.canLogout)

        controller.load()

        val ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(guestScope, ready.scope)
        assertEquals(SettingsPort.DEFAULT_BYTES, ready.cache.limitBytes)
        assertEquals("2 GiB", ready.cache.limitLabel)
        assertEquals(2, ready.cache.selectedOptionGiB)
        assertNull(ready.cache.clearNotice)
        assertNull(ready.cache.limitErrorMessage)

        // 访客作用域不代表已登录，AccountPort.current() == null 一律映射为 LoggedOut。
        assertEquals(AccountUiState.LoggedOut, ready.account)
        assertFalse(controller.state.value.canLogout)
        assertFalse(controller.requestLogout())
        assertFalse(controller.state.value.isLogoutDialogVisible)
        assertTrue(accountPort.recordedLogoutScopes.isEmpty())

        controller.close()
    }

    @Test
    fun nonNullGuestSnapshotMapsToLoggedOutAndBlocksLogout() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestSnapshot = AccountSnapshot(scope = guestScope, nickname = "访客")

        // 1. 访客页面收到非空访客快照：一律未登录、不可请求退出、logout 零调用。
        val guestPageAccountPort = FakeAccountPort(initialSnapshot = guestSnapshot)
        val guestPageController = SettingsUiController(
            settingsPort = FakeSettingsPort(),
            accountPort = guestPageAccountPort,
            initialScope = guestScope,
            ioDispatcher = dispatcher,
        )
        guestPageController.load()

        val guestPageReady = guestPageController.state.value.content as SettingsContentState.Ready
        assertEquals(AccountUiState.LoggedOut, guestPageReady.account)
        assertFalse(guestPageController.state.value.canLogout)
        assertFalse(guestPageController.requestLogout())
        assertFalse(guestPageController.state.value.isLogoutDialogVisible)
        assertFalse(guestPageController.confirmLogout())
        assertTrue(guestPageAccountPort.recordedLogoutScopes.isEmpty())
        guestPageController.close()

        // 2. 非访客页面收到非空访客快照：判断针对快照本身，同样映射为未登录且禁止退出。
        val scopedPageAccountPort = FakeAccountPort(initialSnapshot = guestSnapshot)
        val scopedPageController = SettingsUiController(
            settingsPort = FakeSettingsPort(),
            accountPort = scopedPageAccountPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
        )
        scopedPageController.load()

        val scopedPageReady = scopedPageController.state.value.content as SettingsContentState.Ready
        assertEquals(AccountUiState.LoggedOut, scopedPageReady.account)
        assertFalse(scopedPageController.state.value.canLogout)
        assertFalse(scopedPageController.requestLogout())
        assertFalse(scopedPageController.confirmLogout())
        assertTrue(scopedPageAccountPort.recordedLogoutScopes.isEmpty())
        scopedPageController.close()
    }

    @Test
    fun loadFailureTransitionsToErrorWithSafeCopyAndRetryRecovers() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsPort = FakeSettingsPort().apply {
            readError = IllegalStateException("musickey=secret_123 path=/data/user/0/settings")
        }
        val accountPort = FakeAccountPort()
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
        )

        controller.load()
        val error = controller.state.value.content as SettingsContentState.Error
        assertEquals(scopeA1, error.scope)
        assertEquals(SettingsUiController.SAFE_LOAD_ERROR_MESSAGE, error.message)
        assertFalse(error.message.contains("musickey"))
        assertFalse(error.message.contains("/data/user/0"))

        settingsPort.readError = null
        settingsPort.setStoredLimit(scopeA1, 3L * BYTES_PER_GIB)
        controller.load()
        val ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(3L * BYTES_PER_GIB, ready.cache.limitBytes)
        assertEquals("3 GiB", ready.cache.limitLabel)
        assertEquals(3, ready.cache.selectedOptionGiB)

        controller.close()
    }

    @Test
    fun selectCacheLimitSuccessFalseAndExceptionThreePaths() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsPort = FakeSettingsPort()
        val accountPort = FakeAccountPort()
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
        )
        controller.load()

        // 1. 成功路径：返回 true 才更新显示
        assertTrue(controller.selectCacheLimitGiB(4))
        var ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(4L * BYTES_PER_GIB, ready.cache.limitBytes)
        assertEquals("4 GiB", ready.cache.limitLabel)
        assertEquals(4, ready.cache.selectedOptionGiB)
        assertNull(ready.cache.limitErrorMessage)
        assertEquals(listOf(scopeA1 to 4L * BYTES_PER_GIB), settingsPort.recordedSetLimits)

        // 2. 失败路径：返回 false 保留原值并呈现错误提示（不静默）
        settingsPort.setLimitShouldSucceed = false
        assertFalse(controller.selectCacheLimitGiB(1))
        ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(4L * BYTES_PER_GIB, ready.cache.limitBytes)
        assertEquals("4 GiB", ready.cache.limitLabel)
        assertEquals(4, ready.cache.selectedOptionGiB)
        assertEquals(
            SettingsUiController.SAFE_SET_LIMIT_ERROR_MESSAGE,
            ready.cache.limitErrorMessage,
        )

        controller.dismissCacheLimitError()
        assertNull((controller.state.value.content as SettingsContentState.Ready).cache.limitErrorMessage)

        // 3. 异常路径：抛出异常保留原值并呈现安全错误文案（不透出异常细节）
        settingsPort.setLimitShouldSucceed = true
        settingsPort.setLimitError = RuntimeException("disk_err token=xyz /private/settings.bin")
        assertFalse(controller.selectCacheLimitGiB(3))
        ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(4L * BYTES_PER_GIB, ready.cache.limitBytes)
        assertEquals("4 GiB", ready.cache.limitLabel)
        val msg = ready.cache.limitErrorMessage!!
        assertEquals(SettingsUiController.SAFE_SET_LIMIT_ERROR_MESSAGE, msg)
        assertFalse(msg.contains("token=xyz"))
        assertFalse(msg.contains("/private/settings.bin"))

        // 4. 非法档位（非 1..4 GiB）直接拒绝，不调用端口
        settingsPort.setLimitError = null
        val beforeCalls = settingsPort.recordedSetLimits.size
        assertFalse(controller.selectCacheLimitGiB(5))
        assertEquals(beforeCalls, settingsPort.recordedSetLimits.size)

        controller.close()
    }

    @Test
    fun clearMediaCacheMapsClearedBusyFailedAndExceptionDistinctly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsPort = FakeSettingsPort()
        val accountPort = FakeAccountPort()
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
        )
        controller.load()

        // 1. CLEARED -> 已清空
        settingsPort.clearResult = CacheClearResult.CLEARED
        assertEquals(CacheClearResult.CLEARED, controller.clearMediaCache())
        var notice = (controller.state.value.content as SettingsContentState.Ready).cache.clearNotice
        assertTrue(notice is CacheClearNotice.Cleared)
        assertEquals(CacheClearNotice.DEFAULT_CLEARED_MESSAGE, notice?.message)
        assertEquals(
            SettingsPort.DEFAULT_BYTES,
            (controller.state.value.content as SettingsContentState.Ready).cache.limitBytes,
        )

        // 2. BUSY -> 占用提示（非失败态，提示停止播放并等待服务结束后重试）
        settingsPort.clearResult = CacheClearResult.BUSY
        assertEquals(CacheClearResult.BUSY, controller.clearMediaCache())
        notice = (controller.state.value.content as SettingsContentState.Ready).cache.clearNotice
        assertTrue(notice is CacheClearNotice.Busy)
        assertFalse(notice is CacheClearNotice.Failed)
        assertEquals(CacheClearNotice.DEFAULT_BUSY_MESSAGE, notice?.message)
        assertFalse(notice!!.message.contains("失败"))

        // 3. FAILED -> 清理未完成（可能已部分清理）提示重试
        settingsPort.clearResult = CacheClearResult.FAILED
        assertEquals(CacheClearResult.FAILED, controller.clearMediaCache())
        notice = (controller.state.value.content as SettingsContentState.Ready).cache.clearNotice
        assertTrue(notice is CacheClearNotice.Failed)
        assertEquals(CacheClearNotice.DEFAULT_FAILED_MESSAGE, notice?.message)

        // 4. 异常 -> 映射为 FAILED 与安全文案
        settingsPort.clearError = IllegalStateException("cache_key=secret_key_999")
        assertEquals(CacheClearResult.FAILED, controller.clearMediaCache())
        notice = (controller.state.value.content as SettingsContentState.Ready).cache.clearNotice
        assertTrue(notice is CacheClearNotice.Failed)
        assertEquals(CacheClearNotice.DEFAULT_FAILED_MESSAGE, notice?.message)
        assertFalse(notice!!.message.contains("secret_key_999"))

        controller.dismissCacheClearNotice()
        assertNull((controller.state.value.content as SettingsContentState.Ready).cache.clearNotice)
        assertEquals(listOf(scopeA1, scopeA1, scopeA1, scopeA1), settingsPort.recordedClearScopes)

        controller.close()
    }

    @Test
    fun logoutFlowRequiresP5ConfirmationUsesCapturedScopeAndRefreshesCurrent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsPort = FakeSettingsPort()
        // 故意令 AccountSnapshot.scope 与页面 scope 区分，验证确认时捕获的是 AccountSnapshot.scope。
        val loggedInScope = AccountScope("real-user-123", 7L)
        val snapshot = AccountSnapshot(scope = loggedInScope, nickname = "银拾测试号")
        val accountPort = FakeAccountPort(initialSnapshot = snapshot)
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
        )
        controller.load()

        val initialReady = controller.state.value.content as SettingsContentState.Ready
        val loggedIn = initialReady.account as AccountUiState.LoggedIn
        assertEquals("银拾测试号", loggedIn.displayNickname)
        assertTrue(controller.state.value.canLogout)
        assertEquals(1, accountPort.currentCallCount)

        // 未打开确认框直接调用 confirmLogout，严禁触发 AccountPort.logout。
        assertFalse(controller.confirmLogout())
        assertTrue(accountPort.recordedLogoutScopes.isEmpty())

        // 点击退出先弹 P5 确认框，此时不调用 logout。
        assertTrue(controller.requestLogout())
        assertTrue(controller.state.value.isLogoutDialogVisible)
        assertFalse(controller.state.value.canLogout)
        assertTrue(accountPort.recordedLogoutScopes.isEmpty())

        // 取消确认框后保持登录态，不调用 logout。
        controller.cancelLogout()
        assertFalse(controller.state.value.isLogoutDialogVisible)
        assertTrue(controller.state.value.canLogout)
        assertTrue(accountPort.recordedLogoutScopes.isEmpty())

        // 再次请求并确认退出：捕获当时的 AccountSnapshot.scope 调用 logout(expected)，完成后重读 current()。
        assertTrue(controller.requestLogout())
        assertTrue(controller.confirmLogout())
        assertEquals(listOf(loggedInScope), accountPort.recordedLogoutScopes)
        assertEquals(2, accountPort.currentCallCount)

        val afterReady = controller.state.value.content as SettingsContentState.Ready
        assertEquals(AccountUiState.LoggedOut, afterReady.account)
        assertFalse(controller.state.value.isLogoutDialogVisible)
        assertFalse(controller.state.value.canLogout)
        assertNull(afterReady.accountErrorMessage)

        controller.close()
    }

    @Test
    fun logoutExceptionShowsSafeCopyAndRefreshesCurrent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsPort = FakeSettingsPort()
        val snapshot = AccountSnapshot(scope = scopeA1, nickname = "测试用户")
        val accountPort = FakeAccountPort(initialSnapshot = snapshot).apply {
            logoutError = IllegalStateException("cookie=secret_cookie_value")
        }
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
        )
        controller.load()

        assertTrue(controller.requestLogout())
        assertFalse(controller.confirmLogout())

        val ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(AccountUiState.LoggedIn(snapshot), ready.account)
        assertFalse(controller.state.value.isLogoutDialogVisible)
        assertEquals(SettingsUiController.SAFE_LOGOUT_ERROR_MESSAGE, ready.accountErrorMessage)
        assertFalse(ready.accountErrorMessage!!.contains("secret_cookie_value"))
        assertEquals(2, accountPort.currentCallCount)

        controller.dismissAccountError()
        assertNull((controller.state.value.content as SettingsContentState.Ready).accountErrorMessage)

        controller.close()
    }

    @Test
    fun logoutRefreshFailureEntersRetryableErrorStateAndRetryRecoversWithoutSecondLogout() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsPort = FakeSettingsPort()
        val loggedInScope = AccountScope("real-user-456", 3L)
        val snapshot = AccountSnapshot(scope = loggedInScope, nickname = "旧实名昵称")
        val accountPort = FakeAccountPort(initialSnapshot = snapshot)
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = dispatcher,
        )
        controller.load()

        val initialReady = controller.state.value.content as SettingsContentState.Ready
        assertEquals("旧实名昵称", (initialReady.account as AccountUiState.LoggedIn).displayNickname)
        assertTrue(controller.requestLogout())
        assertTrue(controller.state.value.isLogoutDialogVisible)

        // 确认退出前令 current() 抛错：logout 正常执行并清空替身快照，但随后的重读失败。
        accountPort.currentError = IllegalStateException("musickey=secret_refresh_err")
        assertFalse(controller.confirmLogout())

        // 必须进入可重试的加载错误态：隐藏旧昵称、禁止再次退出、文案脱敏。
        val error = controller.state.value.content as SettingsContentState.Error
        assertEquals(scopeA1, error.scope)
        assertEquals(SettingsUiController.SAFE_LOGOUT_REFRESH_ERROR_MESSAGE, error.message)
        assertFalse(error.message.contains("secret_refresh_err"))
        assertNull(controller.state.value.ready)
        assertFalse(controller.state.value.canLogout)
        assertFalse(controller.state.value.isLogoutDialogVisible)
        assertFalse(controller.state.value.isLoggingOut)
        assertFalse(controller.requestLogout())
        assertFalse(controller.confirmLogout())
        assertEquals(listOf(loggedInScope), accountPort.recordedLogoutScopes)

        // 恢复重读后点击重试（load）：仅重读状态，不重复调用 logout，最终落为未登录。
        accountPort.currentError = null
        controller.load()

        val recoveredReady = controller.state.value.content as SettingsContentState.Ready
        assertEquals(AccountUiState.LoggedOut, recoveredReady.account)
        assertFalse(controller.state.value.canLogout)
        assertFalse(controller.state.value.isLogoutDialogVisible)
        assertNull(recoveredReady.accountErrorMessage)
        assertEquals(listOf(loggedInScope), accountPort.recordedLogoutScopes)

        controller.close()
    }

    @Test
    fun staleGenerationLoadResultIsDiscardedOnScopeChange() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val settingsPort = FakeSettingsPort(
            initialLimits = mapOf(
                scopeA1 to 1L * BYTES_PER_GIB,
                scopeA2 to 4L * BYTES_PER_GIB,
            ),
        )
        val accountPort = FakeAccountPort(
            initialSnapshot = AccountSnapshot(scopeA1, "一代账号"),
        )
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
        )

        val loadGen1 = launch { controller.load() }
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)

        // 一代请求尚在 IO 队列中时切到二代，并发起二代加载。
        accountPort.setCurrentSnapshot(AccountSnapshot(scopeA2, "二代账号"))
        controller.onScopeChanged(scopeA2)
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertTrue(controller.state.value.content is SettingsContentState.Loading)

        val loadGen2 = launch { controller.load() }
        runCurrent()
        assertEquals(2, ioDispatcher.pendingTaskCount)

        // 先放行一代 IO 任务，结果必须被丢弃，页面仍处于二代 Loading。
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(loadGen1.isCompleted)
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertTrue(controller.state.value.content is SettingsContentState.Loading)

        // 再放行二代 IO 任务，页面落为二代 4 GiB 与二代账号。
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(loadGen2.isCompleted)
        val ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(scopeA2, ready.scope)
        assertEquals(4L * BYTES_PER_GIB, ready.cache.limitBytes)
        assertEquals("二代账号", (ready.account as AccountUiState.LoggedIn).displayNickname)

        controller.close()
    }

    @Test
    fun staleGenerationSetLimitAndClearCacheResultsAreDiscardedOnScopeChange() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val settingsPort = FakeSettingsPort(
            initialLimits = mapOf(
                scopeA1 to 2L * BYTES_PER_GIB,
                scopeA2 to 3L * BYTES_PER_GIB,
            ),
        ).apply {
            clearResult = CacheClearResult.BUSY
        }
        val accountPort = FakeAccountPort()
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
        )

        val initLoad = launch { controller.load() }
        runCurrent()
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(initLoad.isCompleted)

        var setLimitReturn: Boolean? = null
        var clearReturn: CacheClearResult? = null
        val setLimitJob = launch { setLimitReturn = controller.selectCacheLimitGiB(4) }
        val clearJob = launch { clearReturn = controller.clearMediaCache() }
        runCurrent()
        assertEquals(2, ioDispatcher.pendingTaskCount)

        // 在途期间切代并加载二代。
        controller.onScopeChanged(scopeA2)
        val gen2Load = launch { controller.load() }
        runCurrent()
        assertEquals(3, ioDispatcher.pendingTaskCount)

        // 依次放行旧代 setLimit、旧代 clearCache、新代 load。
        ioDispatcher.runNext()
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(setLimitJob.isCompleted)
        assertTrue(clearJob.isCompleted)
        assertEquals(false, setLimitReturn)
        assertNull(clearReturn)
        assertTrue(controller.state.value.content is SettingsContentState.Loading)

        ioDispatcher.runNext()
        runCurrent()
        assertTrue(gen2Load.isCompleted)
        val ready = controller.state.value.content as SettingsContentState.Ready
        assertEquals(scopeA2, ready.scope)
        assertEquals(3L * BYTES_PER_GIB, ready.cache.limitBytes)
        assertNull(ready.cache.clearNotice)
        assertNull(ready.cache.limitErrorMessage)

        controller.close()
    }

    @Test
    fun staleGenerationLogoutRefreshIsDiscardedOnScopeChange() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val settingsPort = FakeSettingsPort()
        val accountPort = FakeAccountPort(
            initialSnapshot = AccountSnapshot(scopeA1, "一代用户"),
        )
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
        )

        val initLoad = launch { controller.load() }
        runCurrent()
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(initLoad.isCompleted)

        assertTrue(controller.requestLogout())
        var logoutReturn: Boolean? = null
        val logoutJob = launch { logoutReturn = controller.confirmLogout() }
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)

        // logout 在 IO 队列中尚未返回时切代到二代（并模拟二代已登录新账号）。
        controller.onScopeChanged(scopeA2)
        accountPort.setCurrentSnapshot(AccountSnapshot(scopeA2, "二代新用户"))

        // 放行旧代 logout 与旧代随后的 current() 重读。
        ioDispatcher.runNext()
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        ioDispatcher.runNext()
        runCurrent()

        assertTrue(logoutJob.isCompleted)
        assertEquals(false, logoutReturn)
        // 旧代退出收尾不得覆盖二代状态（二代仍待 load，保持 Loading）。
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertTrue(controller.state.value.content is SettingsContentState.Loading)

        controller.close()
    }

    @Test
    fun concurrentSetLimitRequestIsRejectedAndStoredValueMatchesUi() = runTest {
        val ioDispatcher = ManualIoDispatcher()
        val settingsPort = FakeSettingsPort()
        val accountPort = FakeAccountPort()
        val controller = SettingsUiController(
            settingsPort = settingsPort,
            accountPort = accountPort,
            initialScope = scopeA1,
            ioDispatcher = ioDispatcher,
        )

        val initLoad = launch { controller.load() }
        runCurrent()
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(initLoad.isCompleted)

        var firstResult: Boolean? = null
        var secondResult: Boolean? = null
        val firstJob = launch { firstResult = controller.selectCacheLimitGiB(1) }
        runCurrent()
        // 首次写入在途期间，控制器直接拒绝并发写入，避免晚完成的写入覆盖落盘值。
        val secondJob = launch { secondResult = controller.selectCacheLimitGiB(4) }
        runCurrent()
        assertTrue(secondJob.isCompleted)
        assertEquals(false, secondResult)
        assertEquals(1, ioDispatcher.pendingTaskCount)

        // 放行首次写入（1 GiB）：页面展示值与 FakeSettingsPort 读回值完全一致。
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(firstJob.isCompleted)
        assertEquals(true, firstResult)
        val midReady = controller.state.value.content as SettingsContentState.Ready
        assertEquals(1L * BYTES_PER_GIB, midReady.cache.limitBytes)
        assertEquals(1, midReady.cache.selectedOptionGiB)
        assertFalse(midReady.cache.isUpdatingLimit)
        assertEquals(midReady.cache.limitBytes, settingsPort.cacheLimitBytes(scopeA1))
        assertEquals(listOf(scopeA1 to 1L * BYTES_PER_GIB), settingsPort.recordedSetLimits)

        // 首次写入结束后再发起新的上限修改（4 GiB），可正常落盘并与页面值一致。
        var thirdResult: Boolean? = null
        val thirdJob = launch { thirdResult = controller.selectCacheLimitGiB(4) }
        runCurrent()
        assertEquals(1, ioDispatcher.pendingTaskCount)
        ioDispatcher.runNext()
        runCurrent()
        assertTrue(thirdJob.isCompleted)
        assertEquals(true, thirdResult)
        val finalReady = controller.state.value.content as SettingsContentState.Ready
        assertEquals(4L * BYTES_PER_GIB, finalReady.cache.limitBytes)
        assertEquals(4, finalReady.cache.selectedOptionGiB)
        assertFalse(finalReady.cache.isUpdatingLimit)
        assertEquals(finalReady.cache.limitBytes, settingsPort.cacheLimitBytes(scopeA1))

        controller.close()
    }
}
