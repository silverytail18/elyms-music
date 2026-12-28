package my.elyms.music.data.account

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import my.elyms.music.data.catalog.CatalogFailure
import my.elyms.music.data.protocol.Call
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.Session
import my.elyms.music.data.protocol.body
import my.elyms.music.data.protocol.wire
import my.elyms.music.domain.AccountScope
import my.elyms.music.rustbridge.LoginAttemptHandle
import my.elyms.music.rustbridge.LoginBridge
import my.elyms.music.rustbridge.LoginBridgeError
import my.elyms.music.rustbridge.LoginBridgeFailure
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * RB-2 刷新接线与老会话一次性接管迁移合成单测（注入假 [LoginBridge]，零网络、零 Gradle 本机依赖）。
 *
 * 覆盖四类必交合成用例及三处触发点：
 * 1. 刷新成功轮换（落盘新会话、revision 推进、旧会话字节清零、刷新前重读最新行）；
 * 2. 刷新回过期降级（-11 降级可断言、网络失败保留会话且可与过期区分）；
 * 3. 并发刷新单飞（闩/栅栏确定性同步，loginRefresh 恰调 1 次）；
 * 4. 老会话接管迁移保留与三类降级（正常 QQ 保留 + 降级①/②/③ 逐项 + 一次性标记）。
 */
class SessionRefreshAndMigrationTest {
    @get:Rule val temp = TemporaryFolder()

    private class FakeLoginBridge(
        var onLogout: (String) -> Unit = {},
        override var isAvailable: Boolean = true,
        var onRefresh: (String) -> String = { error("Unexpected refresh call") },
        var onCheckExpired: (String) -> Boolean = { false },
    ) : LoginBridge {
        val refreshCalls = AtomicInteger(0)
        val checkExpiredCalls = AtomicInteger(0)
        val lastRefreshInput = AtomicReference<String?>(null)
        val lastCheckInput = AtomicReference<String?>(null)

        override fun refreshCredentialJson(credentialJson: String): String {
            refreshCalls.incrementAndGet()
            lastRefreshInput.set(credentialJson)
            return onRefresh(credentialJson)
        }

        override fun checkExpired(credentialJson: String): Boolean {
            checkExpiredCalls.incrementAndGet()
            lastCheckInput.set(credentialJson)
            return onCheckExpired(credentialJson)
        }

        override fun createAttempt(): LoginAttemptHandle = error("unused in RB-2")
        override fun cancelAttempt(attempt: LoginAttemptHandle) = error("unused in RB-2")
        override fun destroyAttempt(attempt: LoginAttemptHandle?) = Unit
        override fun pollEventsJson(attempt: LoginAttemptHandle): String = "[]"
        override fun lastErrorJson(attempt: LoginAttemptHandle?): String = ""
        override fun buildOAuthAuthorizeUrl(stateHex32: String): String = error("unused in RB-2")
        override fun oauthCallbackContractJson(): String = error("unused in RB-2")
        override fun buildMobileQrLaunchUrl(qrcodeId: String): String = error("unused in RB-2")
        override fun createMobileQrJson(attempt: LoginAttemptHandle): String = error("unused in RB-2")
        override fun runMobileQr(attempt: LoginAttemptHandle, timeoutMs: Long) = error("unused in RB-2")
        override fun createDesktopQrJson(attempt: LoginAttemptHandle): String = error("unused in RB-2")
        override fun pollDesktopQrJson(attempt: LoginAttemptHandle): String = error("unused in RB-2")
        override fun exchangeOAuthCodeJson(
            attempt: LoginAttemptHandle,
            code: String,
            cookieHeader: String,
            nowMs: Long,
        ): String = error("unused in RB-2")

        override fun logout(credentialJson: String) = onLogout(credentialJson)
    }


    private fun qqSession(
        musicid: Long = 77_001L,
        musickey: String = "synthetic_mkey_v1",
        encryptUin: String? = "synthetic_euin_1",
        refreshKey: String? = "synthetic_rkey_v1",
        refreshToken: String? = "synthetic_rtok_v1",
        accessToken: String? = "synthetic_atok_v1",
        openid: String? = "synthetic_openid_1",
        createTimeSec: Long? = 1_700_000_000L,
        expiresInSec: Long? = 259_200L,
        loginType: Int? = 2,
    ) = Session(
        musicid = musicid,
        musickey = musickey,
        str_musicid = musicid.toString(),
        encryptUin = encryptUin,
        refresh_key = refreshKey,
        refresh_token = refreshToken,
        access_token = accessToken,
        openid = openid,
        musickeyCreateTime = createTimeSec,
        keyExpiresIn = expiresInSec,
        loginType = loginType,
    )

    private fun refreshedCredentialJson(
        musicid: Long = 77_001L,
        musickey: String = "synthetic_mkey_v2",
        encryptUin: String = "synthetic_euin_2",
        refreshKey: String = "synthetic_rkey_v2",
        refreshToken: String = "synthetic_rtok_v2",
        accessToken: String = "synthetic_atok_v2",
        openid: String = "synthetic_openid_1",
        createTimeSec: Long = 1_700_259_000L,
        expiresInSec: Long = 259_200L,
        loginType: Int = 2,
    ): String {
        val expiredAt = createTimeSec + expiresInSec
        return """
            {
              "musicid": $musicid,
              "str_musicid": "$musicid",
              "encrypt_uin": "$encryptUin",
              "musickey": "$musickey",
              "refresh_key": "$refreshKey",
              "refresh_token": "$refreshToken",
              "access_token": "$accessToken",
              "openid": "$openid",
              "musickey_create_time": $createTimeSec,
              "key_expires_in": $expiresInSec,
              "expired_at": $expiredAt,
              "login_type": $loginType
            }
        """.trimIndent()
    }

