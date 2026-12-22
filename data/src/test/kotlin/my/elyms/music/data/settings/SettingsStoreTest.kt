package my.elyms.music.data.settings

import java.io.IOException
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CacheClearResult
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = AccountScope("local/one", 1)
    private val default = 2L shl 30
    private val max = 4L shl 30
    private fun store(owner: AccountScope = scope) =
        SettingsStore(temp.root, owner) { CacheClearResult.CLEARED }

    @Test fun defaultsAndBothEndpointsSurviveReopen() {
        assertEquals(default, store().cacheLimitBytes(scope))
        for (limit in listOf(1L, 3L shl 30, max)) {
            assertTrue(store().setCacheLimitBytes(scope, limit))
            assertEquals(limit, store().cacheLimitBytes(scope))
        }
    }

    @Test fun invalidLimitsNeverReplacePriorValue() {
        val settings = store()
        assertTrue(settings.setCacheLimitBytes(scope, max))
        for (limit in listOf(-1L, 0L, max + 1, Long.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { settings.setCacheLimitBytes(scope, limit) }
            assertEquals(max, store().cacheLimitBytes(scope))
        }
    }

    @Test fun damagedRecordsFallBackAndCanBeReplaced() {
        val settings = store()
        assertTrue(settings.setCacheLimitBytes(scope, max))
        val file = temp.root.walkTopDown().single { it.isFile }
        val original = file.readBytes()
        val flipped = original.clone().apply { this[15] = 1 }
        for (bad in listOf(flipped, original.copyOf(7), original.copyOf(original.size + 1))) {
            file.writeBytes(bad)
            assertEquals(default, store().cacheLimitBytes(scope))
            assertTrue(settings.setCacheLimitBytes(scope, max))
            assertEquals(max, store().cacheLimitBytes(scope))
        }
    }

    @Test fun writeFailureIsExplicit() {
        val settings = SettingsStore(temp.newFile(), scope) { CacheClearResult.CLEARED }
        assertFalse(settings.setCacheLimitBytes(scope, max))
    }

    @Test fun wrongOrDestroyedScopeCannotClearOrReviveSettings() {
        var calls = 0
        val settings = SettingsStore(temp.root, scope) { calls++; CacheClearResult.CLEARED }
        assertTrue(settings.setCacheLimitBytes(scope, max))
        for (other in listOf(scope.copy(generation = 2), scope.copy(accountKey = "other"))) {
            assertEquals(default, store(other).cacheLimitBytes(other))
            assertEquals(default, settings.cacheLimitBytes(other))
            assertFalse(settings.setCacheLimitBytes(other, 1))
            assertEquals(CacheClearResult.FAILED, settings.clearMediaCache(other))
        }
        assertTrue(settings.destroy())
        assertFalse(settings.setCacheLimitBytes(scope, 1))
        assertEquals(CacheClearResult.FAILED, settings.clearMediaCache(scope))
        assertEquals(0, calls)
        assertEquals(default, store().cacheLimitBytes(scope))
    }

    @Test fun clearPropagatesBusySuccessAndFailureWithoutResettingLimit() {
        var result: CacheClearResult? = null
        val settings = SettingsStore(temp.root, scope) { result ?: throw IOException() }
        assertTrue(settings.setCacheLimitBytes(scope, max))
        assertEquals(CacheClearResult.FAILED, settings.clearMediaCache(scope))
        for (expected in CacheClearResult.values()) {
            result = expected
            assertEquals(expected, settings.clearMediaCache(scope))
            assertEquals(max, settings.cacheLimitBytes(scope))
        }
    }
}
