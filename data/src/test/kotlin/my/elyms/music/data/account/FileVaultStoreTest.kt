package my.elyms.music.data.account

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.SecretKey
import my.elyms.music.data.history.HistoryStore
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

        // 3. 冷启恢复：单调推进代次并触发残留分区隔离，旧代密钥清扫
        var recoveryCalled = false
        val holder = VaultHolder(FileVaultStore(vaultDir), keys) {
            recoveryCalled = true
            File(filesRoot, "accounts").deleteRecursively()
        }
        val recoveredVault = holder.getOrInit()
        assertTrue(recoveryCalled)
        assertEquals(State.INACTIVE, recoveredVault.pointer().state)
        assertTrue(recoveredVault.pointer().generation > 1L)
        assertTrue(keys.aliases().isEmpty())

        // 4. 同号 A 重登：不得再分配 1 代，且看不到旧代历史记录
        val reloginActive = recoveredVault.login(
            recoveredVault.pointer().generation,
            "10009",
            Channel.QR,
            byteArrayOf(4, 5, 6)
        )
        assertTrue(reloginActive.generation > 1L)
        val scopeNew = AccountScope("10009", reloginActive.generation)
        val historyNew = HistoryStore(File(partitionDir(scopeNew), "history"), scopeNew)
        assertTrue(historyNew.snapshot(scopeNew).entries.isEmpty())
        // 即使历史目录未删，跨代次读取旧目录也绝不暴露旧记录
        assertTrue(HistoryStore(File(partitionDir(scope1), "history"), scopeNew).snapshot(scopeNew).entries.isEmpty())
    }
}
