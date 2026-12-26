package my.elyms.music.ui.theme.background

import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.LumMetrics
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.AstralDawnPalette
import my.elyms.music.ui.theme.AstralNocturnePalette
import my.elyms.music.ui.theme.ElymsColors
import my.elyms.music.ui.theme.astral.shouldRenderBuiltInAstralScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomBackgroundTest {

    @Test
    fun srgbLinearizationAndThreeZoneLuminanceSamplingMatchWcag21() {
        assertEquals(0.0, CustomBackgroundGuardrail.linearizeSrgbChannel(0.0), 1e-6)
        assertEquals(0.04045 / 12.92, CustomBackgroundGuardrail.linearizeSrgbChannel(0.04045), 1e-6)
        assertEquals(1.0, CustomBackgroundGuardrail.linearizeSrgbChannel(1.0), 1e-6)
        assertEquals(0.0, CustomBackgroundGuardrail.srgbPixelLuminance(0xFF000000.toInt()), 1e-6)
        assertEquals(1.0, CustomBackgroundGuardrail.srgbPixelLuminance(0xFFFFFFFF.toInt()), 1e-6)
        // WCAG 2.1 三基色权重核对
        assertEquals(0.2126, CustomBackgroundGuardrail.srgbPixelLuminance(0xFFFF0000.toInt()), 1e-4)
        assertEquals(0.7152, CustomBackgroundGuardrail.srgbPixelLuminance(0xFF00FF00.toInt()), 1e-4)
        assertEquals(0.0722, CustomBackgroundGuardrail.srgbPixelLuminance(0xFF0000FF.toInt()), 1e-4)

        // 构造 10×100 分带图：顶部 0–18% 纯黑，中段 18–55% 纯绿（L≈0.7152），底部 55–100% 纯白（L=1.0）
        val w = 10
        val h = 100
        val pixels = IntArray(w * h) { idx ->
            val y = idx / w
            when {
                y < 18 -> 0xFF000000.toInt()
                y < 55 -> 0xFF00FF00.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
        }
        val metrics = CustomBackgroundGuardrail.analyzeThreeZoneLuminance(pixels, w, h)
        assertEquals(0.0f, metrics.lumTop, 1e-4f)
        assertEquals(1.0f, metrics.lumBot, 1e-4f)
        val expectedMean = (0.18 * 0.0 + 0.37 * 0.7152 + 0.45 * 1.0).toFloat()
        assertEquals(expectedMean, metrics.lumMean, 1e-3f)
        assertEquals(0.56f, metrics.floorDim, 1e-4f)
    }

    @Test
    fun alphaFloorMappingIsMonotonicAndHitsAllThreeSpecAnchorsExactly() {
        // 规格三锚点精确命中：深色夜景 18%、中调黄昏 28%、高亮雪原 56%
        assertEquals(0.18f, CustomBackgroundGuardrail.computeFloorDim(0.000f), 1e-5f)
        assertEquals(0.18f, CustomBackgroundGuardrail.computeFloorDim(0.016f), 1e-5f)
        assertEquals(0.28f, CustomBackgroundGuardrail.computeFloorDim(0.082f), 1e-5f)
        assertEquals(0.56f, CustomBackgroundGuardrail.computeFloorDim(0.917f), 1e-5f)
        assertEquals(0.56f, CustomBackgroundGuardrail.computeFloorDim(1.000f), 1e-5f)

        // 全域 [0, 1] 严格单调非降且锁定在 [0.18, 0.56]
        var prevFloor = 0f
        var prevZoneBot = 0f
        for (i in 0..1000) {
            val lBot = i / 1000f
            val floor = CustomBackgroundGuardrail.computeFloorDim(lBot)
            val zones = CustomBackgroundGuardrail.computeZoneProtection(
                lumTop = lBot,
                lumMean = lBot,
                lumBot = lBot,
                floorDim = floor,
            )
            assertTrue("floor=$floor out of [0.18, 0.56] at L=$lBot", floor in 0.18f..0.56f)
            assertTrue("floor non-monotonic at L=$lBot: $floor < $prevFloor", floor >= prevFloor - 1e-6f)
            assertTrue("zoneBot non-monotonic at L=$lBot: ${zones.zoneBot} < $prevZoneBot", zones.zoneBot >= prevZoneBot - 1e-6f)
            prevFloor = floor
            prevZoneBot = zones.zoneBot
        }
    }

    @Test
    fun doubleLayerScrimAndSliderHardLockEnforceFloorAndCeilingBounds() {
        // 双层实效合成公式：alpha_total = 1 - (1 - base)(1 - zone)
        assertEquals(0.9472f, CustomBackgroundGuardrail.combineScrimAlpha(0.56f, 0.88f), 1e-5f)
        assertEquals(0.6064f, CustomBackgroundGuardrail.combineScrimAlpha(0.18f, 0.52f), 1e-5f)
        assertEquals(0.7552f, CustomBackgroundGuardrail.combineScrimAlpha(0.28f, 0.66f), 1e-5f)

        // 滑杆下限硬锁（<=0 停在 alpha_floor，>=100 锁在 0.88）
        for (floor in listOf(0.18f, 0.28f, 0.56f)) {
            assertEquals(floor, CustomBackgroundGuardrail.computeEffectiveBaseDim(floor, -25f), 1e-5f)
            assertEquals(floor, CustomBackgroundGuardrail.computeEffectiveBaseDim(floor, 0f), 1e-5f)
            assertEquals(
                (floor + 0.88f) / 2f,
                CustomBackgroundGuardrail.computeEffectiveBaseDim(floor, 50f),
                1e-5f,
            )
            assertEquals(0.88f, CustomBackgroundGuardrail.computeEffectiveBaseDim(floor, 100f), 1e-5f)
            assertEquals(0.88f, CustomBackgroundGuardrail.computeEffectiveBaseDim(floor, 150f), 1e-5f)
        }
    }

    @Test
    fun snowfieldAnchorReproducesExactLeffAndThreeTierWcagContrastFloors() {
        // 规格 §7.4 锚点验真：晨雾雪原 L_mean=0.873、L_top=0.811、L_bot=0.917、手动压暗 0%
        val snowMetrics = LumMetrics(
            lumMean = 0.873f,
            lumTop = 0.811f,
            lumBot = 0.917f,
            floorDim = CustomBackgroundGuardrail.computeFloorDim(0.917f),
        )
        assertEquals(0.56f, snowMetrics.floorDim, 1e-5f)

        // 1. 原型同口径验真（Ink1=0.903, Ink2=0.495, Ink3=0.258）：9.3:1 / 5.3:1 / 3.01:1
        val protoEval = CustomBackgroundGuardrail.evaluate(
            lumMetrics = snowMetrics,
            manualDimPercent = 0f,
            usePrototypeInkConstants = true,
        )
        assertEquals(0.56f, protoEval.floorDim, 1e-5f)
        assertEquals(0.56f, protoEval.baseDim, 1e-5f)
        assertEquals(0.88f, protoEval.zoneBot, 1e-5f)
        assertEquals(0.9472f, protoEval.totalBottomAlpha, 1e-5f)
        assertEquals(0.0522, protoEval.effectiveBottomLuminance, 0.0005)
        assertEquals(9.3, protoEval.contrastInk1, 0.08)
        assertEquals(5.3, protoEval.contrastInk2, 0.08)
        assertEquals(3.01, protoEval.contrastInk3, 0.02)
        assertTrue(protoEval.meetsAllFloors)
        assertTrue(protoEval.isBrightImage)

        // 2. 精确 sRGB WCAG 2.1 令牌验真（#F3F2FC / #BDB7DC / #8D86B4）
        val exactEval = CustomBackgroundGuardrail.evaluate(
            lumMetrics = snowMetrics,
            manualDimPercent = 0f,
            usePrototypeInkConstants = false,
        )
        assertEquals(0.0522, exactEval.effectiveBottomLuminance, 0.0005)
        assertTrue("Exact Ink1=${exactEval.contrastInk1} < 9.2", exactEval.contrastInk1 >= 9.2)
        assertTrue("Exact Ink2=${exactEval.contrastInk2} < 5.3", exactEval.contrastInk2 >= 5.3)
        assertTrue("Exact Ink3=${exactEval.contrastInk3} < 3.01", exactEval.contrastInk3 >= 3.01)
        assertTrue(exactEval.meetsAllFloors)

        // 3. 全亮度域 [0.0..1.0]（含中亮段与纯白 L=1.0）在最低滑杆下全部恒满足 >=4.5 / >=4.5 / >=3.0
        for (step in 0..100) {
            val l = step / 100f
            val eval = CustomBackgroundGuardrail.evaluate(
                lumMetrics = LumMetrics(l, l, l, CustomBackgroundGuardrail.computeFloorDim(l)),
                manualDimPercent = 0f,
            )
            assertTrue("Body CR=${eval.contrastInk1} < 4.5 at L=$l", eval.contrastInk1 >= 4.5)
            assertTrue("Secondary CR=${eval.contrastInk2} < 4.5 at L=$l", eval.contrastInk2 >= 4.5)
            assertTrue("Aux CR=${eval.contrastInk3} < 3.0 at L=$l", eval.contrastInk3 >= 3.0)
        }
    }

    @Test
    fun polarityProtectionEnforcesLightListFrostVeilOver12To1AndDarkPlayerScrim() {
        // 播放页与推荐主视觉在三套色板下统一深罩浅字
        for ((theme, variant) in listOf(
            ThemeId.ASTRAL to AstralVariant.NOCTURNE,
            ThemeId.ASTRAL to AstralVariant.DAWN,
            ThemeId.FOLIO to AstralVariant.NOCTURNE,
        )) {
            val playerSpec = CustomBackgroundPolarity.resolve(theme, variant, CustomBgSurface.PLAYER_STAGE)
            val heroSpec = CustomBackgroundPolarity.resolve(theme, variant, CustomBgSurface.RECOMMEND_HERO)
            assertEquals(CustomBgScrimMode.DARK_SCRIM_LIGHT_INK, playerSpec.scrimMode)
            assertEquals(CustomBgScrimMode.DARK_SCRIM_LIGHT_INK, heroSpec.scrimMode)
            val expectedOverride = theme == ThemeId.FOLIO || variant == AstralVariant.DAWN
            assertEquals(expectedOverride, playerSpec.requiresLightInkOverride)
            assertEquals(expectedOverride, heroSpec.requiresLightInkOverride)
        }

        // 全局列表页在浅色主题下采用 72%–76% 霜白/纸基磨砂幕，页眉深墨对比度恒 > 12:1（即使纯黑底图 L=0）
        val dawnList = CustomBackgroundPolarity.resolve(ThemeId.ASTRAL, AstralVariant.DAWN, CustomBgSurface.GLOBAL_LIST)
        assertEquals(CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK, dawnList.scrimMode)
        assertEquals(0.72f, dawnList.fixedBaseVeilAlpha!!, 1e-5f)
        assertTrue(CustomBackgroundPolarity.computeLightListHeaderContrast(ThemeId.ASTRAL, 0.0) > 12.0)

        val folioList = CustomBackgroundPolarity.resolve(ThemeId.FOLIO, AstralVariant.NOCTURNE, CustomBgSurface.GLOBAL_LIST)
        assertEquals(CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK, folioList.scrimMode)
        assertEquals(0.76f, folioList.fixedBaseVeilAlpha!!, 1e-5f)
        assertTrue(CustomBackgroundPolarity.computeLightListHeaderContrast(ThemeId.FOLIO, 0.0) > 12.0)

        // 星澜夜全局列表采用深色护栏罩
        val nocturneList = CustomBackgroundPolarity.resolve(ThemeId.ASTRAL, AstralVariant.NOCTURNE, CustomBgSurface.GLOBAL_LIST)
        assertEquals(CustomBgScrimMode.DARK_SCRIM_LIGHT_INK, nocturneList.scrimMode)

        // 浅色主题播放页极性覆盖输出高对比浅字与深玻璃表面
        val (dawnStageColors, dawnStageAstral) = CustomBackgroundPolarity.resolvePlayerStageTokens(
            baseColors = AstralDawnPalette.toElymsColors(),
            baseAstral = AstralDawnPalette,
        )
        assertEquals(CustomBackgroundPolarity.StageOverrideInk1, dawnStageColors.inkPrimary)
        assertTrue(dawnStageAstral!!.isDark)

        val (folioStageColors, folioStageAstral) = CustomBackgroundPolarity.resolvePlayerStageTokens(
            baseColors = ElymsColors(),
            baseAstral = null,
        )
        assertEquals(CustomBackgroundPolarity.StageOverrideInk1, folioStageColors.inkPrimary)
        assertNull(folioStageAstral)

        // 星澜夜原样透传
        val nocturneColors = AstralNocturnePalette.toElymsColors()
        val (nocturneStageColors, nocturneStageAstral) = CustomBackgroundPolarity.resolvePlayerStageTokens(
            baseColors = nocturneColors,
            baseAstral = AstralNocturnePalette,
        )
        assertEquals(nocturneColors, nocturneStageColors)
        assertEquals(AstralNocturnePalette, nocturneStageAstral)
    }

    @Test
    fun fallbackDecisionsCoverAllFourSpecBranchesWithoutCorruptingPersistedConfig() {
        // ① 取消选图：保持原配置，无回退，无提示
        val cancel = CustomBackgroundFallback.decide(BackgroundFailureEvent.PickerCancelled)
        assertTrue(cancel.keepExistingBackground)
        assertFalse(cancel.fallbackToThemeDefaultInMemory)
        assertFalse(cancel.mutatePersistedConfig)
        assertNull(cancel.noticeMessage)

        // ② 解码失败 / OOM：保留原背景，弹温和提示，不破坏持久配置
        val decodeFail = CustomBackgroundFallback.decide(BackgroundFailureEvent.ImportDecodeFailed(outOfMemory = false))
        assertTrue(decodeFail.keepExistingBackground)
        assertFalse(decodeFail.fallbackToThemeDefaultInMemory)
        assertFalse(decodeFail.mutatePersistedConfig)
        assertEquals(CustomBackgroundFallback.IMPORT_DECODE_FAILED_NOTICE, decodeFail.noticeMessage)

        val oomFail = CustomBackgroundFallback.decide(BackgroundFailureEvent.ImportDecodeFailed(outOfMemory = true))
        assertTrue(oomFail.keepExistingBackground)
        assertFalse(oomFail.mutatePersistedConfig)
        assertEquals(CustomBackgroundFallback.IMPORT_OOM_NOTICE, oomFail.noticeMessage)

        // ③ 已保存私有文件损坏：静默内存回退默认，不写坏持久配置，弹轻量提示条
        val corrupt = CustomBackgroundFallback.decide(BackgroundFailureEvent.StoredFileDecodeError("bg_global.webp"))
        assertFalse(corrupt.keepExistingBackground)
        assertTrue(corrupt.fallbackToThemeDefaultInMemory)
        assertFalse(corrupt.mutatePersistedConfig)
        assertEquals(CustomBackgroundFallback.FALLBACK_TO_DEFAULT_NOTICE, corrupt.noticeMessage)

        // ④ 切屏/冷启动文件缺失：静默内存回退默认，不写坏持久配置，弹轻量提示条
        val missing = CustomBackgroundFallback.decide(BackgroundFailureEvent.StoredFileMissing("bg_global.webp"))
        assertFalse(missing.keepExistingBackground)
        assertTrue(missing.fallbackToThemeDefaultInMemory)
        assertFalse(missing.mutatePersistedConfig)
        assertEquals(CustomBackgroundFallback.FALLBACK_TO_DEFAULT_NOTICE, missing.noticeMessage)
    }

    @Test
    fun threeTierRuntimeResolutionHandlesThemeSwitchesOverridesAndMissingFileFallback() {
        val globalBg = BgConfig(
            mode = BgMode.CUSTOM,
            fileName = "bg_global.webp",
            scale = 1.2f,
            posX = 4f,
            posY = -3f,
            manualDim = 20f,
            blurDp = 6f,
            lumMetrics = LumMetrics(0.10f, 0.05f, 0.082f, 0.28f),
        )
        val astralOverrideBg = BgConfig(
            mode = BgMode.CUSTOM,
            fileName = "bg_theme_elyms_astral.webp",
        )
        val configWithGlobalOnly = ThemeConfig(
            currentThemeId = ThemeId.FOLIO,
            backgroundStore = BackgroundStore(global = globalBg),
        )

        // 切主题沿用全局底图，且不清空其他覆盖
        val folioGlobal = CustomBackgroundFallback.resolveRuntime(configWithGlobalOnly, ThemeId.FOLIO) {
            BackgroundFileStatus.AVAILABLE
        }
        assertTrue(folioGlobal is RuntimeBackgroundResolution.CustomActive)
        assertEquals(EffectiveBgSource.GLOBAL_CUSTOM, (folioGlobal as RuntimeBackgroundResolution.CustomActive).source)
        assertEquals("bg_global.webp", folioGlobal.fileName)

        val astralGlobal = CustomBackgroundFallback.resolveRuntime(
            configWithGlobalOnly.copy(currentThemeId = ThemeId.ASTRAL),
            ThemeId.ASTRAL,
        ) { BackgroundFileStatus.AVAILABLE }
        assertTrue(astralGlobal is RuntimeBackgroundResolution.CustomActive)
        assertEquals(EffectiveBgSource.GLOBAL_CUSTOM, (astralGlobal as RuntimeBackgroundResolution.CustomActive).source)

        // 单主题显式 mode=THEME 屏蔽全局自定义图，回到主题内置默认
        val maskedConfig = configWithGlobalOnly.copy(
            currentThemeId = ThemeId.ASTRAL,
            backgroundStore = configWithGlobalOnly.backgroundStore.copy(
                overrides = mapOf(ThemeId.ASTRAL.id to BgConfig(mode = BgMode.THEME)),
            ),
        )
        val maskedResult = CustomBackgroundFallback.resolveRuntime(maskedConfig, ThemeId.ASTRAL) {
            BackgroundFileStatus.AVAILABLE
        }
        assertTrue(maskedResult is RuntimeBackgroundResolution.BuiltInDefault)
        assertTrue((maskedResult as RuntimeBackgroundResolution.BuiltInDefault).masksGlobalCustom)
        assertTrue(shouldRenderBuiltInAstralScene(maskedConfig))

        // 单主题自定义覆盖优先于全局底图
        val overrideCustomConfig = configWithGlobalOnly.copy(
            currentThemeId = ThemeId.ASTRAL,
            backgroundStore = configWithGlobalOnly.backgroundStore.copy(
                overrides = mapOf(ThemeId.ASTRAL.id to astralOverrideBg),
            ),
        )
        val overrideRes = CustomBackgroundFallback.resolveRuntime(overrideCustomConfig, ThemeId.ASTRAL) {
            BackgroundFileStatus.AVAILABLE
        }
        assertTrue(overrideRes is RuntimeBackgroundResolution.CustomActive)
        assertEquals("bg_theme_elyms_astral.webp", (overrideRes as RuntimeBackgroundResolution.CustomActive).fileName)
        assertEquals(EffectiveBgSource.THEME_OVERRIDE, overrideRes.source)
        assertFalse(shouldRenderBuiltInAstralScene(overrideCustomConfig))

        // 文件缺失或损坏时运行期静默回退默认，且溯星澜内置场景恢复可渲染
        val missingRes = CustomBackgroundFallback.resolveRuntime(overrideCustomConfig, ThemeId.ASTRAL) {
            BackgroundFileStatus.MISSING
        }
        assertTrue(missingRes is RuntimeBackgroundResolution.FallbackToDefault)
        assertEquals(
            CustomBackgroundFallback.FALLBACK_TO_DEFAULT_NOTICE,
            (missingRes as RuntimeBackgroundResolution.FallbackToDefault).noticeMessage,
        )
        assertTrue(shouldRenderBuiltInAstralScene(overrideCustomConfig, customBackgroundAvailable = false))

        val corruptRes = CustomBackgroundFallback.resolveRuntime(overrideCustomConfig, ThemeId.ASTRAL) {
            BackgroundFileStatus.CORRUPT_OR_UNREADABLE
        }
        assertTrue(corruptRes is RuntimeBackgroundResolution.FallbackToDefault)
        assertTrue((corruptRes as RuntimeBackgroundResolution.FallbackToDefault).reason is BackgroundFailureEvent.StoredFileDecodeError)
    }

    @Test
    fun framingClampEnforcesScaleBlurAndNoEdgeGapPanLimits() {
        assertEquals(1.00f, CustomBackgroundFraming.clampScale(0.5f), 1e-5f)
        assertEquals(2.20f, CustomBackgroundFraming.clampScale(3.5f), 1e-5f)
        assertEquals(0f, CustomBackgroundFraming.clampBlurDp(-4f), 1e-5f)
        assertEquals(24f, CustomBackgroundFraming.clampBlurDp(48f), 1e-5f)

        // 1.00× 时最大平移 10% 严格小于 12% 过扫出血，杜绝平移露黑边
        assertEquals(10f, CustomBackgroundFraming.maxPanPercent(1.00f), 1e-4f)
        assertTrue(CustomBackgroundFraming.maxPanPercent(1.00f) < CustomBackgroundFraming.OVERSCAN_BLEED_FRACTION * 100f)
        // 2.20× 时最大平移 31.6%
        assertEquals(31.6f, CustomBackgroundFraming.maxPanPercent(2.20f), 1e-4f)

        val (cx, cy) = CustomBackgroundFraming.clampPan(1.00f, 50f, -50f)
        assertEquals(10f, cx, 1e-4f)
        assertEquals(-10f, cy, 1e-4f)

        val (dx, dy) = CustomBackgroundFraming.applyDragDelta(
            currentPosX = 0f,
            currentPosY = 0f,
            scale = 1.00f,
            deltaPxX = 100f,
            deltaPxY = -100f,
            boxWidthPx = 200f,
            boxHeightPx = 400f,
        )
        assertEquals(10f, dx, 1e-4f) // 16% 被钳制到 10%
        assertEquals(-8f, dy, 1e-4f) // -8% 在 [-10%, 10%] 内保留
    }
}
