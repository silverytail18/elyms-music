package my.elyms.music.data.account

import java.io.File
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
        assertEquals(listOf("vault.bin"), dir.list()?.sorted())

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

    @Test fun corruptedOrTruncatedFilesFallBackToEmptyAndCanBeReplaced() {
        val dir = temp.newFolder("vault-corrupt")
        val keys = TestKeys()
        val store = FileVaultStore(dir)
        val vault = AccountVault(store, keys)
        vault.login(0L, "10002", Channel.QR, byteArrayOf(1, 2, 3))

        val file = File(dir, "vault.bin")
        val original = file.readBytes()
        assertTrue(original.size > 16)

        val badMagic = original.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        val badCrc = original.copyOf().apply { this[original.lastIndex] = (this[original.lastIndex].toInt() xor 1).toByte() }
        val truncated = original.copyOf(10)
        val trailing = original + byteArrayOf(0x7F)

        for (damaged in listOf(badMagic, badCrc, truncated, trailing)) {
            file.writeBytes(damaged)
            val recovered = FileVaultStore(dir)
            val empty = recovered.read()
            assertEquals(VaultImage(), empty)

            // 损坏后重新登录可原子覆盖恢复正常落盘
            val freshKeys = TestKeys()
            val freshVault = AccountVault(recovered, freshKeys)
            val next = freshVault.login(0L, "10003", Channel.QR, byteArrayOf(5, 6))
            assertEquals(next, AccountVault(FileVaultStore(dir), freshKeys).pointer())
        }
    }

    @Test fun atomicReplacementPreservesPreviousImageOnFailureAndIgnoresOrphanTemp() {
        val dir = temp.newFolder("vault-atomic")
        val keys = TestKeys()
        var failPublish = false
        val store = FileVaultStore(dir) { check(!failPublish) }
        val vault = AccountVault(store, keys)
        val first = vault.login(0L, "10004", Channel.QR, byteArrayOf(4, 5))
        val diskBefore = File(dir, "vault.bin").readBytes()

        failPublish = true
        val candidate = byteArrayOf(6, 7)
        assertThrows(IllegalStateException::class.java) {
            vault.login(1L, "10005", Channel.QR, candidate)
        }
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

    @Test fun unwritableDirectoryFailsWithoutMutatingInMemoryState() {
        val blockerFile = temp.newFile("not-a-directory")
        val store = FileVaultStore(blockerFile)
        assertEquals(VaultImage(), store.read())

        val keys = TestKeys()
        val vault = AccountVault(store, keys)
        assertThrows(Exception::class.java) {
            vault.login(0L, "10006", Channel.QR, byteArrayOf(3, 3))
        }
        assertEquals(VaultImage(), store.read())
        assertTrue(keys.aliases().isEmpty())
    }
}
