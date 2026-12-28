package my.elyms.music.data.account

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LoginIssue
import my.elyms.music.rustbridge.LoginBridge
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure

/** 凭据确认失效或老会话降级后对 UI/状态呈现的统一脱敏提示文案。 */
val SESSION_EXPIRED_USER_MESSAGE: String = LoginIssue.Expired.message

/** 老会话接管降级或刷新失效的明确原因分类，便于状态断言与诊断。 */
enum class SessionDowngradeReason {
    /** 降级①：loginType=1（微信型、老 StoredSession 缺 unionid）。 */
    WECHAT_UNSUPPORTED,

    /** 降级②：刷新所需关键字段（openid / refresh_token / refresh_key）任一为空。 */
    MISSING_REQUIRED_FIELDS,

    /** 降级③：探活/刷新或业务被动刷新返回凭据过期（-11 / CREDENTIAL_EXPIRED）。 */
    CREDENTIAL_EXPIRED,
}

/**
 * 账号会话健康与降级状态（挂于 [AccountRuntime.sessionStatus]）。
 * 严格区分「网络/临时失败保留会话」与「凭据过期降级标记失效」。
 */
sealed interface AccountSessionStatus {
    data object Inactive : AccountSessionStatus

    data class Active(val scope: AccountScope) : AccountSessionStatus

    /** 网络类或其他非过期失败：保留原会话等待下次触发重试，绝不静默降级。 */
    data class TransientFailure(
        val scope: AccountScope,
        val error: LoginBridgeError,
        val statusCode: Long? = null,
    ) : AccountSessionStatus

    /** 代次内已确认失效：会话已降级，UI 须如实呈现 [SESSION_EXPIRED_USER_MESSAGE]。 */
    data class Expired(
        val scope: AccountScope,
        val reason: SessionDowngradeReason,
        val message: String = SESSION_EXPIRED_USER_MESSAGE,
    ) : AccountSessionStatus
}

/** 单次刷新触发的结构化返回，便于调用方与测试区分轮换/未到期/过期降级/网络失败。 */
internal sealed interface SessionRefreshResult {
    data class Rotated(val active: Active) : SessionRefreshResult
    data class NotDue(val active: Active) : SessionRefreshResult
    data class ExpiredDowngraded(
        val scope: AccountScope,
        val reason: SessionDowngradeReason,
        val message: String = SESSION_EXPIRED_USER_MESSAGE,
    ) : SessionRefreshResult

    data class TransientFailed(
        val scope: AccountScope,
        val error: LoginBridgeError,
        val statusCode: Long? = null,
    ) : SessionRefreshResult

    data object StaleOrInactive : SessionRefreshResult
}

/** 启动/恢复探活与老会话一次性迁移的结构化返回。 */
internal sealed interface StartupRecoveryResult {
    data object Inactive : StartupRecoveryResult
    data class Alive(val active: Active, val migrated: Boolean) : StartupRecoveryResult
    data class Refreshed(val active: Active, val migrated: Boolean) : StartupRecoveryResult
    data class Downgraded(
        val scope: AccountScope,
        val reason: SessionDowngradeReason,
        val message: String = SESSION_EXPIRED_USER_MESSAGE,
    ) : StartupRecoveryResult

    data class TransientFailed(
        val scope: AccountScope,
        val error: LoginBridgeError,
        val statusCode: Long? = null,
    ) : StartupRecoveryResult
}

/** 老会话一次性接管迁移完成标记存储（不含任何凭据或账号标识）。 */
internal interface MigrationMarkerStore {
    fun isCompleted(): Boolean
    fun markCompleted()
}

internal class MemoryMigrationMarkerStore(initialCompleted: Boolean = false) : MigrationMarkerStore {
    private val completed = AtomicBoolean(initialCompleted)

    override fun isCompleted(): Boolean = completed.get()

    override fun markCompleted() {
        completed.set(true)
    }
}

/**
 * 生产环境迁移一次性标记：位于 vault 目录下的 `rb2-session-migration.done`（与 `vault.bin` 同级）。
 * 仅写入固定 ASCII 标记 `v1\n`，无任何凭据或账号信息；临时文件 fsync 后原子替换。
 */
internal class FileMigrationMarkerStore(directory: File) : MigrationMarkerStore {
    private val folder = directory.toPath().toAbsolutePath()
    private val target = folder.resolve(MARKER_FILE_NAME)
    private val temp = folder.resolve(MARKER_TEMP_NAME)

