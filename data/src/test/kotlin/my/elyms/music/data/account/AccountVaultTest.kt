package my.elyms.music.data.account

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.*
import org.junit.Test

internal class TestKeys : KeyProvider {
    private val entries = mutableMapOf<String, SecretKey>()
    override fun create(alias: String): SecretKey {
        check(alias !in entries)
        return KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { entries[alias] = it }
    }
    override fun find(alias: String) = entries[alias]
    override fun aliases() = entries.keys.toSet()
    override fun destroy(alias: String) { entries.remove(alias) }
}

class AccountVaultTest {
    private var fail = false
    private val store = MemoryStore { check(!fail) }
    private val keys = TestKeys()
    private val vault = AccountVault(store, keys)
    private fun login() = vault.login(vault.pointer().generation, "demo", Channel.QQ_OAUTH, byteArrayOf(1))

    @Test fun publicationFailurePreservesPreviousGeneration() {
        val original = login()
        val before = store.read()
        val candidate = byteArrayOf(2)
        fail = true
        assertThrows(IllegalStateException::class.java) {
            vault.login(1, "other", Channel.QR, candidate)
        }
        assertSame(before, store.read())
        assertEquals(setOf(KEY_PREFIX + 1), keys.aliases())
        assertArrayEquals(byteArrayOf(0), candidate)
        assertTrue(vault.withSession(original) { assertArrayEquals(byteArrayOf(1), it) })
    }

    @Test fun restartOnlyRestoresPointerAndSweepsOrphans() {
        val first = login()
        val orphan = store.read().rows.single()
        val second = login()
        assertEquals(2L, second.generation)
        assertNull(keys.find(orphan.alias))
        keys.create(KEY_PREFIX + 3)
        store.transaction { it.copy(rows = it.rows + orphan) }
        val restored = AccountVault(store, keys)
        assertEquals(second, restored.pointer())
        assertEquals(1, store.read().rows.size)
        assertEquals(setOf(KEY_PREFIX + 2), keys.aliases())
        assertFalse(restored.withSession(first) { fail() })
        var retained: ByteArray? = null
        assertTrue(restored.withSession(second) { retained = it })
        assertArrayEquals(byteArrayOf(0), retained)
    }

    @Test fun alteredBindingOrTagFailsAuthentication() {
        val active = login()
        val row = store.read().rows.single()
        val key = keys.find(row.alias)!!
        assertEquals(12, row.iv.size)
        assertEquals(16, row.tag.size)
        assertThrows(java.security.GeneralSecurityException::class.java) {
            unseal(active.copy(channel = Channel.QR), row, key)
        }
        row.tag[0] = (row.tag[0].toInt() xor 1).toByte()
        assertThrows(java.security.GeneralSecurityException::class.java) { AccountVault(store, keys) }
    }

    @Test fun concurrentDemandRotatesOnce() {
        val active = login()
        assertNull(vault.refresh(active, 300_000) { error("too early") })
        val calls = AtomicInteger()
        val pool = Executors.newFixedThreadPool(8)
        val ready = CountDownLatch(8)
        try {
            val results = List(8) {
                pool.submit<Active?> {
                    ready.countDown()
                    check(ready.await(5, TimeUnit.SECONDS))
                    vault.refresh(active, 100) {
                        calls.incrementAndGet()
                        byteArrayOf(2)
                    }
                }
            }.map { it.get(5, TimeUnit.SECONDS) }
            val updated = active.copy(revision = 2)
            assertEquals(setOf(updated), results.filterNotNull().toSet())
            assertEquals(1, calls.get())
            assertEquals(updated, AccountVault(store, keys).pointer())
            assertTrue(vault.withSession(updated) { assertArrayEquals(byteArrayOf(2), it) })
            assertNull(vault.refresh(active, 0) { error("stale") })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun logoutWinsOverDelayedRefresh() {
        val active = login()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val replacement = byteArrayOf(3)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val result = pool.submit<Active?> {
                vault.refresh(active, 1) {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    replacement
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(vault.logout(1))
            release.countDown()
            assertNull(result.get(5, TimeUnit.SECONDS))
            assertArrayEquals(byteArrayOf(0), replacement)
            assertTrue(keys.aliases().isEmpty())
            assertTrue(store.read().rows.isEmpty())
            assertEquals(Active(generation = 2), AccountVault(store, keys).pointer())
            assertFalse(vault.withSession(active) { fail() })
            assertEquals(3L, login().generation)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}
