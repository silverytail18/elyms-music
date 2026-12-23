package my.elyms.music.data.account

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.SecretKey
import kotlinx.coroutines.test.runTest
import my.elyms.music.data.history.HistoryStore
import my.elyms.music.data.protocol.Session
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryEntry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileVaultStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun persistsAcrossRestartAndLogout() {
        val dir = temp.newFolder("vault-persist")
        val keys = TestKeys()
        val vault = AccountVault(FileVaultStore(dir), keys)

        val active = vault.login(0L, "10001", Channel.QR, byteArrayOf(9, 8, 7))
        assertEquals(1L, active.generation)
        val files = dir.list()?.toSet().orEmpty()
        assertTrue("vault.bin" in files)
        assertFalse("vault.tmp" in files)

        val reopened = AccountVault(FileVaultStore(dir), keys)
        assertEquals(active, reopened.pointer())
        assertTrue(reopened.withSession(active) { bytes ->
            assertArrayEquals(byteArrayOf(9, 8, 7), bytes)
        })

        assertTrue(reopened.logout(1L))
        val afterLogout = AccountVault(FileVaultStore(dir), keys)
        assertEquals(Active(generation = 2L, state = State.INACTIVE), afterLogout.pointer())
        assertFalse(afterLogout.withSession(active) { fail("stale session must not unseal") })
    }

    @Test fun corruptedOrTruncatedFilesReportCorruptionAndRecoverMonotonically() {
        val dir = temp.newFolder("vault-corrupt")
        val keys = TestKeys()
        val store = FileVaultStore(dir)
        val vault = AccountVault(store, keys)
        val initial = vault.login(0L, "10002", Channel.QR, byteArrayOf(1, 2, 3))

        val file = File(dir, "vault.bin")
        val original = file.readBytes()
        assertTrue(original.size > 16)

        val badMagic = original.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        val badCrc = original.copyOf().apply { this[original.lastIndex] = (this[original.lastIndex].toInt() xor 1).toByte() }
        val truncated = original.copyOf(10)
        val trailing = original + byteArrayOf(0x7F)

        var lastGen = initial.generation
        for (damaged in listOf(badMagic, badCrc, truncated, trailing)) {
            file.writeBytes(damaged)
            val reopenedStore = FileVaultStore(dir)
            // 确认损坏抛 VaultCorruptedException，不再静默归零
            assertThrows(VaultCorruptedException::class.java) { reopenedStore.read() }

            val recovered = reopenedStore.recoverCorrupted(lastGen + 1)
            assertEquals(State.INACTIVE, recovered.active.state)
            assertTrue(recovered.counter > lastGen)

            val freshKeys = TestKeys()
            val freshVault = AccountVault(reopenedStore, freshKeys)
            val next = freshVault.login(recovered.counter, "10003", Channel.QR, byteArrayOf(5, 6))
            assertTrue(next.generation > recovered.counter)
            lastGen = next.generation
            assertEquals(next, AccountVault(FileVaultStore(dir), freshKeys).pointer())
        }
    }

    @Test fun failureAfterFsyncBeforeAtomicReplacePreservesPreviousImageAndCleansTemp() {
        val dir = temp.newFolder("vault-atomic")
        val keys = TestKeys()
        var failPublish = false
        var sawSyncedTemp = false
        val store = FileVaultStore(
            directory = dir,
            beforePublish = {
                if (failPublish) {
                    val tmp = File(dir, "vault.tmp")
                    // 验证故障钩子确实在临时文件写完 fsync 之后、原子替换之前触发
                    sawSyncedTemp = tmp.exists() && tmp.length() > 0L
                    throw IllegalStateException("fail after fsync before replace")
                }
            }
        )
        val vault = AccountVault(store, keys)
        val first = vault.login(0L, "10004", Channel.QR, byteArrayOf(4, 5))
        val diskBefore = File(dir, "vault.bin").readBytes()

        failPublish = true
        val candidate = byteArrayOf(6, 7)
        assertThrows(IllegalStateException::class.java) {
            vault.login(1L, "10005", Channel.QR, candidate)
        }
        assertTrue(sawSyncedTemp)
        assertArrayEquals(byteArrayOf(0, 0), candidate)
        assertEquals(first, store.read().active)
        assertArrayEquals(diskBefore, File(dir, "vault.bin").readBytes())
        assertFalse(File(dir, "vault.tmp").exists())

        // 残留临时文件不影响合法主镜像恢复
        File(dir, "vault.tmp").writeBytes(byteArrayOf(1, 2, 3, 4))
        val reopened = AccountVault(FileVaultStore(dir), keys)
        assertEquals(first, reopened.pointer())
        assertTrue(reopened.withSession(first) { bytes ->
            assertArrayEquals(byteArrayOf(4, 5), bytes)
        })
    }

    @Test fun transientReadFailureDoesNotWipeVaultOrKeysAndAllowsRetry() {
        val dir = temp.newFolder("vault-read-fault")
        val keys = TestKeys()
        val vault = AccountVault(FileVaultStore(dir), keys)
        val active = vault.login(0L, "10007", Channel.QR, byteArrayOf(9, 1, 2))
        val diskBefore = File(dir, "vault.bin").readBytes()

        // 冷启动遇到暂时不可读 IO 故障：禁止清库扫键，允许后续重试恢复
        var failRead = true
        val flakyStore = FileVaultStore(dir, beforeRead = {
            if (failRead) throw IOException("storage temporarily busy")
        })
        val holder = VaultHolder(flakyStore, keys)
        assertThrows(AccountUnavailableException::class.java) { holder.getOrInit() }
        // 主镜像与密钥别名均保持完好
        assertArrayEquals(diskBefore, File(dir, "vault.bin").readBytes())
        assertEquals(setOf(KEY_PREFIX + active.generation), keys.aliases())

        // 读取恢复后重试成功还原原活动会话
        failRead = false
        val recovered = holder.getOrInit()
        assertEquals(active, recovered.pointer())
        assertTrue(recovered.withSession(active) { bytes ->
            assertArrayEquals(byteArrayOf(9, 1, 2), bytes)
        })
    }

    @Test fun unreadablePathReportsReadExceptionWithoutMutatingDisk() {
        val blockerFile = temp.newFile("not-a-directory")
        val store = FileVaultStore(blockerFile)
        assertThrows(VaultReadException::class.java) { store.read() }
    }

    @Test fun orphanKeySweepFailureOnStartupDoesNotResetValidMainImage() {
        val dir = temp.newFolder("vault-sweep-fault")
        val backingKeys = TestKeys()
        val initialVault = AccountVault(FileVaultStore(dir), backingKeys)
        val active = initialVault.login(0L, "10008", Channel.QR, byteArrayOf(7, 7, 7))
        // 制造一个孤儿别名，并让清扫删除该别名时抛安全异常
        backingKeys.create(KEY_PREFIX + 99L)
        val diskBefore = File(dir, "vault.bin").readBytes()

        val failingSweepKeys = object : KeyProvider {
            override fun create(alias: String): SecretKey = backingKeys.create(alias)
            override fun find(alias: String): SecretKey? = backingKeys.find(alias)
            override fun aliases(): Set<String> = backingKeys.aliases()
            override fun destroy(alias: String) {
                throw GeneralSecurityException("keystore delete busy")
            }
        }

        val holder = VaultHolder(FileVaultStore(dir), failingSweepKeys)
        val restored = holder.getOrInit()
        assertEquals(active, restored.pointer())
        assertArrayEquals(diskBefore, File(dir, "vault.bin").readBytes())
        assertTrue(restored.withSession(active) { bytes ->
            assertArrayEquals(byteArrayOf(7, 7, 7), bytes)
        })
    }

    @Test fun corruptedCrcRecoveryPreventsSameAccountReloginFromSeeingOldHistory() {
        val appRoot = temp.newFolder("app-root")
        val vaultDir = File(appRoot, "account")
        val filesRoot = File(appRoot, "files")
        val keys = TestKeys()

        fun partitionDir(scope: AccountScope): File {
            val digest = MessageDigest.getInstance("SHA-256").digest(scope.accountKey.toByteArray())
            val key = digest.joinToString("") { "%02x".format(it) } + "-" + scope.generation
            return File(filesRoot, "accounts/$key")
        }

        // 1. 账号 A 首登为 1 代，写入一条本地播放历史后进程退出
        val firstVault = AccountVault(FileVaultStore(vaultDir), keys)
        val firstActive = firstVault.login(0L, "10009", Channel.QR, byteArrayOf(1, 2, 3))
        assertEquals(1L, firstActive.generation)
        val scope1 = AccountScope("10009", firstActive.generation)
        val history1 = HistoryStore(File(partitionDir(scope1), "history"), scope1)
        assertTrue(
            history1.record(
                scope1,
                HistoryEntry(
                    trackId = 42L,
                    mediaId = "42",
                    title = "旧代历史曲目",
                    playedAtMs = 1_000L,
                    entryId = UUID.randomUUID()
                )
            )
        )
        assertEquals(1, history1.snapshot(scope1).entries.size)

        // 2. 破坏主文件 vault.bin 的 CRC 校验字节
        val vaultFile = File(vaultDir, "vault.bin")
        val raw = vaultFile.readBytes()
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0x01).toByte()
        vaultFile.writeBytes(raw)

        // 3. 冷启恢复：单调推进代次并触发残留分区隔离回调；本用例刻意保留旧历史目录在位以验证跨代隔离
        var recoveryCalled = false
        val holder = VaultHolder(FileVaultStore(vaultDir), keys) {
            recoveryCalled = true
        }
        val recoveredVault = holder.getOrInit()
        assertTrue(recoveryCalled)
        assertEquals(State.INACTIVE, recoveredVault.pointer().state)
        assertTrue(recoveredVault.pointer().generation > 1L)
        assertTrue(keys.aliases().isEmpty())

        // 4. 同号 A 重登：保留旧历史文件在位，验证新代次不复用 1 代分区且看不到旧代历史记录
        val oldHistoryDir = File(partitionDir(scope1), "history")
        assertTrue(oldHistoryDir.exists() && oldHistoryDir.listFiles().orEmpty().isNotEmpty())
        assertEquals(1, HistoryStore(oldHistoryDir, scope1).snapshot(scope1).entries.size)

        val reloginActive = recoveredVault.login(
            recoveredVault.pointer().generation,
            "10009",
            Channel.QR,
            byteArrayOf(4, 5, 6)
        )
        assertTrue(reloginActive.generation > 1L)
        val scopeNew = AccountScope("10009", reloginActive.generation)
        assertNotEquals(partitionDir(scope1), partitionDir(scopeNew))
        val historyNew = HistoryStore(File(partitionDir(scopeNew), "history"), scopeNew)
        assertTrue(historyNew.snapshot(scopeNew).entries.isEmpty())
        // 旧历史文件仍在原目录时，跨代次读取旧目录也绝不暴露旧记录
        assertTrue(HistoryStore(oldHistoryDir, scopeNew).snapshot(scopeNew).entries.isEmpty())
    }

    @Test fun dualWriteFailureDuringCrcRecoveryPreservesCorruptedMainAndBlocksGen1Reuse() {
        val appRoot = temp.newFolder("app-root-dual-fail")
        val vaultDir = File(appRoot, "account")
        val filesRoot = File(appRoot, "files")
        val keys = TestKeys()

        fun partitionDir(scope: AccountScope): File {
            val digest = MessageDigest.getInstance("SHA-256").digest(scope.accountKey.toByteArray())
            val key = digest.joinToString("") { "%02x".format(it) } + "-" + scope.generation
            return File(filesRoot, "accounts/$key")
        }

        // 1. 模拟升级前已有账号 A 的 1 代历史且尚无 vault.floor
        val firstVault = AccountVault(FileVaultStore(vaultDir), keys)
        val firstActive = firstVault.login(0L, "10010", Channel.QR, byteArrayOf(1, 2, 3))
        assertEquals(1L, firstActive.generation)
        val scope1 = AccountScope("10010", firstActive.generation)
        val oldHistoryDir = File(partitionDir(scope1), "history")
        val history1 = HistoryStore(oldHistoryDir, scope1)
        assertTrue(
            history1.record(
                scope1,
                HistoryEntry(
                    trackId = 100L,
                    mediaId = "100",
                    title = "升级前 1 代历史",
                    playedAtMs = 2_000L,
                    entryId = UUID.randomUUID()
                )
            )
        )
        val floorFile = File(vaultDir, "vault.floor")
        floorFile.delete()
        assertFalse(floorFile.exists())

        // 2. 破坏主文件 vault.bin 的 CRC 校验字节
        val vaultFile = File(vaultDir, "vault.bin")
        val corruptedBytes = vaultFile.readBytes().apply {
            this[lastIndex] = (this[lastIndex].toInt() xor 0x01).toByte()
        }
        vaultFile.writeBytes(corruptedBytes)

        // 3. 模拟磁盘满：高水位与恢复镜像双写均失败
        var recoveryCalled = false
        val diskFullStore = FileVaultStore(
            directory = vaultDir,
            beforePublish = { throw IOException("No space left on device") },
            beforeFloorPublish = { throw IOException("No space left on device") }
        )
        val failingHolder = VaultHolder(diskFullStore, keys) {
            recoveryCalled = true
        }
        assertThrows(AccountUnavailableException::class.java) { failingHolder.getOrInit() }

        // 恢复失败时必须保留损坏主文件、不得清旧别名、不得误报恢复完成，临时文件须清理
        assertFalse(recoveryCalled)
        assertTrue(vaultFile.exists())
        assertArrayEquals(corruptedBytes, vaultFile.readBytes())
        assertFalse(floorFile.exists())
        assertFalse(File(vaultDir, "vault.tmp").exists())
        assertFalse(File(vaultDir, "vault.floor.tmp").exists())
        assertEquals(setOf(KEY_PREFIX + 1L), keys.aliases())

        // 4. 释放空间后重开（刻意保留旧历史文件在位），应识别残留损坏并单调推进代次，而非误判首次安装
        val reopenedHolder = VaultHolder(FileVaultStore(vaultDir), keys) {
            recoveryCalled = true
        }
        val recoveredVault = reopenedHolder.getOrInit()
        assertTrue(recoveryCalled)
        assertEquals(State.INACTIVE, recoveredVault.pointer().state)
        assertTrue(recoveredVault.pointer().generation > 1L)
        assertTrue(keys.aliases().isEmpty())
        assertTrue(floorFile.exists())

        // 5. 同号 A 重登：保留旧历史文件在位，验证新代次不复用 1 代分区、看不到旧代历史记录
        assertTrue(oldHistoryDir.exists() && oldHistoryDir.listFiles().orEmpty().isNotEmpty())
        assertEquals(1, HistoryStore(oldHistoryDir, scope1).snapshot(scope1).entries.size)

        val reloginActive = recoveredVault.login(
            recoveredVault.pointer().generation,
            "10010",
            Channel.QR,
            byteArrayOf(7, 8, 9)
        )
        assertTrue(reloginActive.generation > 1L)
        val scopeNew = AccountScope("10010", reloginActive.generation)
        assertNotEquals(partitionDir(scope1), partitionDir(scopeNew))
        assertTrue(HistoryStore(File(partitionDir(scopeNew), "history"), scopeNew).snapshot(scopeNew).entries.isEmpty())
        assertTrue(HistoryStore(oldHistoryDir, scopeNew).snapshot(scopeNew).entries.isEmpty())
    }

    @Test fun missingMainFileWithoutFloorChecksResidualAliasesBeforeOpeningLogin() {
        val appRoot = temp.newFolder("app-root-missing-main")
        val vaultDir = File(appRoot, "account")
        val filesRoot = File(appRoot, "files")
        val backingKeys = TestKeys()

        fun partitionDir(scope: AccountScope): File {
            val digest = MessageDigest.getInstance("SHA-256").digest(scope.accountKey.toByteArray())
            val key = digest.joinToString("") { "%02x".format(it) } + "-" + scope.generation
            return File(filesRoot, "accounts/$key")
        }

        // 1. 账号 A 登录为 1 代并落盘历史，随后主文件与高水位同时缺失，但残留 1 代别名仍在密钥库
        val firstVault = AccountVault(FileVaultStore(vaultDir), backingKeys)
        val firstActive = firstVault.login(0L, "10011", Channel.QR, byteArrayOf(3, 2, 1))
        val scope1 = AccountScope("10011", firstActive.generation)
        val oldHistoryDir = File(partitionDir(scope1), "history")
        assertTrue(
            HistoryStore(oldHistoryDir, scope1).record(
                scope1,
                HistoryEntry(
                    trackId = 101L,
                    mediaId = "101",
                    title = "缺失主文件时的残留 1 代历史",
                    playedAtMs = 3_000L,
                    entryId = UUID.randomUUID()
                )
            )
        )
        assertTrue(File(vaultDir, "vault.bin").delete())
        File(vaultDir, "vault.floor").delete()
        assertFalse(File(vaultDir, "vault.bin").exists())
        assertFalse(File(vaultDir, "vault.floor").exists())
        assertEquals(setOf(KEY_PREFIX + 1L), backingKeys.aliases())

        // 2. 若核对别名时密钥库暂时不可用，禁止开放 0 代登录或清键
        var failAliases = true
        val flakyKeys = object : KeyProvider {
            override fun create(alias: String): SecretKey = backingKeys.create(alias)
            override fun find(alias: String): SecretKey? = backingKeys.find(alias)
            override fun aliases(): Set<String> {
                if (failAliases) throw GeneralSecurityException("keystore temporarily unavailable")
                return backingKeys.aliases()
            }
            override fun destroy(alias: String) = backingKeys.destroy(alias)
        }
        var recoveryCalled = false
        val holder = VaultHolder(FileVaultStore(vaultDir), flakyKeys) {
            recoveryCalled = true
        }
        assertThrows(AccountUnavailableException::class.java) { holder.getOrInit() }
        assertFalse(recoveryCalled)
        assertEquals(setOf(KEY_PREFIX + 1L), backingKeys.aliases())

        // 3. 别名可读后检测到残留 1 代别名，触发单调恢复推进代次并清扫旧别名，不复用 1 代分区
        failAliases = false
        val recoveredVault = holder.getOrInit()
        assertTrue(recoveryCalled)
        assertEquals(State.INACTIVE, recoveredVault.pointer().state)
        assertTrue(recoveredVault.pointer().generation > 1L)
        assertTrue(backingKeys.aliases().isEmpty())

        val reloginActive = recoveredVault.login(
            recoveredVault.pointer().generation,
            "10011",
            Channel.QR,
            byteArrayOf(6, 5, 4)
        )
        assertTrue(reloginActive.generation > 1L)
        val scopeNew = AccountScope("10011", reloginActive.generation)
        assertNotEquals(partitionDir(scope1), partitionDir(scopeNew))
        assertEquals(1, HistoryStore(oldHistoryDir, scope1).snapshot(scope1).entries.size)
        assertTrue(HistoryStore(File(partitionDir(scopeNew), "history"), scopeNew).snapshot(scopeNew).entries.isEmpty())
        assertTrue(HistoryStore(oldHistoryDir, scopeNew).snapshot(scopeNew).entries.isEmpty())
    }

    @Test fun keyProviderCreationFailureAtStartupIsRetryableAndRestoresOriginalGeneration() = runTest {
        val dir = temp.newFolder("vault-keystore-retry")
        val backingKeys = TestKeys()
        val initialVault = AccountVault(FileVaultStore(dir), backingKeys)
        val sessionBytes = encodeStoredSession(
            Session(
                musicid = 10012L,
                musickey = "synthetic_startup_retry_key",
                str_musicid = "10012",
                encryptUin = "enc_10012",
                loginType = 2
            ),
            nickname = "冷启重试用户"
        )
        val active = initialVault.login(0L, "10012", Channel.QR, sessionBytes)
        assertEquals(1L, active.generation)
        val vaultFile = File(dir, "vault.bin")
        val diskBefore = vaultFile.readBytes()

        // 1. 首次启动构造/加载密钥提供者暂时抛错：不得逃出 createInternal，也不得改动原镜像与别名
        var createAttempts = 0
        var recoveryCalled = false
        val runtime = AccountRuntime.createInternal(
            store = FileVaultStore(dir),
            keysFactory = {
                createAttempts++
                if (createAttempts == 1) {
                    throw GeneralSecurityException("AndroidKeyStore temporarily unavailable")
                }
                backingKeys
            },
            workerScope = this,
            onCorruptedRecovery = { recoveryCalled = true }
        )
        assertEquals(1, createAttempts)
        assertFalse(recoveryCalled)
        assertArrayEquals(diskBefore, vaultFile.readBytes())
        assertEquals(setOf(KEY_PREFIX + 1L), backingKeys.aliases())

        // 2. 再次访问时重试创建密钥提供者成功，原镜像、原别名与原代会话完好恢复
        val snapshot = requireNotNull(runtime.accounts.current())
        assertEquals(2, createAttempts)
        assertFalse(recoveryCalled)
        assertEquals(AccountScope("10012", 1L), snapshot.scope)
        assertEquals("冷启重试用户", snapshot.nickname)
        assertArrayEquals(diskBefore, vaultFile.readBytes())
        assertEquals(setOf(KEY_PREFIX + 1L), backingKeys.aliases())

        // 3. 验证 AndroidKeys 自身密钥库首次加载失败后不缓存失败状态，重试后可成功加载
        var loadAttempts = 0
        val androidKeys = AndroidKeys {
            loadAttempts++
            if (loadAttempts == 1) {
                throw GeneralSecurityException("KeyStore load transient failure")
            }
            KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        }
        assertEquals(0, loadAttempts)
        assertThrows(GeneralSecurityException::class.java) { androidKeys.aliases() }
        assertEquals(1, loadAttempts)
        assertTrue(androidKeys.aliases().isEmpty())
        assertEquals(2, loadAttempts)
        // 已成功后命中缓存，不再重复加载
        assertTrue(androidKeys.aliases().isEmpty())
        assertEquals(2, loadAttempts)
    }
}
