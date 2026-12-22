package my.elyms.music.ui.settings

import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AccountSnapshot

/**
 * 内存版 [AccountPort] 替身，供设置页预览与 JVM 单测使用。
 */
class FakeAccountPort(
    initialSnapshot: AccountSnapshot? = null,
) : AccountPort {

    private val lock = Any()
    private var snapshot: AccountSnapshot? = initialSnapshot
    private val logoutScopesLog = mutableListOf<AccountScope>()
    private var currentCalls: Int = 0

    @Volatile
    var currentError: Throwable? = null

    @Volatile
    var logoutError: Throwable? = null

    @Volatile
    var clearSnapshotOnLogout: Boolean = true

    val recordedLogoutScopes: List<AccountScope>
        get() = synchronized(lock) { logoutScopesLog.toList() }

    val currentCallCount: Int
        get() = synchronized(lock) { currentCalls }

    fun setCurrentSnapshot(newSnapshot: AccountSnapshot?) {
        synchronized(lock) {
            snapshot = newSnapshot
        }
    }

    override suspend fun current(): AccountSnapshot? {
        synchronized(lock) {
            currentCalls++
        }
        currentError?.let { throw it }
        return synchronized(lock) { snapshot }
    }

    override suspend fun logout(expected: AccountScope) {
        synchronized(lock) {
            logoutScopesLog += expected
        }
        logoutError?.let { throw it }
        if (clearSnapshotOnLogout) {
            synchronized(lock) {
                if (snapshot?.scope == expected) {
                    snapshot = null
                }
            }
        }
    }
}
