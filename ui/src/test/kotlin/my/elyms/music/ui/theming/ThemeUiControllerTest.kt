package my.elyms.music.ui.theming

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThemeUiControllerTest {
    private class FakeThemeConfigPort(var saved: ThemeConfig = ThemeConfig()) : ThemeConfigPort {
        var fail = false
        override fun read() = saved
        override fun write(config: ThemeConfig): Boolean {
            if (fail) return false
            saved = config
            return true
        }
    }

    @Test
    fun onlyAvailablePacksHaveAnActivatableId() {
        assertEquals(
            listOf(ThemePack.Available(ThemeId.ASTRAL), ThemePack.Available(ThemeId.FOLIO), ThemePack.Future),
            themePacks,
        )
        assertEquals("柔光留声册", ThemeId.FOLIO.displayName)
        assertEquals("空想故知 · 溯星澜", ThemeId.ASTRAL.displayName)
    }

    @Test
    fun activatesAndRestoresCurrentTheme() = runTest {
        val fake = FakeThemeConfigPort()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = ThemeUiController(fake, this, dispatcher)
        advanceUntilIdle()
        assertEquals(ThemeId.FOLIO, controller.state.value.currentTheme)
        controller.activate(ThemeId.ASTRAL)
        advanceUntilIdle()
        assertEquals(ThemeId.ASTRAL, controller.state.value.currentTheme)
        assertEquals(ThemeId.ASTRAL, fake.saved.currentThemeId)
        val restored = ThemeUiController(fake, this, dispatcher)
        advanceUntilIdle()
        assertEquals(controller.state.value, restored.state.value)
    }

    @Test
    fun editsQueuedDuringLoadPreserveInactiveThemeAndAllOtherFields() = runTest {
        val initial = ThemeConfig(ThemeId.ASTRAL, folio = FolioConfig(AuraIntensity.WEAK))
        val fake = FakeThemeConfigPort(initial)
        val controller = ThemeUiController(fake, this, StandardTestDispatcher(testScheduler))
        controller.setVariant(AstralVariant.DAWN)
        controller.setEffect(AstralEffect.RIBBON, false)
        controller.setEffect(AstralEffect.PETAL, false)
        controller.setChibiMotion(false)
        advanceUntilIdle()
        val expected = initial.copy(
            astral = AstralConfig(AstralVariant.DAWN, AstralFx(true, false, true, false), chibiMotion = false),
        )
        assertEquals(expected, fake.saved)
        assertEquals(expected, controller.state.value.config)
        controller.setAuraIntensity(AuraIntensity.STRONG)
        controller.activate(ThemeId.FOLIO)
        controller.setEffect(AstralEffect.SCENE, false)
        controller.setEffect(AstralEffect.DUST, false)
        advanceUntilIdle()
        val state = controller.state.value
        assertEquals(ThemeId.FOLIO, state.currentTheme)
        assertEquals(AuraIntensity.STRONG, state.config.folio.auraIntensity)
        assertEquals(AstralFx(false, false, false, false), state.config.astral.fx)
        for (effect in AstralEffect.entries) assertFalse(state.enabled(effect))
        assertEquals(state.config, fake.saved)
    }

    @Test
    fun failedWriteKeepsLastSavedSelectionAndRetryClearsError() = runTest {
        val fake = FakeThemeConfigPort().apply { fail = true }
        val controller = ThemeUiController(fake, this, StandardTestDispatcher(testScheduler))
        controller.activate(ThemeId.ASTRAL)
        advanceUntilIdle()
        assertTrue(controller.state.value.saveFailed)
        assertEquals(ThemeId.FOLIO, controller.state.value.currentTheme)
        assertEquals(ThemeConfig(), fake.saved)
        fake.fail = false
        controller.activate(ThemeId.ASTRAL)
        advanceUntilIdle()
        assertFalse(controller.state.value.saveFailed)
        assertEquals(ThemeId.ASTRAL, controller.state.value.currentTheme)
    }

    @Test
    fun backgroundStoreMutationsPreserveCrossThemeOverridesAndRestoreCleanly() = runTest {
        val fake = FakeThemeConfigPort()
        val controller = ThemeUiController(fake, this, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        val globalBg = BgConfig(
            mode = BgMode.CUSTOM,
            fileName = "bg_global.webp",
            scale = 1.35f,
            posX = 4f,
            posY = -6f,
            manualDim = 25f,
            blurDp = 8f,
            lumMetrics = LumMetrics(0.873f, 0.811f, 0.917f, 0.56f),
        )
        val astralBg = BgConfig(
            mode = BgMode.CUSTOM,
            fileName = "bg_theme_elyms_astral.webp",
            scale = 1.10f,
        )
        var committedStore: BackgroundStore? = null
        controller.setGlobalBackground(globalBg) { committedStore = it }
        controller.setThemeBackgroundOverride(ThemeId.ASTRAL, astralBg)
        advanceUntilIdle()

        assertEquals(globalBg, controller.state.value.config.backgroundStore.global)
        assertEquals(astralBg, controller.state.value.config.backgroundStore.overrides[ThemeId.ASTRAL.id])
        assertEquals(globalBg, committedStore?.global)

        // 单主题恢复默认：当全局仍为自定义时，为当前主题写显式 BgMode.THEME 屏蔽全局图，且绝不清空全局底图
        controller.restoreBackgroundDefault(BackgroundEditScope.THEME_OVERRIDE, ThemeId.ASTRAL)
        advanceUntilIdle()
        assertEquals(globalBg, controller.state.value.config.backgroundStore.global)
        assertEquals(BgConfig(mode = BgMode.THEME), controller.state.value.config.backgroundStore.overrides[ThemeId.ASTRAL.id])

        // 全局恢复默认：仅重置 global，不覆写单主题独立覆盖
        controller.setThemeBackgroundOverride(ThemeId.FOLIO, astralBg.copy(fileName = "bg_theme_lumiere_folio.webp"))
        controller.restoreBackgroundDefault(BackgroundEditScope.GLOBAL, ThemeId.FOLIO)
        advanceUntilIdle()
        assertEquals(BgConfig(mode = BgMode.THEME), controller.state.value.config.backgroundStore.global)
        assertEquals("bg_theme_lumiere_folio.webp", controller.state.value.config.backgroundStore.overrides[ThemeId.FOLIO.id]?.fileName)

        // 当全局已是 THEME 时，单主题恢复默认直接移除覆盖键
        controller.restoreBackgroundDefault(BackgroundEditScope.THEME_OVERRIDE, ThemeId.FOLIO)
        advanceUntilIdle()
        assertNull(controller.state.value.config.backgroundStore.overrides[ThemeId.FOLIO.id])
    }
}