    private fun seedVault(
        vault: AccountVault,
        session: Session = qqSession(),
        nickname: String? = "银拾合成昵称",
    ): Active = vault.login(
        expectedGeneration = vault.pointer().generation,
        account = session.musicid.toString(),
        channel = Channel.QR,
        bytes = encodeStoredSession(session, nickname),
    )

    // -----------------------------------------------------------------------
    // 互转层核对（Session 11 字段 <-> Credential wire JSON + expired_at，不含 nickname）
    // -----------------------------------------------------------------------

    @Test
    fun sessionCredentialCodecRoundTripsAllElevenFieldsComputesExpiredAtAndExcludesNickname() {
        val original = qqSession(
            musicid = 123456L,
            musickey = "synthetic_k1",
            encryptUin = "euin_x",
            refreshKey = "rkey_x",
            refreshToken = "rtok_x",
            accessToken = "atok_x",
            openid = "oid_x",
            createTimeSec = 1_700_000_000L,
            expiresInSec = 259_200L,
            loginType = 2,
        )
        val json = SessionCredentialCodec.toCredentialJson(original)
        val obj = wire.parseToJsonElement(json).jsonObject

        assertEquals(123456L, obj.getValue("musicid").jsonPrimitive.long)
        assertEquals("123456", obj.getValue("str_musicid").jsonPrimitive.content)
        assertEquals("euin_x", obj.getValue("encrypt_uin").jsonPrimitive.content)
        assertEquals("synthetic_k1", obj.getValue("musickey").jsonPrimitive.content)
        assertEquals("rkey_x", obj.getValue("refresh_key").jsonPrimitive.content)
        assertEquals("rtok_x", obj.getValue("refresh_token").jsonPrimitive.content)
        assertEquals("atok_x", obj.getValue("access_token").jsonPrimitive.content)
        assertEquals("oid_x", obj.getValue("openid").jsonPrimitive.content)
        assertEquals(1_700_000_000L, obj.getValue("musickey_create_time").jsonPrimitive.long)
        assertEquals(259_200L, obj.getValue("key_expires_in").jsonPrimitive.long)
        assertEquals(1_700_259_200L, obj.getValue("expired_at").jsonPrimitive.long)
        assertEquals(2L, obj.getValue("login_type").jsonPrimitive.long)
        assertFalse("nickname belongs to StoredSession outer wrapper only", "nickname" in obj)
        assertFalse("nick belongs to StoredSession outer wrapper only", "nick" in obj)

        val decoded = SessionCredentialCodec.fromCredentialJson(json)
        assertEquals(original.musicid, decoded.musicid)
        assertEquals(original.musickey, decoded.musickey)
        assertEquals(original.str_musicid, decoded.str_musicid)
        assertEquals(original.encryptUin, decoded.encryptUin)
        assertEquals(original.refresh_key, decoded.refresh_key)
        assertEquals(original.refresh_token, decoded.refresh_token)
        assertEquals(original.access_token, decoded.access_token)
        assertEquals(original.openid, decoded.openid)
        assertEquals(original.musickeyCreateTime, decoded.musickeyCreateTime)
        assertEquals(original.keyExpiresIn, decoded.keyExpiresIn)
        assertEquals(original.loginType, decoded.loginType)
    }

    // -----------------------------------------------------------------------
    // 合成测试 1：刷新成功轮换（新会话落盘、revision 推进、旧会话字节清零、刷新前重读）
    // -----------------------------------------------------------------------