    @Synchronized
    override fun isCompleted(): Boolean = try {
        Files.isRegularFile(target)
    } catch (_: Exception) {
        false
    }

    @Synchronized
    override fun markCompleted() {
        try {
            Files.createDirectories(folder)
            FileOutputStream(temp.toFile()).use { stream ->
                stream.write(MARKER_CONTENT)
                stream.flush()
                stream.fd.sync()
            }
            Files.move(
                temp,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Exception) {
            try {
                Files.deleteIfExists(temp)
            } catch (_: Exception) {
                // 忽略临时文件清理失败
            }
        }
    }

    private companion object {
        const val MARKER_FILE_NAME = "rb2-session-migration.done"
        const val MARKER_TEMP_NAME = "rb2-session-migration.tmp"
        val MARKER_CONTENT: ByteArray = "v1\n".encodeToByteArray()
    }
}

/**
 * 会话刷新编排与老会话一次性接管协调器。
 *
 * - 全部刷新统一经由 [AccountVault.refresh] 执行，完全沿用其单飞（`flights`/`FutureTask`）、
 *   供应商锁外执行、「落盘成功才推进 revision 轮换」以及新旧会话字节清零语义；
 * - 刷新供应商执行前经 `vault.pointer()` + `vault.withSession(expected)` 重读最新落存，
 *   绝不拿内存旧快照发起刷新；
 * - 严格区分网络/临时失败（保留会话、记录 [AccountSessionStatus.TransientFailure]、待下次重试）
 *   与凭据过期降级（代次内标记失效、呈现 [SESSION_EXPIRED_USER_MESSAGE]）。
 */
internal class SessionRefreshCoordinator(
    private val vaultProvider: () -> AccountVault,
    private val loginBridge: LoginBridge,
    private val migrationMarker: MigrationMarkerStore = MemoryMigrationMarkerStore(),
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
    private val onSessionDegraded: () -> Unit = {},
) {
    private val stateLock = Any()
    private val recoveryLock = Any()

    // 当前运行时内已完成启动探活的代次，避免重复 current() 读取反复打探活接口。
    private var probedGeneration: Long? = null

    // 代次内被标记失效的集合（即使极端 IO 故障下 vault.logout 未落盘，仍阻止将该代当成在线）。
    private val degradedGenerations = HashMap<Long, AccountSessionStatus.Expired>()

    private val _status = MutableStateFlow<AccountSessionStatus>(AccountSessionStatus.Inactive)
    val status: StateFlow<AccountSessionStatus> = _status.asStateFlow()

    private val startupChecked = AtomicBoolean()
    @Volatile private var restoredNotice = false

    fun sessionExpiredNotice(): String? = when (val current = _status.value) {
        is AccountSessionStatus.Expired -> current.message
        AccountSessionStatus.Inactive -> SESSION_EXPIRED_USER_MESSAGE.takeIf { restoredNotice }
        else -> null
    }

    /** 每个进程只在首个主壳就绪后检查。只有失效事件跨进程，临时刷新失败不销毁凭据。 */
    fun consumeStartupNotice(): String? {
        if (!startupChecked.compareAndSet(false, true)) return null
        return try {
            val status = _status.value
            when {
                vaultProvider().consumeExpiryNotice() -> SESSION_EXPIRED_USER_MESSAGE
                status is AccountSessionStatus.TransientFailure &&
                    status.error == LoginBridgeError.CREDENTIAL_REFRESH -> LoginIssue.RefreshFailed.message
                else -> null
            }
        } catch (_: Exception) {
            // 发布失败则旧镜像仍为待提示，下次冷启再读。
            null
        }
    }

    fun isGenerationDegraded(generation: Long): Boolean = synchronized(stateLock) {
        generation in degradedGenerations
    }

    /** 新登录成功提交后，清除既有失效提示并将新代次标记为活跃且已就绪。 */
    fun onNewLoginCommitted(accountKey: String) {
        val active = try {
            vaultProvider().pointer()
        } catch (_: Exception) {
            null
        }
        synchronized(stateLock) {
            if (active != null && active.state == State.ACTIVE && active.accountKey == accountKey) {
                probedGeneration = active.generation
                _status.value = AccountSessionStatus.Active(AccountScope(accountKey, active.generation))
            }
        }
    }

    /** 观察到活跃会话（例如从 current() 正常读出）：若代次已超过历史失效代次，恢复为 Active。 */
    fun onActiveObserved(scope: AccountScope) {
        synchronized(stateLock) {
            if (scope.generation in degradedGenerations) return
            when (val current = _status.value) {
                is AccountSessionStatus.Expired -> {
                    if (scope.generation > current.scope.generation) {
                        _status.value = AccountSessionStatus.Active(scope)
                    }
                }
                is AccountSessionStatus.Inactive -> {
                    _status.value = AccountSessionStatus.Active(scope)
                }
                is AccountSessionStatus.Active -> {
                    if (current.scope != scope) {
                        _status.value = AccountSessionStatus.Active(scope)
                    }
                }
                is AccountSessionStatus.TransientFailure -> {
                    if (current.scope != scope) {
                        _status.value = AccountSessionStatus.Active(scope)
                    }
                }
            }
        }
    }

    /** 用户主动退出登录：清理状态回到 Inactive（非过期降级）。 */
    fun onExplicitLogout(generation: Long) {
        synchronized(stateLock) {
            if (probedGeneration == generation) probedGeneration = null
            restoredNotice = false
            degradedGenerations.remove(generation)
            _status.value = AccountSessionStatus.Inactive
        }
    }

    /**
     * 触发点 1（启动/恢复探活）+ 件三（老会话一次性接管迁移）。
     *
     * - 若一次性迁移标记尚未完成，首次启动对既有 StoredSession 执行接管：
     *   降级①（loginType=1）/ 降级②（关键字段任一为空）直接降级并打标；
     *   否则互转 Credential 经桥 `checkExpired`（过期则 refresh），成功或 `-11` 降级③均打标，
     *   网络/临时失败保留会话且不打标以便下次重试。
     * - 迁移已完成时，每个运行时实例对恢复出来的活动代次执行一次 `checkExpired` 探活：
     *   存活直接用；已过期走一次 refresh；refresh 回 `-11` 才降级；网络失败保留会话。
     */
    fun ensureRecoveredOnStartup(): StartupRecoveryResult = synchronized(recoveryLock) {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            return@synchronized StartupRecoveryResult.Inactive
        }
        val active = try {
            vault.pointer()
        } catch (_: Exception) {
            return@synchronized StartupRecoveryResult.Inactive
        }
        if (active.state != State.ACTIVE) {
            restoredNotice = runCatching { vault.expiryNotice() != null }.getOrDefault(false)
            if (!migrationMarker.isCompleted()) {
                migrationMarker.markCompleted()
            }
            synchronized(stateLock) {
                if (_status.value !is AccountSessionStatus.Expired) {
                    _status.value = AccountSessionStatus.Inactive
                }
            }
            return@synchronized StartupRecoveryResult.Inactive
        }
        val scope = active.toScopeOrNull() ?: return@synchronized StartupRecoveryResult.Inactive

        synchronized(stateLock) {
            degradedGenerations[active.generation]?.let { existing ->
                return@synchronized StartupRecoveryResult.Downgraded(
                    scope = existing.scope,
                    reason = existing.reason,
                    message = existing.message,
                )
            }
        }

        val needsMigration = !migrationMarker.isCompleted()
        if (!needsMigration) {
            val alreadyProbed = synchronized(stateLock) { probedGeneration == active.generation }
            if (alreadyProbed) {
                return@synchronized StartupRecoveryResult.Alive(active, migrated = false)
            }
        }

        // 原生登录桥不可用（如无 .so 的纯 JVM 调试环境或桥加载失败）时，
        // 禁止误判老会话降级清库；保留原会话并记录 UNAVAILABLE 临时状态待后续重试。
        if (!loginBridge.isAvailable) {
            recordTransientFailure(scope, LoginBridgeError.UNAVAILABLE, STATUS_UNAVAILABLE)
            return@synchronized StartupRecoveryResult.TransientFailed(
                scope = scope,
                error = LoginBridgeError.UNAVAILABLE,
                statusCode = STATUS_UNAVAILABLE,
            )
        }

        val stored = readStoredSession(vault, active)
            ?: return@synchronized StartupRecoveryResult.Inactive

        if (needsMigration) {
            // 降级①：loginType=1（微信型、缺 unionid）
            if (stored.session.loginType == WECHAT_LOGIN_TYPE) {
                val expired = downgradeSession(
                    vault = vault,
                    expected = active,
                    reason = SessionDowngradeReason.WECHAT_UNSUPPORTED,
                )
                migrationMarker.markCompleted()
                return@synchronized StartupRecoveryResult.Downgraded(
                    scope = expired.scope,
                    reason = expired.reason,
                    message = expired.message,
                )
            }
            // 降级②：关键字段任一为空（openid / refresh_token / refresh_key）
            if (!SessionCredentialCodec.hasRequiredRefreshFields(stored.session)) {
                val expired = downgradeSession(
                    vault = vault,
                    expected = active,
                    reason = SessionDowngradeReason.MISSING_REQUIRED_FIELDS,
                )
                migrationMarker.markCompleted()
                return@synchronized StartupRecoveryResult.Downgraded(
                    scope = expired.scope,
                    reason = expired.reason,
                    message = expired.message,
                )
            }
        }

        val credJson = SessionCredentialCodec.toCredentialJson(stored.session)
        val isExpired = try {
            loginBridge.checkExpired(credJson)
        } catch (failure: LoginBridgeFailure) {
            if (failure.loginIssue() == LoginIssue.Expired) {
                true
            } else {
                recordTransientFailure(scope, failure.reason, failure.statusCode)
                return@synchronized StartupRecoveryResult.TransientFailed(
                    scope = scope,
                    error = failure.reason,
                    statusCode = failure.statusCode,
                )
            }
        }

        if (!isExpired) {
            synchronized(stateLock) {
                probedGeneration = active.generation
                _status.value = AccountSessionStatus.Active(scope)
            }
            if (needsMigration) migrationMarker.markCompleted()
            return@synchronized StartupRecoveryResult.Alive(active, migrated = needsMigration)
        }

        // checkExpired 报已过期：触发一次 refresh（沿用 AccountVault.refresh 单飞与原子轮换）
        when (val refreshed = runVaultRefresh(vault, active, remainingMs = 0L)) {
            is SessionRefreshResult.Rotated -> {
                synchronized(stateLock) {
                    probedGeneration = refreshed.active.generation
                    _status.value = AccountSessionStatus.Active(scope)
                }
                if (needsMigration) migrationMarker.markCompleted()
                StartupRecoveryResult.Refreshed(refreshed.active, migrated = needsMigration)
            }
            is SessionRefreshResult.ExpiredDowngraded -> {
                if (needsMigration) migrationMarker.markCompleted()
                StartupRecoveryResult.Downgraded(
                    scope = refreshed.scope,
                    reason = refreshed.reason,
                    message = refreshed.message,
                )
            }
            is SessionRefreshResult.TransientFailed -> {
                // 网络/临时失败保留会话且不打标，待下次触发再试
                StartupRecoveryResult.TransientFailed(
                    scope = refreshed.scope,
                    error = refreshed.error,
                    statusCode = refreshed.statusCode,
                )
            }
            is SessionRefreshResult.NotDue -> {
                synchronized(stateLock) {
                    probedGeneration = refreshed.active.generation
                    _status.value = AccountSessionStatus.Active(scope)
                }
                if (needsMigration) migrationMarker.markCompleted()
                StartupRecoveryResult.Alive(refreshed.active, migrated = needsMigration)
            }
            SessionRefreshResult.StaleOrInactive -> StartupRecoveryResult.Inactive
        }
    }

