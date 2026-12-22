package my.elyms.music.ui.settings

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AccountSnapshot
import my.elyms.music.domain.SettingsPort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiStateTest {

    @Test
    fun binaryGiBFormattingAndOptionMatchingFollowP12Contract() {
        assertEquals(1_073_741_824L, BYTES_PER_GIB)
        assertEquals(listOf(1, 2, 3, 4), CACHE_LIMIT_OPTIONS_GIB)
        assertEquals(2L * BYTES_PER_GIB, SettingsPort.DEFAULT_BYTES)
        assertEquals(4L * BYTES_PER_GIB, SettingsPort.MAX_BYTES)

        assertEquals("1 GiB", formatCacheLimitGiB(cacheLimitBytesForGiB(1)))
        assertEquals("2 GiB", formatCacheLimitGiB(cacheLimitBytesForGiB(2)))
        assertEquals("3 GiB", formatCacheLimitGiB(cacheLimitBytesForGiB(3)))
        assertEquals("4 GiB", formatCacheLimitGiB(cacheLimitBytesForGiB(4)))
        assertEquals("1.50 GiB", formatCacheLimitGiB(BYTES_PER_GIB + BYTES_PER_GIB / 2))
        assertEquals("0 GiB", formatCacheLimitGiB(0L))

        assertEquals(1, resolveCacheLimitOptionGiB(1L * BYTES_PER_GIB))
        assertEquals(2, resolveCacheLimitOptionGiB(2L * BYTES_PER_GIB))
        assertEquals(3, resolveCacheLimitOptionGiB(3L * BYTES_PER_GIB))
        assertEquals(4, resolveCacheLimitOptionGiB(4L * BYTES_PER_GIB))
        assertNull(resolveCacheLimitOptionGiB(BYTES_PER_GIB + 512L))
        assertNull(resolveCacheLimitOptionGiB(5L * BYTES_PER_GIB))
    }

    @Test
    fun resolveScopedSettingsUiStateShieldsStaleScopeOnFirstFrame() {
        val oldScope = AccountScope("user-1", 1L)
        val newScope = AccountScope("user-1", 2L)
        val staleState = SettingsUiState(
            activeScope = oldScope,
            content = SettingsContentState.Ready(
                scope = oldScope,
                cache = CacheUiState(limitBytes = 4L * BYTES_PER_GIB),
                account = AccountUiState.LoggedOut,
            ),
        )

        val resolved = resolveScopedSettingsUiState(expectedScope = newScope, state = staleState)
        assertEquals(newScope, resolved.activeScope)
        assertTrue(resolved.content is SettingsContentState.Loading)
        assertEquals(newScope, resolved.content.scope)
    }

    @Test
    fun p5LogoutCopyAndCacheEffectNoteCoverRequiredContractPoints() {
        val requiredP5Items = listOf("旧代凭据", "私有数据", "缓存", "设置", "历史", "队列断点")
        for (item in requiredP5Items) {
            assertTrue("P5 确认文案缺少：$item", P5_LOGOUT_CONFIRM_MESSAGE.contains(item))
        }

        assertTrue(CACHE_LIMIT_EFFECT_NOTE.contains("后续新建"))
        assertTrue(CACHE_LIMIT_EFFECT_NOTE.contains("已开库"))
        assertTrue(CACHE_LIMIT_EFFECT_NOTE.contains("沿用原值"))
    }

    @Test
    fun aboutCatalogMatchesProjectLicenseAndVersionCatalog() {
        assertEquals("Elyms Music", SettingsAboutCatalog.APP_NAME)
        assertEquals("GPL-3.0-or-later", SettingsAboutCatalog.APP_LICENSE_SPDX)
        assertEquals("0.1.0 (1)", SettingsAboutCatalog.formatVersion("0.1.0", 1))
        assertTrue(SettingsAboutCatalog.APP_LICENSE_HIGHLIGHTS.isNotEmpty())

        val items = SettingsAboutCatalog.THIRD_PARTY_LICENSES
        val qmApi = items.first { it.name.contains("qm-api-rs") }
        assertEquals("GPL-3.0-or-later", qmApi.license)
        assertTrue(qmApi.version.contains("9ee79d074bd17cc7c4b4057027a11b975f66ae9d"))

        val media3 = items.first { it.name.contains("Media3") }
        assertEquals("1.5.1", media3.version)
        assertEquals("Apache-2.0", media3.license)

        val compose = items.first { it.name.contains("Compose") }
        assertTrue(compose.version.contains("2024.12.01"))
        assertEquals("Apache-2.0", compose.license)

        val kotlin = items.first { it.name.contains("Kotlin") }
        assertTrue(kotlin.version.contains("2.0.21"))
        assertTrue(kotlin.version.contains("1.9.0"))
        assertTrue(kotlin.version.contains("1.7.3"))

        val okhttp = items.first { it.name.contains("OkHttp") }
        assertEquals("4.12.0", okhttp.version)
    }

    @Test
    fun mapAccountSnapshotTreatsNullAndGuestScopeAsLoggedOut() {
        assertEquals(AccountUiState.LoggedOut, mapAccountSnapshot(null))
        assertEquals(
            AccountUiState.LoggedOut,
            mapAccountSnapshot(AccountSnapshot(GUEST_ACCOUNT_SCOPE, "访客")),
        )
        assertEquals(
            AccountUiState.LoggedOut,
            mapAccountSnapshot(AccountSnapshot(AccountScope("guest", 0L), "任意访客名")),
        )

        val realSnapshot = AccountSnapshot(AccountScope("user-1", 1L), "银拾")
        val mapped = mapAccountSnapshot(realSnapshot) as AccountUiState.LoggedIn
        assertEquals(realSnapshot, mapped.snapshot)
        assertEquals("银拾", mapped.displayNickname)
    }
}