    @Test
    fun refreshSuccessRotatesVaultRevisionPersistsNewSessionAndZeroesOldBytes() {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val initial = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 1_000L))
        val scope = AccountScope(requireNotNull(initial.accountKey), initial.generation)

        // 先借用一次旧会话并保留字节引用，验证 vault 借用完即清零旧会话明文字节
        var observedOldBytes: ByteArray? = null
        assertTrue(vault.withSession(initial) { bytes ->
            observedOldBytes = bytes
            assertTrue(bytes.decodeToString().contains("synthetic_mkey_v1"))
        })
        assertTrue(requireNotNull(observedOldBytes).all { it == 0.toByte() })

        val bridge = FakeLoginBridge(
            onRefresh = { refreshedCredentialJson(musickey = "synthetic_mkey_v2") }
        )
        // 距离到期仅剩 60 秒（< 300s 窗口）
        val nowMs = (1_700_000_000L + 940L) * 1_000L
        val coordinator = SessionRefreshCoordinator(
            vaultProvider = { vault },
            loginBridge = bridge,
            migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
            nowEpochMs = { nowMs },
        )

        val outcome = coordinator.refreshIfExpiringSoon(scope)
        assertTrue("Expected Rotated, got $outcome", outcome is SessionRefreshResult.Rotated)
        val updated = (outcome as SessionRefreshResult.Rotated).active
        assertEquals(initial.generation, updated.generation)
        assertEquals(initial.revision + 1L, updated.revision)
        assertEquals(1, bridge.refreshCalls.get())

        // 旧 revision 行已从存储移除且旧指针不再可借用；新会话已原子落盘并保留外层 nickname
        assertEquals(1, store.read().rows.size)
        assertEquals(updated.revision, store.read().rows.single().revision)
        assertFalse(vault.withSession(initial) { fail("old revision must not unseal") })

        val reopened = AccountVault(store, keys)
        assertEquals(updated, reopened.pointer())
        var persistedBytesRef: ByteArray? = null
        var persistedStored: StoredSession? = null
        assertTrue(reopened.withSession(updated) { bytes ->
            persistedBytesRef = bytes
            persistedStored = decodeStoredSession(bytes)
        })
        assertTrue(requireNotNull(persistedBytesRef).all { it == 0.toByte() })
        val stored = requireNotNull(persistedStored)
        assertEquals("synthetic_mkey_v2", stored.session.musickey)
        assertEquals("synthetic_rkey_v2", stored.session.refresh_key)
        assertEquals("synthetic_rtok_v2", stored.session.refresh_token)
        assertEquals("银拾合成昵称", stored.nickname)
        assertEquals(AccountSessionStatus.Active(scope), coordinator.status.value)
    }

    @Test
    fun refreshRereadsLatestVaultRowInsteadOfStaleSnapshot() {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val rev1 = seedVault(vault, qqSession(musickey = "synthetic_mkey_rev1", refreshToken = "rtok_rev1"))
        val scope = AccountScope(requireNotNull(rev1.accountKey), rev1.generation)

        // 先通过 vault 推进到 revision 2，确保后续刷新拿到的是 revision 2 的最新落存而非 rev1 旧快照
        val rev2 = requireNotNull(
            vault.refresh(rev1, 100L) {
                encodeStoredSession(
                    qqSession(
                        musickey = "synthetic_mkey_rev2",
                        refreshToken = "rtok_rev2",
                        createTimeSec = 1_700_000_000L,
                        expiresInSec = 1_000L,
                    ),
                    "银拾合成昵称",
                )
            }
        )
        assertEquals(2L, rev2.revision)

        val bridge = FakeLoginBridge(
            onRefresh = { refreshedCredentialJson(musickey = "synthetic_mkey_rev3") }
        )
        val coordinator = SessionRefreshCoordinator(
            vaultProvider = { vault },
            loginBridge = bridge,
            migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
            nowEpochMs = { (1_700_000_000L + 950L) * 1_000L },
        )

        val outcome = coordinator.refreshIfExpiringSoon(scope)
        assertTrue(outcome is SessionRefreshResult.Rotated)
        assertEquals(3L, (outcome as SessionRefreshResult.Rotated).active.revision)

        val sentToBridge = requireNotNull(bridge.lastRefreshInput.get())
        assertTrue(sentToBridge.contains("synthetic_mkey_rev2"))
        assertTrue(sentToBridge.contains("rtok_rev2"))
        assertFalse(sentToBridge.contains("synthetic_mkey_rev1"))
    }

    // -----------------------------------------------------------------------
    // 合成测试 2：刷新回过期降级（-11 标记失效可断言；网络失败保留会话且可区分）
    // -----------------------------------------------------------------------

    private fun CoroutineScope.runtimeFor(vault: AccountVault, bridge: LoginBridge) =
        AccountRuntime.assemble(
            vault = vault, workerScope = this, loginBridge = bridge,
            sender = AccountHttpSender { _, _, _ -> error("Unexpected network") },
            sourceProvider = null,
        )

    @Test fun pendingMigrationNoticeSurvivesDeathAndIsConsumedOnlyOnce() = runBlocking {
        val folder = temp.newFolder()
        val keys = TestKeys()
        fun open() = AccountVault(FileVaultStore(folder), keys)
        val vault = open()
        seedVault(vault, qqSession(openid = null))
        val initial = runtimeFor(vault, FakeLoginBridge())
        assertNull(initial.accounts.current())
        assertEquals(ExpiryNotice.PENDING, vault.expiryNotice())
        val cold = runtimeFor(open(), FakeLoginBridge())
        assertNull(cold.accounts.current())
        assertEquals(SESSION_EXPIRED_USER_MESSAGE, cold.consumeStartupNotice())
        assertNull(cold.consumeStartupNotice())
        assertEquals(SESSION_EXPIRED_USER_MESSAGE, cold.accounts.sessionExpiredNotice())
        val next = runtimeFor(open(), FakeLoginBridge())
        assertNull(next.accounts.current())
        assertNull(next.consumeStartupNotice())
        assertEquals(SESSION_EXPIRED_USER_MESSAGE, next.accounts.sessionExpiredNotice())
    }

    @Test fun noticePublishFailureKeepsPendingAndLaterGenerationCanNotifyAgain() = runBlocking {
        val folder = temp.newFolder()
        val keys = TestKeys()
        val vault = AccountVault(FileVaultStore(folder), keys)
        seedVault(vault, qqSession(openid = null))
        assertNull(runtimeFor(vault, FakeLoginBridge()).accounts.current())
        val broken = AccountVault(FileVaultStore(folder, beforePublish = { throw java.io.IOException() }), keys)
        assertNull(runtimeFor(broken, FakeLoginBridge()).consumeStartupNotice())
        val reopened = AccountVault(FileVaultStore(folder), keys)
        assertEquals(SESSION_EXPIRED_USER_MESSAGE, runtimeFor(reopened, FakeLoginBridge()).consumeStartupNotice())
        assertNull(runtimeFor(reopened, FakeLoginBridge()).consumeStartupNotice())
        seedVault(reopened, qqSession(loginType = 1))
        val next = runtimeFor(reopened, FakeLoginBridge())
        assertNull(next.accounts.current())
        assertEquals(SESSION_EXPIRED_USER_MESSAGE, next.consumeStartupNotice())
    }

    @Test fun healthySessionExplicitLogoutAndReloginSuppressOldNotices() = runBlocking {
        val vault = AccountVault(MemoryStore(), TestKeys())
        val active = seedVault(vault)
        val runtime = runtimeFor(vault, FakeLoginBridge())
        val scope = requireNotNull(runtime.accounts.current()).scope
        assertNull(runtime.consumeStartupNotice())
        runtime.accounts.logout(scope)
        assertEquals(active.generation + 1, vault.pointer().generation)
        assertNull(runtimeFor(vault, FakeLoginBridge()).consumeStartupNotice())
        seedVault(vault, qqSession(openid = null))
        assertNull(runtimeFor(vault, FakeLoginBridge()).accounts.current())
        assertEquals(ExpiryNotice.PENDING, vault.expiryNotice())
        seedVault(vault)
        val next = runtimeFor(vault, FakeLoginBridge())
        assertNotNull(next.accounts.current())
        assertNull(next.consumeStartupNotice())
        assertNull(next.accounts.sessionExpiredNotice())
    }

    @Test fun expiredProbeAndFailedRefreshHaveDistinctStartupCopy() = runBlocking {
        for (error in listOf(LoginBridgeError.CREDENTIAL_EXPIRED, LoginBridgeError.CREDENTIAL_REFRESH)) {
            val vault = AccountVault(MemoryStore(), TestKeys())
            seedVault(vault)
            val runtime = runtimeFor(vault, FakeLoginBridge(
                onCheckExpired = { throw LoginBridgeFailure(LoginBridgeError.LOGIN_BUSINESS, 104400) },
                onRefresh = { throw LoginBridgeFailure(error) },
            ))
            val expired = error == LoginBridgeError.CREDENTIAL_EXPIRED
            assertEquals(expired, runtime.accounts.current() == null)
            assertEquals(if (expired) "登录已过期，请重新登录" else "登录状态刷新失败，请重新登录",
                runtime.consumeStartupNotice())
            assertNull(runtime.consumeStartupNotice())
            assertEquals(expired, runtime.accounts.sessionExpiredNotice() != null)
        }
    }

    @Test fun serverLogoutReceivesOneSnapshotAfterLocalRevocation() = runBlocking {
        val keys = TestKeys()
        val vault = AccountVault(MemoryStore(), keys)
        val session = qqSession()
        val active = seedVault(vault, session)
        val calls = AtomicInteger()
        val seen = AtomicReference<String>()
        val runtime = runtimeFor(vault, FakeLoginBridge(onLogout = {
            calls.incrementAndGet()
            if (vault.pointer().state == State.INACTIVE && keys.aliases().isEmpty()) seen.set(it)
        }))
        runtime.accounts.logout(AccountScope(session.musicid.toString(), active.generation))
        coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
        assertEquals(1, calls.get())
        val decoded = SessionCredentialCodec.fromCredentialJson(requireNotNull(seen.get()))
        assertTrue(SessionCredentialCodec.toCredentialJson(session) == SessionCredentialCodec.toCredentialJson(decoded))
        assertFalse(seen.get().contains("nickname"))
        assertEquals(active.generation + 1, vault.pointer().generation)
    }

    @Test fun blockedOrFailedServerLogoutCannotDelayOrRollbackLocalLogout() = runBlocking {
        for (failure in listOf(LoginBridgeFailure(LoginBridgeError.LOGIN_BUSINESS, -13),
            java.io.IOException(), UnsatisfiedLinkError())) {
            val vault = AccountVault(MemoryStore(), TestKeys())
            val active = seedVault(vault)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val runtime = runtimeFor(vault, FakeLoginBridge(onLogout = {
                entered.countDown()
                try {
                    release.await(5, TimeUnit.SECONDS)
                    throw failure
                } finally {
                    finished.countDown()
                }
            }))
            try {
                runtime.accounts.logout(AccountScope(requireNotNull(active.accountKey), active.generation))
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                assertEquals(1L, finished.count)
                assertEquals(State.INACTIVE, vault.pointer().state)
                assertEquals(active.generation + 1, vault.pointer().generation)
            } finally {
                release.countDown()
            }
            coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
            assertNull(runtime.accounts.current())
        }
    }

    @Test fun unavailableBridgeOrUnreadableSnapshotStillRevokesLocally() = runBlocking {
        for (available in listOf(false, true)) {
            val vault = AccountVault(MemoryStore(), TestKeys())
            val active = if (available) vault.login(0, "77", Channel.QR, byteArrayOf(1)) else seedVault(vault)
            val calls = AtomicInteger()
            val runtime = runtimeFor(vault, FakeLoginBridge(isAvailable = available, onLogout = { calls.incrementAndGet() }))
            runtime.accounts.logout(AccountScope(requireNotNull(active.accountKey), active.generation))
            coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
            assertEquals(0, calls.get())
            assertEquals(State.INACTIVE, vault.pointer().state)
            assertEquals(active.generation + 1, vault.pointer().generation)
        }
    }

    @Test fun emptyVaultLogoutSkipsServerAndKeepsEmptyGeneration() = runBlocking {
        val vault = AccountVault(MemoryStore(), TestKeys())
        val calls = AtomicInteger()
        val runtime = runtimeFor(vault, FakeLoginBridge(onLogout = { calls.incrementAndGet() }))
        runtime.accounts.logout(AccountScope("guest", 0))
        coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
        assertEquals(0, calls.get())
        assertEquals(Active(), vault.pointer())
        assertNull(runtime.consumeStartupNotice())
    }

    @Test
    fun refreshReturningCredentialExpiredDowngradesSessionAndExposesUserMessage() = runBlocking {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 1_000L))
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

        val bridge = FakeLoginBridge(
            onRefresh = {
                throw LoginBridgeFailure(
                    reason = LoginBridgeError.CREDENTIAL_EXPIRED,
                    statusCode = -11L,
                    errorJson = """{"category":"credential_expired","code":-11,"retryable":false,"message":"expired"}""",
                )
            }
        )
        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = AccountRuntime.assemble(
                vault = vault,
                sender = AccountHttpSender { _, _, _ -> error("should not hit network") },
                workerScope = workerScope,
                now = { 1_000L },
                ioDispatcher = Dispatchers.Unconfined,
                sourceProvider = null,
                loginBridge = bridge,
                migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
                nowEpochMs = { (1_700_000_000L + 990L) * 1_000L },
            )

            val outcome = runtime.sessionCoordinator.refreshIfExpiringSoon(scope)
            assertTrue("Expected ExpiredDowngraded, got $outcome", outcome is SessionRefreshResult.ExpiredDowngraded)
            val downgraded = outcome as SessionRefreshResult.ExpiredDowngraded
            assertEquals(scope, downgraded.scope)
            assertEquals(SessionDowngradeReason.CREDENTIAL_EXPIRED, downgraded.reason)
            assertEquals(SESSION_EXPIRED_USER_MESSAGE, downgraded.message)

            // 状态流与 AccountPort 均如实呈现失效提示且不再假装在线
            val status = runtime.sessionStatus.value
            assertTrue(status is AccountSessionStatus.Expired)
            assertEquals(SessionDowngradeReason.CREDENTIAL_EXPIRED, (status as AccountSessionStatus.Expired).reason)
            assertEquals("登录已过期，请重新登录", status.message)
            assertEquals("登录已过期，请重新登录", runtime.accounts.sessionExpiredNotice())
            assertNull(runtime.accounts.current())
            assertEquals(State.INACTIVE, vault.pointer().state)
            assertFalse(vault.withSession(active) { fail("expired session must be invalidated") })
        } finally {
            workerScope.cancel()
        }
    }

    @Test
    fun refreshNetworkFailureRetainsSessionAndDistinguishesFromExpiredDowngrade() = runBlocking {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 1_000L))
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

        var failNetwork = true
        val bridge = FakeLoginBridge(
            onCheckExpired = { false },
            onRefresh = {
                if (failNetwork) {
                    throw LoginBridgeFailure(
                        reason = LoginBridgeError.NETWORK,
                        statusCode = -10L,
                        errorJson = """{"category":"network","code":-10,"retryable":true,"message":"timeout"}""",
                    )
                }
                refreshedCredentialJson(musickey = "synthetic_mkey_recovered")
            },
        )
        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = AccountRuntime.assemble(
                vault = vault,
                sender = AccountHttpSender { _, _, _ -> error("unused") },
                workerScope = workerScope,
                now = { 1_000L },
                ioDispatcher = Dispatchers.Unconfined,
                sourceProvider = null,
                loginBridge = bridge,
                migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
                nowEpochMs = { (1_700_000_000L + 980L) * 1_000L },
            )

            // 1. 网络失败：保留会话、不降级，返回值与状态均可断言为 TransientFailure(NETWORK)
            val failed = runtime.sessionCoordinator.refreshIfExpiringSoon(scope)
            assertTrue("Expected TransientFailed, got $failed", failed is SessionRefreshResult.TransientFailed)
            assertEquals(LoginBridgeError.NETWORK, (failed as SessionRefreshResult.TransientFailed).error)
            assertEquals(-10L, failed.statusCode)
            val status = runtime.sessionStatus.value
            assertTrue(status is AccountSessionStatus.TransientFailure)
            assertEquals(LoginBridgeError.NETWORK, (status as AccountSessionStatus.TransientFailure).error)
            assertNull(runtime.accounts.sessionExpiredNotice())
            assertEquals(active, vault.pointer())
            assertEquals(scope, runtime.accounts.current()?.scope)

            // 2. 网络恢复后下次触发重试成功轮换
            failNetwork = false
            val recovered = runtime.sessionCoordinator.refreshIfExpiringSoon(scope)
            assertTrue(recovered is SessionRefreshResult.Rotated)
            assertEquals(2L, (recovered as SessionRefreshResult.Rotated).active.revision)
            assertEquals(AccountSessionStatus.Active(scope), runtime.sessionStatus.value)
        } finally {
            workerScope.cancel()
        }
    }

    // -----------------------------------------------------------------------
    // 合成测试 3：并发刷新只发一次（确定性闩/栅栏同步，禁止 sleep）
    // -----------------------------------------------------------------------

    @Test
    fun concurrentRefreshExecutesSingleFlightExactlyOnceWithDeterministicLatches() {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 1_000L))
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

        val threadCount = 8
        val allReady = CountDownLatch(threadCount)
        val startGate = CountDownLatch(1)
        val allReadRev1 = CountDownLatch(threadCount)
        val enteredBridge = CountDownLatch(1)
        val releaseBridge = CountDownLatch(1)

        val bridge = FakeLoginBridge(
            onRefresh = {
                enteredBridge.countDown()
                check(releaseBridge.await(5, TimeUnit.SECONDS)) { "Timed out waiting for bridge release" }
                refreshedCredentialJson(musickey = "synthetic_mkey_singleflight")
            }
        )
        val coordinator = SessionRefreshCoordinator(
            vaultProvider = { vault },
            loginBridge = bridge,
            migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
            nowEpochMs = {
                // 确定性栅栏：确保 8 个线程全部读到 rev=1 后再同时涌入 AccountVault.refresh() 单飞槽
                allReadRev1.countDown()
                check(allReadRev1.await(5, TimeUnit.SECONDS)) { "Timed out waiting for all threads to read rev=1" }
                (1_700_000_000L + 950L) * 1_000L
            },
        )

        val pool = Executors.newFixedThreadPool(threadCount)
        try {
            val futures = List(threadCount) {
                pool.submit<SessionRefreshResult> {
                    allReady.countDown()
                    check(startGate.await(5, TimeUnit.SECONDS))
                    coordinator.refreshIfExpiringSoon(scope)
                }
            }
            assertTrue(allReady.await(5, TimeUnit.SECONDS))
            startGate.countDown()
            assertTrue("First flight must enter bridge", enteredBridge.await(5, TimeUnit.SECONDS))
            // 放行在飞单次刷新，确保其余并发线程全部复用同一 FutureTask 结果
            releaseBridge.countDown()

            val results = futures.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, bridge.refreshCalls.get())
            val rotatedRevisions = results.map { result ->
                assertTrue("Expected Rotated, got $result", result is SessionRefreshResult.Rotated)
                (result as SessionRefreshResult.Rotated).active.revision
            }.toSet()
            assertEquals(setOf(2L), rotatedRevisions)
            assertEquals(2L, vault.pointer().revision)
            assertTrue(vault.withSession(vault.pointer()) { bytes ->
                assertEquals("synthetic_mkey_singleflight", decodeStoredSession(bytes).session.musickey)
            })
        } finally {
            releaseBridge.countDown()
            pool.shutdownNow()
        }
    }

    // -----------------------------------------------------------------------
    // 合成测试 4：老会话一次性接管迁移（正常 QQ 保留 1 例 + 降级三类各 1 例）
    // -----------------------------------------------------------------------

    @Test
    fun legacyMigrationRetainsValidQqSessionAndRunsOnlyOnce() = runBlocking {
        val dir = temp.newFolder("migration-retain")
        val keys = TestKeys()
        val store = FileVaultStore(dir)
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(musickey = "legacy_qq_mkey"), nickname = "老QQ用户")
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

        val marker = FileMigrationMarkerStore(dir)
        assertFalse(marker.isCompleted())

        val bridge = FakeLoginBridge(onCheckExpired = { false })
        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = AccountRuntime.assemble(
                vault = vault,
                sender = AccountHttpSender { _, _, _ -> error("unused") },
                workerScope = workerScope,
                now = { 1_000L },
                ioDispatcher = Dispatchers.Unconfined,
                sourceProvider = null,
                loginBridge = bridge,
                migrationMarker = marker,
            )

            val snapshot = requireNotNull(runtime.accounts.current())
            assertEquals(scope, snapshot.scope)
            assertEquals("老QQ用户", snapshot.nickname)
            assertTrue(marker.isCompleted())
            assertEquals(1, bridge.checkExpiredCalls.get())
            assertEquals(0, bridge.refreshCalls.get())
            assertNull(runtime.accounts.sessionExpiredNotice())
            assertEquals(AccountSessionStatus.Active(scope), runtime.sessionStatus.value)

            // 同一运行时再次读取 current() 不会重复执行迁移或探活
            assertEquals(snapshot, runtime.accounts.current())
            assertEquals(1, bridge.checkExpiredCalls.get())

            // 文件标记已持久化：重开 FileMigrationMarkerStore 仍为已完成
            assertTrue(FileMigrationMarkerStore(dir).isCompleted())
        } finally {
            workerScope.cancel()
        }
    }

    @Test
    fun legacyMigrationDowngradesWechatLoginTypeOne() = runBlocking {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(loginType = 1, musickey = "W_X_legacy_wechat"))
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)
        val marker = MemoryMigrationMarkerStore(initialCompleted = false)
        val bridge = FakeLoginBridge()

        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = AccountRuntime.assemble(
                vault = vault,
                sender = AccountHttpSender { _, _, _ -> error("unused") },
                workerScope = workerScope,
                now = { 1_000L },
                ioDispatcher = Dispatchers.Unconfined,
                sourceProvider = null,
                loginBridge = bridge,
                migrationMarker = marker,
            )

            assertNull(runtime.accounts.current())
            assertTrue(marker.isCompleted())
            assertEquals(0, bridge.checkExpiredCalls.get())
            assertEquals(0, bridge.refreshCalls.get())
            val status = runtime.sessionStatus.value
            assertTrue(status is AccountSessionStatus.Expired)
            assertEquals(scope, (status as AccountSessionStatus.Expired).scope)
            assertEquals(SessionDowngradeReason.WECHAT_UNSUPPORTED, status.reason)
            assertEquals("登录已过期，请重新登录", status.message)
            assertEquals("登录已过期，请重新登录", runtime.accounts.sessionExpiredNotice())
            assertEquals(State.INACTIVE, vault.pointer().state)
        } finally {
            workerScope.cancel()
        }
    }

    @Test
    fun legacyMigrationDowngradesWhenRequiredRefreshFieldsMissing() = runBlocking {
        val missingCases = listOf(
            qqSession(openid = null),
            qqSession(refreshToken = ""),
            qqSession(refreshKey = "   "),
        )
        for (legacy in missingCases) {
            val store = MemoryStore()
            val keys = TestKeys()
            val vault = AccountVault(store, keys)
            val active = seedVault(vault, legacy)
            val scope = AccountScope(requireNotNull(active.accountKey), active.generation)
            val marker = MemoryMigrationMarkerStore(initialCompleted = false)
            val bridge = FakeLoginBridge()

            val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val runtime = AccountRuntime.assemble(
                    vault = vault,
                    sender = AccountHttpSender { _, _, _ -> error("unused") },
                    workerScope = workerScope,
                    now = { 1_000L },
                    ioDispatcher = Dispatchers.Unconfined,
                    sourceProvider = null,
                    loginBridge = bridge,
                    migrationMarker = marker,
                )

                assertNull(runtime.accounts.current())
                assertTrue(marker.isCompleted())
                assertEquals(0, bridge.checkExpiredCalls.get())
                assertEquals(0, bridge.refreshCalls.get())
                val status = runtime.sessionStatus.value
                assertTrue(status is AccountSessionStatus.Expired)
                assertEquals(scope, (status as AccountSessionStatus.Expired).scope)
                assertEquals(SessionDowngradeReason.MISSING_REQUIRED_FIELDS, status.reason)
                assertEquals("登录已过期，请重新登录", status.message)
                assertEquals("登录已过期，请重新登录", runtime.accounts.sessionExpiredNotice())
                assertEquals(State.INACTIVE, vault.pointer().state)
            } finally {
                workerScope.cancel()
            }
        }
    }

    @Test
    fun legacyMigrationDowngradesWhenTakeoverRefreshReturnsCredentialExpired() = runBlocking {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(musickey = "legacy_expired_mkey"))
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)
        val marker = MemoryMigrationMarkerStore(initialCompleted = false)
        val bridge = FakeLoginBridge(
            onCheckExpired = { true },
            onRefresh = {
                throw LoginBridgeFailure(
                    reason = LoginBridgeError.CREDENTIAL_EXPIRED,
                    statusCode = -11L,
                )
            },
        )

        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = AccountRuntime.assemble(
                vault = vault,
                sender = AccountHttpSender { _, _, _ -> error("unused") },
                workerScope = workerScope,
                now = { 1_000L },
                ioDispatcher = Dispatchers.Unconfined,
                sourceProvider = null,
                loginBridge = bridge,
                migrationMarker = marker,
            )

            assertNull(runtime.accounts.current())
            assertTrue(marker.isCompleted())
            assertEquals(1, bridge.checkExpiredCalls.get())
            assertEquals(1, bridge.refreshCalls.get())
            val status = runtime.sessionStatus.value
            assertTrue(status is AccountSessionStatus.Expired)
            assertEquals(scope, (status as AccountSessionStatus.Expired).scope)
            assertEquals(SessionDowngradeReason.CREDENTIAL_EXPIRED, status.reason)
            assertEquals("登录已过期，请重新登录", status.message)
            assertEquals("登录已过期，请重新登录", runtime.accounts.sessionExpiredNotice())
            assertEquals(State.INACTIVE, vault.pointer().state)
        } finally {
            workerScope.cancel()
        }
    }

    // -----------------------------------------------------------------------
    // 触发点 1 / 2 / 3 端到端接线覆盖
    // -----------------------------------------------------------------------

    @Test
    fun startupRecoveryRefreshesWhenCheckExpiredReturnsTrue() = runBlocking {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(musickey = "old_expired_at_boot"))
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

        val bridge = FakeLoginBridge(
            onCheckExpired = { true },
            onRefresh = { refreshedCredentialJson(musickey = "boot_refreshed_mkey") },
        )
        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = AccountRuntime.assemble(
                vault = vault,
                sender = AccountHttpSender { _, _, _ -> error("unused") },
                workerScope = workerScope,
                now = { 1_000L },
                ioDispatcher = Dispatchers.Unconfined,
                sourceProvider = null,
                loginBridge = bridge,
                migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
            )

            val snapshot = requireNotNull(runtime.accounts.current())
            assertEquals(scope, snapshot.scope)
            assertEquals(1, bridge.checkExpiredCalls.get())
            assertEquals(1, bridge.refreshCalls.get())
            assertEquals(2L, vault.pointer().revision)
            assertTrue(vault.withSession(vault.pointer()) { bytes ->
                assertEquals("boot_refreshed_mkey", decodeStoredSession(bytes).session.musickey)
            })
        } finally {
            workerScope.cancel()
        }
    }

    @Test
    fun proactiveRefreshTriggersOnlyInside300sWindowBeforeAuthorizedPost() = runBlocking {
        val store = MemoryStore()
        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        val active = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 1_000L))
        val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

        var currentTimeMs = (1_700_000_000L + 600L) * 1_000L // 剩余 400s >= 300s 窗口外
        val seenCookies = mutableListOf<String>()
        val sender = AccountHttpSender { _, _, cookie ->
            seenCookies.add(requireNotNull(cookie))
            HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":{"ok":true}}}""")
        }
        val bridge = FakeLoginBridge(
            onRefresh = { refreshedCredentialJson(musickey = "proactive_new_mkey") }
        )
        val coordinator = SessionRefreshCoordinator(
            vaultProvider = { vault },
            loginBridge = bridge,
            migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
            nowEpochMs = { currentTimeMs },
        )
        val post = AuthorizedPost(vault, scope, sender, Dispatchers.Unconfined, coordinator)
        val requestBody = Call("music.demo.Svr", "TestMethod", mapOf("x" to 1)).body()

        // 1. 剩余 400s：不触发主动刷新，沿用旧 musickey
        post.send(requestBody)
        assertEquals(0, bridge.refreshCalls.get())
        assertTrue(seenCookies.last().contains("synthetic_mkey_v1"))

        // 2. 剩余 200s（< 300s 窗口内）：消费前先刷新，再用新 musickey 发送
        currentTimeMs = (1_700_000_000L + 800L) * 1_000L
        post.send(requestBody)
        assertEquals(1, bridge.refreshCalls.get())
        assertEquals(2L, vault.pointer().revision)
        assertTrue(seenCookies.last().contains("proactive_new_mkey"))
    }

    @Test
    fun reactiveRefreshRetriesOnceOnBusinessExpiredCodesAndNeverInfiniteLoops() = runBlocking {
        val requestBody = Call("music.demo.Svr", "TestMethod", mapOf("x" to 1)).body()

        // 子场景 A：1000 / 104401 / 104400 触发一次被动刷新并重试一次成功
        for (expiredCode in listOf(1000, 104401, 104400)) {
            val store = MemoryStore()
            val keys = TestKeys()
            val vault = AccountVault(store, keys)
            val active = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 259_200L))
            val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

            val httpCalls = AtomicInteger(0)
            val seenCookies = mutableListOf<String>()
            val sender = AccountHttpSender { _, _, cookie ->
                seenCookies.add(requireNotNull(cookie))
                if (httpCalls.incrementAndGet() == 1) {
                    HttpResponse(200, """{"code":0,"req_0":{"code":$expiredCode,"data":{}}}""")
                } else {
                    HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":{"ok":true}}}""")
                }
            }
            val bridge = FakeLoginBridge(
                onRefresh = { refreshedCredentialJson(musickey = "reactive_new_mkey_$expiredCode") }
            )
            val coordinator = SessionRefreshCoordinator(
                vaultProvider = { vault },
                loginBridge = bridge,
                migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
                nowEpochMs = { 1_700_000_500_000L }, // 距到期 >300s，确保不走主动刷新
            )
            val post = AuthorizedPost(vault, scope, sender, Dispatchers.Unconfined, coordinator)

            val body = post.send(requestBody)
            assertTrue(body.contains("\"ok\":true"))
            assertEquals(1, bridge.refreshCalls.get())
            assertEquals(2, httpCalls.get())
            assertTrue(seenCookies[0].contains("synthetic_mkey_v1"))
            assertTrue(seenCookies[1].contains("reactive_new_mkey_$expiredCode"))
        }

        // 子场景 B：刷新后重试仍返回 1000，绝不二次刷新或无限重试，按原错误口径回传
        run {
            val store = MemoryStore()
            val keys = TestKeys()
            val vault = AccountVault(store, keys)
            val active = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 259_200L))
            val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

            val httpCalls = AtomicInteger(0)
            val sender = AccountHttpSender { _, _, _ ->
                httpCalls.incrementAndGet()
                HttpResponse(200, """{"code":0,"req_0":{"code":1000,"data":{"err":"still_expired"}}}""")
            }
            val bridge = FakeLoginBridge(
                onRefresh = { refreshedCredentialJson(musickey = "reactive_once_only") }
            )
            val coordinator = SessionRefreshCoordinator(
                vaultProvider = { vault },
                loginBridge = bridge,
                migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
                nowEpochMs = { 1_700_000_500_000L },
            )
            val post = AuthorizedPost(vault, scope, sender, Dispatchers.Unconfined, coordinator)

            val body = post.send(requestBody)
            assertTrue(body.contains("still_expired"))
            assertEquals(1, bridge.refreshCalls.get())
            assertEquals(2, httpCalls.get())
        }

        // 子场景 C：业务报 104401 后被动刷新返回 -11，直接降级并抛 CatalogFailure(Expired)，不再重试
        run {
            val store = MemoryStore()
            val keys = TestKeys()
            val vault = AccountVault(store, keys)
            val active = seedVault(vault, qqSession(createTimeSec = 1_700_000_000L, expiresInSec = 259_200L))
            val scope = AccountScope(requireNotNull(active.accountKey), active.generation)

            val httpCalls = AtomicInteger(0)
            val sender = AccountHttpSender { _, _, _ ->
                httpCalls.incrementAndGet()
                HttpResponse(200, """{"code":0,"req_0":{"code":104401,"data":{}}}""")
            }
            val bridge = FakeLoginBridge(
                onRefresh = {
                    throw LoginBridgeFailure(LoginBridgeError.CREDENTIAL_EXPIRED, -11L)
                }
            )
            val coordinator = SessionRefreshCoordinator(
                vaultProvider = { vault },
                loginBridge = bridge,
                migrationMarker = MemoryMigrationMarkerStore(initialCompleted = true),
                nowEpochMs = { 1_700_000_500_000L },
            )
            val post = AuthorizedPost(vault, scope, sender, Dispatchers.Unconfined, coordinator)

            val err = runCatching { post.send(requestBody) }.exceptionOrNull()
            assertTrue("Expected CatalogFailure(Expired), got $err", err is CatalogFailure)
            assertEquals(ResultKind.Expired, (err as CatalogFailure).kind)
            assertEquals(1, httpCalls.get())
            assertEquals(1, bridge.refreshCalls.get())
            assertTrue(coordinator.status.value is AccountSessionStatus.Expired)
        }
    }
}