    /**
     * 触发点 2（到期前主动刷新）：
     * 在会话被消费前检查剩余寿命；进入 [AccountVault.refresh] 既有 `< 300_000ms` 窗口时触发刷新。
     */
    fun refreshIfExpiringSoon(scope: AccountScope): SessionRefreshResult {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            return SessionRefreshResult.StaleOrInactive
        }
        val active = try {
            vault.pointer()
        } catch (_: Exception) {
            return SessionRefreshResult.StaleOrInactive
        }
        if (!active.matchesScope(scope)) return SessionRefreshResult.StaleOrInactive
        synchronized(stateLock) {
            degradedGenerations[active.generation]?.let { existing ->
                return SessionRefreshResult.ExpiredDowngraded(
                    scope = existing.scope,
                    reason = existing.reason,
                    message = existing.message,
                )
            }
        }
        val stored = readStoredSession(vault, active) ?: return SessionRefreshResult.StaleOrInactive
        val remainingMs = SessionCredentialCodec.remainingMs(stored.session, nowEpochMs())
            ?: return SessionRefreshResult.NotDue(active)
        if (remainingMs >= PROACTIVE_REFRESH_WINDOW_MS) {
            return SessionRefreshResult.NotDue(active)
        }
        return runVaultRefresh(vault, active, remainingMs)
    }

    /**
     * 触发点 3（业务报错被动刷新）：
     * 业务调用回 `1000 / 104401 / 104400` 时触发一次刷新。
     * 若请求在途期间同代已被并发请求推进到更高 revision，直接复用最新 revision 而不再二次发网。
     */
    fun refreshOnBusinessExpired(scope: AccountScope, failedRevision: Long): SessionRefreshResult {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            return SessionRefreshResult.StaleOrInactive
        }
        val active = try {
            vault.pointer()
        } catch (_: Exception) {
            return SessionRefreshResult.StaleOrInactive
        }
        if (!active.matchesScope(scope)) return SessionRefreshResult.StaleOrInactive
        synchronized(stateLock) {
            degradedGenerations[active.generation]?.let { existing ->
                return SessionRefreshResult.ExpiredDowngraded(
                    scope = existing.scope,
                    reason = existing.reason,
                    message = existing.message,
                )
            }
        }
        if (active.revision > failedRevision) {
            return SessionRefreshResult.Rotated(active)
        }
        return runVaultRefresh(vault, active, remainingMs = 0L)
    }

    /**
     * 统一经由 [AccountVault.refresh] 执行单飞刷新与原子落盘轮换。
     * 供应商内先重读最新落存行（`pointer()` + `withSession(expected)`），再过桥刷新并回写。
     */
    private fun runVaultRefresh(
        vault: AccountVault,
        expected: Active,
        remainingMs: Long,
    ): SessionRefreshResult {
        val scope = expected.toScopeOrNull() ?: return SessionRefreshResult.StaleOrInactive
        val updated = try {
            vault.refresh(expected, remainingMs) {
                renewFromLatestStored(vault, expected)
            }
        } catch (exec: ExecutionException) {
            return classifyRefreshThrowable(vault, expected, scope, exec.cause ?: exec)
        } catch (failure: Throwable) {
            return classifyRefreshThrowable(vault, expected, scope, failure)
        }

        if (updated != null) {
            synchronized(stateLock) {
                probedGeneration = updated.generation
                _status.value = AccountSessionStatus.Active(scope)
            }
            return SessionRefreshResult.Rotated(updated)
        }

        val after = try {
            vault.pointer()
        } catch (_: Exception) {
            return SessionRefreshResult.StaleOrInactive
        }
        return when {
            after.state == State.ACTIVE &&
                after.generation == expected.generation &&
                after.accountKey == expected.accountKey &&
                after.revision > expected.revision -> {
                synchronized(stateLock) {
                    probedGeneration = after.generation
                    _status.value = AccountSessionStatus.Active(scope)
                }
                SessionRefreshResult.Rotated(after)
            }
            after == expected -> SessionRefreshResult.NotDue(after)
            else -> SessionRefreshResult.StaleOrInactive
        }
    }

    /**
     * 刷新供应商（在 [AccountVault.refresh] 的锁外单飞任务中执行）：
     * 始终重读最新落存的 [StoredSession]，绝不使用内存旧快照。
     */
    private fun renewFromLatestStored(vault: AccountVault, expected: Active): ByteArray {
        val latestPointer = vault.pointer()
        if (latestPointer != expected) {
            throw StaleSessionRefreshException()
        }
        val latestStored = readStoredSession(vault, expected)
            ?: throw StaleSessionRefreshException()
        val credentialJson = SessionCredentialCodec.toCredentialJson(latestStored.session)
        val refreshedJson = loginBridge.refreshCredentialJson(credentialJson)
        val refreshedSession = SessionCredentialCodec.fromCredentialJson(
            credentialJson = refreshedJson,
            fallback = latestStored.session,
        )
        return encodeStoredSession(refreshedSession, latestStored.nickname)
    }

    private fun classifyRefreshThrowable(
        vault: AccountVault,
        expected: Active,
        scope: AccountScope,
        cause: Throwable,
    ): SessionRefreshResult {
        return when (cause) {
            is StaleSessionRefreshException -> {
                val after = runCatching { vault.pointer() }.getOrNull()
                if (after != null &&
                    after.state == State.ACTIVE &&
                    after.generation == expected.generation &&
                    after.accountKey == expected.accountKey &&
                    after.revision > expected.revision
                ) {
                    SessionRefreshResult.Rotated(after)
                } else {
                    SessionRefreshResult.StaleOrInactive
                }
            }
            is LoginBridgeFailure -> {
                if (cause.loginIssue() == LoginIssue.Expired) {
                    val expired = downgradeSession(
                        vault = vault,
                        expected = expected,
                        reason = SessionDowngradeReason.CREDENTIAL_EXPIRED,
                    )
                    SessionRefreshResult.ExpiredDowngraded(
                        scope = expired.scope,
                        reason = expired.reason,
                        message = expired.message,
                    )
                } else {
                    // 网络类 / 刷新业务临时失败 / 桥不可用等：保留原会话，待下次触发重试
                    recordTransientFailure(scope, cause.reason, cause.statusCode)
                    SessionRefreshResult.TransientFailed(
                        scope = scope,
                        error = cause.reason,
                        statusCode = cause.statusCode,
                    )
                }
            }
            else -> {
                recordTransientFailure(scope, LoginBridgeError.PROTOCOL, null)
                SessionRefreshResult.TransientFailed(
                    scope = scope,
                    error = LoginBridgeError.PROTOCOL,
                    statusCode = null,
                )
            }
        }
    }

    /**
     * 代次内降级动作：
     * - 仅在仍处于 [expected] 对应代次时生效（幂等），绝不伤及更新代次；
     * - 撤销 vault 中该失效代次（防止冷启复活或继续借用旧凭据），并在状态中明确记录
     *   [SESSION_EXPIRED_USER_MESSAGE]（「登录已过期，请重新登录」）。
     */
    private fun downgradeSession(
        vault: AccountVault,
        expected: Active,
        reason: SessionDowngradeReason,
    ): AccountSessionStatus.Expired {
        val scope = expected.toScopeOrNull()
            ?: AccountScope(expected.accountKey.orEmpty(), expected.generation)
        val expired = AccountSessionStatus.Expired(
            scope = scope,
            reason = reason,
            message = SESSION_EXPIRED_USER_MESSAGE,
        )
        var notify = false
        synchronized(stateLock) {
            val existing = degradedGenerations[expected.generation]
            if (existing != null) return existing
            degradedGenerations[expected.generation] = expired
            if (probedGeneration == expected.generation) probedGeneration = null
            _status.value = expired
            notify = true
        }
        try {
            // 仅当 vault 当前代次仍为 expected.generation 时原子注销并销毁旧代密文与密钥。
            vault.logout(expected.generation, expired = true)
        } catch (_: Exception) {
            // 极端持久化故障时，degradedGenerations 仍阻止本代被继续视作在线。
        }
        if (notify) {
            try {
                onSessionDegraded()
            } catch (_: Exception) {
                // 回调异常不得影响失效状态落定
            }
        }
        return expired
    }

    private fun recordTransientFailure(
        scope: AccountScope,
        error: LoginBridgeError,
        statusCode: Long?,
    ) {
        synchronized(stateLock) {
            if (scope.generation in degradedGenerations) return
            _status.value = AccountSessionStatus.TransientFailure(
                scope = scope,
                error = error,
                statusCode = statusCode,
            )
        }
    }

    private fun readStoredSession(vault: AccountVault, expected: Active): StoredSession? {
        var result: StoredSession? = null
        val borrowed = try {
            vault.withSession(expected) { bytes ->
                result = decodeStoredSession(bytes)
            }
        } catch (_: Exception) {
            return null
        }
        return if (borrowed) result else null
    }

    private fun Active.toScopeOrNull(): AccountScope? {
        val account = accountKey?.takeIf { it.isNotBlank() } ?: return null
        if (generation <= 0L) return null
        return AccountScope(account, generation)
    }

    private fun Active.matchesScope(scope: AccountScope): Boolean =
        state == State.ACTIVE && accountKey == scope.accountKey && generation == scope.generation

    private class StaleSessionRefreshException : RuntimeException("Session pointer changed before refresh")

    internal companion object {
        const val PROACTIVE_REFRESH_WINDOW_MS: Long = 300_000L
        const val WECHAT_LOGIN_TYPE: Int = 1
        const val STATUS_UNAVAILABLE: Long = -17L
    }
}
