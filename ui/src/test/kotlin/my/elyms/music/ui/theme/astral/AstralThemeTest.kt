package my.elyms.music.ui.theme.astral

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import my.elyms.music.domain.AstralConfig
import my.elyms.music.domain.AstralFx
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.lyrics.wcagContrastRatio
import my.elyms.music.ui.theme.AstralDawnPalette
import my.elyms.music.ui.theme.AstralNocturnePalette
import my.elyms.music.ui.theme.ElymsColors
import my.elyms.music.ui.theme.astralPalette
import my.elyms.music.ui.theme.folioScheme
import my.elyms.music.ui.theme.resolveAstralPalette
import my.elyms.music.ui.theme.resolveElymsColors
import my.elyms.music.ui.theme.resolveMaterialColorScheme
import my.elyms.music.ui.theming.ChibiSystemRestrictions
import my.elyms.music.ui.theming.computeAllowChibiMotion
import my.elyms.music.ui.theming.formatChibiMotionNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AstralThemeTest {

    private fun Color.argbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

    @Test
    fun nocturneAndDawnTokensMatchSpecAndMeetVerifiedContrastFloors() {
        // §2.1 星澜夜（Nocturne）精确值校验
        val nocturne = AstralNocturnePalette
        assertEquals(Color(0xFF0D0C1D), nocturne.sky0)
        assertEquals(Color(0xFF15142C), nocturne.sky1)
        assertEquals(Color(0xFF100F24), nocturne.sky2)
        assertEquals(Color(0xFF121127), nocturne.canvas)
        assertEquals(Color(0xBD1D1B38), nocturne.surface)
        assertEquals(Color(0xCC27244A), nocturne.surfaceHi)
        assertEquals(Color(0xCC181630), nocturne.surfaceGlass)
        assertEquals(Color(0xED14122A), nocturne.surfaceSheet)
        assertEquals(Color(0x9E0D0C1D), nocturne.surfaceRecessed)
        assertEquals(Color(0x11EBE8FF), nocturne.surfacePressed)
        assertEquals(Color(0x18DAD6FC), nocturne.hairline)
        assertEquals(Color(0x2EDAD6FC), nocturne.hairlineStrong)
        assertEquals(Color(0xFFF3F2FC), nocturne.ink1)
        assertEquals(Color(0xFFBDB7DC), nocturne.ink2)
        assertEquals(Color(0xFF8D86B4), nocturne.ink3)
        assertEquals(Color(0xFF14122B), nocturne.inkInverse)
        assertEquals(Color(0xFFA69FF4), nocturne.accentMain)
        assertEquals(Color(0xFF625BC4), nocturne.accentDeep)
        assertEquals(Color(0xFF39C4BA), nocturne.gem)
        assertEquals(Color(0xFF6CE3D8), nocturne.gemBright)
        assertEquals(Color(0xFFEBA8CE), nocturne.petal)
        assertEquals(Color(0xFFD680B5), nocturne.petalDeep)
        assertEquals(Color(0xFFF09B96), nocturne.accentDanger)

        // §2.1 实测对比度下限断言
        assertTrue(wcagContrastRatio(nocturne.ink1.argbLong(), nocturne.sky1.argbLong()) >= 16.0)
        assertTrue(wcagContrastRatio(nocturne.ink1.argbLong(), nocturne.surfaceSolid.argbLong()) >= 14.5)
        assertTrue(wcagContrastRatio(nocturne.ink2.argbLong(), nocturne.surfaceSolid.argbLong()) >= 8.5)
        assertTrue(wcagContrastRatio(nocturne.ink3.argbLong(), nocturne.surfaceSolid.argbLong()) >= 4.8)
        assertTrue(wcagContrastRatio(nocturne.accentMain.argbLong(), nocturne.sky1.argbLong()) >= 7.5)
        assertTrue(wcagContrastRatio(nocturne.gemBright.argbLong(), nocturne.sky1.argbLong()) >= 11.5)
        assertTrue(wcagContrastRatio(nocturne.petal.argbLong(), nocturne.sky1.argbLong()) >= 9.4)
        assertTrue(wcagContrastRatio(nocturne.inkInverse.argbLong(), nocturne.accentInk.argbLong()) >= 7.5)
        // 夜幕歌词活动行与次要文本（>= 4.5:1）
        assertTrue(wcagContrastRatio(nocturne.lyricSweepMain.argbLong(), nocturne.canvas.argbLong()) >= 11.0)
        assertTrue(wcagContrastRatio(nocturne.ink2.argbLong(), nocturne.canvas.argbLong()) >= 4.5)

        // §2.2 银霜晨（Dawn）精确值校验
        val dawn = AstralDawnPalette
        assertEquals(Color(0xFFF4F1FA), dawn.sky0)
        assertEquals(Color(0xFFECE8F6), dawn.sky1)
        assertEquals(Color(0xFFF5F2FB), dawn.sky2)
        assertEquals(Color(0xFFF0ECF8), dawn.canvas)
        assertEquals(Color(0xFF1E1A36), dawn.ink1)
        assertEquals(Color(0xFF575172), dawn.ink2)
        assertEquals(Color(0xFF8881A4), dawn.ink3)
        assertEquals(Color(0xFF5350A4), dawn.accentMain)
        assertEquals(Color(0xFF1E7E94), dawn.gem)
        assertEquals(Color(0xFF2EA2B8), dawn.gemBright)
        assertEquals(Color(0xFFE499C3), dawn.petal)
        assertEquals(Color(0xFFA84980), dawn.petalDeep)
        assertEquals(Color(0xFF247888), dawn.accentSage)
        assertEquals(Color(0xFFDCD5EE), dawn.sceneRidges.far)
        assertEquals(Color(0xFFCFC7E6), dawn.sceneRidges.mid)
        assertEquals(Color(0xFFC5BCE0), dawn.sceneRidges.near)

        // §2.2 实测对比度下限断言
        assertTrue(wcagContrastRatio(dawn.ink1.argbLong(), dawn.surfaceSolid.argbLong()) >= 16.0)
        assertTrue(wcagContrastRatio(dawn.ink2.argbLong(), dawn.surfaceSolid.argbLong()) >= 7.2)
        assertTrue(wcagContrastRatio(dawn.ink3.argbLong(), dawn.surfaceSolid.argbLong()) >= 3.5)
        assertTrue(wcagContrastRatio(dawn.accentMain.argbLong(), dawn.surfaceSolid.argbLong()) >= 6.7)
        assertTrue(wcagContrastRatio(dawn.gem.argbLong(), dawn.surfaceSolid.argbLong()) >= 4.55)
        assertTrue(wcagContrastRatio(dawn.petalDeep.argbLong(), dawn.surfaceSolid.argbLong()) >= 5.2)
        assertTrue(wcagContrastRatio(dawn.accentSage.argbLong(), dawn.surfaceSolid.argbLong()) >= 4.95)
        assertTrue(wcagContrastRatio(dawn.inkInverse.argbLong(), dawn.accentInk.argbLong()) >= 13.0)
        // 晨景歌词活动行（大字）与次要文本（>= 4.5:1）
        assertTrue(wcagContrastRatio(dawn.lyricSweepMain.argbLong(), dawn.canvas.argbLong()) >= 5.5)
        assertTrue(wcagContrastRatio(dawn.ink2.argbLong(), dawn.canvas.argbLong()) >= 4.5)

        // §2.3 专职渐变（HairGrad 与 Ribbon）色值与角度锁定
        assertEquals("HairGrad", nocturne.hairGrad.name)
        assertEquals(115f, nocturne.hairGrad.angleDegrees, 0f)
        assertEquals(4, nocturne.hairGrad.stops.size)
        assertEquals(Color(0xFFF8F6FF), nocturne.hairGrad.stops[0].second)
        assertEquals(Color(0xFF7C73D9), nocturne.hairGrad.stops[3].second)

        assertEquals("Ribbon", nocturne.ribbon.name)
        assertEquals(90f, nocturne.ribbon.angleDegrees, 0f)
        assertEquals(listOf(Color(0xFF6CE3D8), Color(0xFF4E96DF), Color(0xFF8B84E8)), nocturne.ribbon.colors)

        assertEquals("HairGrad", dawn.hairGrad.name)
        assertEquals(115f, dawn.hairGrad.angleDegrees, 0f)
        assertEquals(listOf(Color(0xFF2D265A), Color(0xFF5350A4), Color(0xFF368EB2)), dawn.hairGrad.colors)

        assertEquals("Ribbon", dawn.ribbon.name)
        assertEquals(90f, dawn.ribbon.angleDegrees, 0f)
        assertEquals(listOf(Color(0xFF43B9CC), Color(0xFF4E8AD6), Color(0xFF5350A4)), dawn.ribbon.colors)
    }

    @Test
    fun variantAndThemeFullTableSwitchKeepsFolioUntouched() {
        val folioCfg = ThemeConfig(currentThemeId = ThemeId.FOLIO)
        assertNull(resolveAstralPalette(folioCfg))
        assertEquals(ElymsColors(), resolveElymsColors(folioCfg))
        assertEquals(folioScheme, resolveMaterialColorScheme(folioCfg))

        val nocturneCfg = ThemeConfig(
            currentThemeId = ThemeId.ASTRAL,
            astral = AstralConfig(variant = AstralVariant.NOCTURNE),
        )
        val nocturnePal = resolveAstralPalette(nocturneCfg)
        assertNotNull(nocturnePal)
        assertEquals(AstralNocturnePalette, nocturnePal)
        assertEquals(AstralNocturnePalette.canvas, resolveElymsColors(nocturneCfg).canvas)
        assertEquals(AstralNocturnePalette.surface, resolveElymsColors(nocturneCfg).surfaceElevated)
        assertEquals(AstralNocturnePalette.canvas, resolveMaterialColorScheme(nocturneCfg).background)

        val dawnCfg = nocturneCfg.copy(astral = AstralConfig(variant = AstralVariant.DAWN))
        val dawnPal = resolveAstralPalette(dawnCfg)
        assertEquals(AstralDawnPalette, dawnPal)
        assertEquals(AstralDawnPalette.canvas, resolveElymsColors(dawnCfg).canvas)
        assertEquals(AstralDawnPalette.ink1, resolveElymsColors(dawnCfg).inkPrimary)
        assertEquals(AstralDawnPalette.canvas, resolveMaterialColorScheme(dawnCfg).background)
        assertEquals(AstralNocturnePalette, astralPalette(AstralVariant.NOCTURNE))
        assertEquals(AstralDawnPalette, astralPalette(AstralVariant.DAWN))
    }

    @Test
    fun fullScreenSceneVisibleRectNeverIntersectsSkirtArcOrLowerRiverAcrossAllViewports() {
        val viewports = listOf(
            360f to 740f,  // 紧凑屏
            393f to 873f,  // 主流 1K
            412f to 915f,  // 旗舰 2K
            840f to 600f,  // 折叠展开/横屏
            960f to 540f,  // 宽横屏
        )
        for ((w, h) in viewports) {
            val globalRect = AstralSceneFraming.computeVisibleImageRect(w, h, AstralSceneFraming.GlobalBackdrop)
            assertTrue("Global bottom=${globalRect.bottom} > 0.625 at ${w}x$h", globalRect.bottom <= 0.6251f)
            assertEquals("Global right must anchor to right edge", 1f, globalRect.right, 1e-4f)
            assertEquals("Global top must anchor to top edge", 0f, globalRect.top, 1e-4f)
            assertTrue(
                "Global backdrop intersected skirt arc at ${w}x$h: $globalRect",
                AstralSceneFraming.isSkirtArcExcluded(globalRect),
            )

            // 播放台与歌词台共用同一 PlayerStage 取景参数（歌词台仅降不透明度至 0.56）
            val playerRect = AstralSceneFraming.computeVisibleImageRect(w, h, AstralSceneFraming.PlayerStage)
            assertTrue("Player bottom=${playerRect.bottom} > 0.5815 at ${w}x$h", playerRect.bottom <= 0.5815f)
            assertEquals("Player right must anchor to right edge", 1f, playerRect.right, 1e-4f)
            assertEquals("Player top must anchor to top edge", 0f, playerRect.top, 1e-4f)
            assertTrue(
                "Player/Lyrics stage intersected skirt arc at ${w}x$h: $playerRect",
                AstralSceneFraming.isSkirtArcExcluded(playerRect),
            )
        }
        assertEquals(0.56f, AstralSceneFraming.LYRICS_STAGE_SCENE_ALPHA, 1e-4f)
        assertEquals(0.44f, AstralSceneFraming.GlobalBackdrop.opacityFor(AstralVariant.NOCTURNE), 1e-4f)
        assertEquals(0.22f, AstralSceneFraming.GlobalBackdrop.opacityFor(AstralVariant.DAWN), 1e-4f)
        assertEquals(0.96f, AstralSceneFraming.PlayerStage.opacityFor(AstralVariant.NOCTURNE), 1e-4f)
        assertEquals(0.36f, AstralSceneFraming.PlayerStage.opacityFor(AstralVariant.DAWN), 1e-4f)
    }

    @Test
    fun themeCardAndBackgroundPreviewFramingMatchSpecBounds() {
        // §5.3 主题管理主题卡横图 (W-40) × 108dp，right 42%，最下缘 ≤ 横图 y=351px
        for (viewportWidth in listOf(360f, 393f, 412f)) {
            val cardW = viewportWidth - 40f
            val rect = AstralSceneFraming.computeVisibleImageRect(cardW, 108f, AstralSceneFraming.ThemeManagerCard)
            val bottomPx = rect.bottom * AstralSceneFraming.RIVER_HERO_HEIGHT
            assertTrue("ThemeCard bottomPx=$bottomPx > 351 at W=$viewportWidth", bottomPx <= 351f)
            assertEquals(1f, rect.right, 1e-4f)
        }

        // §5.3 主题管理当前背景缩略 48×64dp，center top 取顶 60%
        val bgThumb = AstralSceneFraming.computeVisibleImageRect(48f, 64f, AstralSceneFraming.ThemeManagerBgThumb)
        assertEquals(0f, bgThumb.top, 1e-4f)
        assertEquals(0.60f, bgThumb.bottom, 0.005f)
        assertTrue(AstralSceneFraming.isSkirtArcExcluded(bgThumb))

        // §5.3 背景设置默认预览 46×62dp，center top 取顶约 60.65%
        val bgDefault = AstralSceneFraming.computeVisibleImageRect(46f, 62f, AstralSceneFraming.BgSettingsDefaultPreview)
        assertEquals(0f, bgDefault.top, 1e-4f)
        assertEquals(0.6065f, bgDefault.bottom, 0.005f)
        assertTrue(AstralSceneFraming.isSkirtArcExcluded(bgDefault))
    }

    @Test
    fun allowChibiMotionTruthTableEnforcesStrictTripleGuardAndNoticeAlignment() {
        val bools = listOf(false, true)
        for (theme in ThemeId.entries) {
            for (cfg in bools) {
                for (powerSave in bools) {
                    for (reduced in bools) {
                        val expected = (theme == ThemeId.ASTRAL) && cfg && !powerSave && !reduced
                        val actual = computeAllowChibiMotion(
                            themeId = theme,
                            chibiMotionConfig = cfg,
                            isPowerSaveMode = powerSave,
                            isReducedMotion = reduced,
                        )
                        assertEquals(
                            "Mismatch for theme=$theme cfg=$cfg powerSave=$powerSave reduced=$reduced",
                            expected,
                            actual,
                        )
                    }
                }
            }
        }

        assertTrue(formatChibiMotionNotice(ChibiSystemRestrictions(isPowerSaveMode = true, isReducedMotion = false)).contains("省电"))
        assertTrue(formatChibiMotionNotice(ChibiSystemRestrictions(isPowerSaveMode = false, isReducedMotion = true)).contains("减少动态"))
        assertTrue(formatChibiMotionNotice(ChibiSystemRestrictions(isPowerSaveMode = true, isReducedMotion = true)).contains("省电"))
        assertTrue(formatChibiMotionNotice(ChibiSystemRestrictions(isPowerSaveMode = false, isReducedMotion = false)).contains("将暂停"))
    }

    @Test
    fun fourFxSwitchesAndBackgroundStorePriorityMapAccurately() {
        val baseAstral = ThemeConfig(currentThemeId = ThemeId.ASTRAL)
        val allOn = resolveAstralFxPresentation(baseAstral, isReducedMotion = false)
        assertTrue(allOn.showBuiltInScene)
        assertTrue(allOn.useRibbonGradient)
        assertTrue(allOn.showLyricsMicroFlow)
        assertTrue(allOn.showStardust)
        assertTrue(allOn.allowPetalEffects)

        // 逐个关闭四个开关
        assertFalse(resolveAstralFxPresentation(baseAstral.copy(astral = AstralConfig(fx = AstralFx(scene = false)))).showBuiltInScene)
        val noRibbon = resolveAstralFxPresentation(baseAstral.copy(astral = AstralConfig(fx = AstralFx(ribbon = false))))
        assertFalse(noRibbon.useRibbonGradient)
        assertFalse(noRibbon.showLyricsMicroFlow)
        assertFalse(resolveAstralFxPresentation(baseAstral.copy(astral = AstralConfig(fx = AstralFx(dust = false)))).showStardust)
        assertFalse(resolveAstralFxPresentation(baseAstral.copy(astral = AstralConfig(fx = AstralFx(petal = false)))).allowPetalEffects)
        // 系统减少动态时关闭花瓣
        assertFalse(resolveAstralFxPresentation(baseAstral, isReducedMotion = true).allowPetalEffects)

        // BackgroundStore 三阶覆盖：全局自定义隐藏内置场景，单主题显式 BgMode.THEME 屏蔽全局自定义图并恢复内置场景
        val globalCustom = baseAstral.copy(
            backgroundStore = BackgroundStore(global = BgConfig(mode = BgMode.CUSTOM, fileName = "bg_global.webp")),
        )
        assertFalse(shouldRenderBuiltInAstralScene(globalCustom))

        val overrideBackToTheme = globalCustom.copy(
            backgroundStore = globalCustom.backgroundStore.copy(
                overrides = mapOf(ThemeId.ASTRAL.id to BgConfig(mode = BgMode.THEME)),
            ),
        )
        assertTrue(shouldRenderBuiltInAstralScene(overrideBackToTheme))

        val overrideCustom = baseAstral.copy(
            backgroundStore = BackgroundStore(
                overrides = mapOf(ThemeId.ASTRAL.id to BgConfig(mode = BgMode.CUSTOM, fileName = "bg_theme_elyms_astral.webp")),
            ),
        )
        assertFalse(shouldRenderBuiltInAstralScene(overrideCustom))

        // 切至 Folio 时全部溯星澜特效与内置场景均不启用
        val folio = ThemeConfig(currentThemeId = ThemeId.FOLIO)
        val folioFx = resolveAstralFxPresentation(folio)
        assertFalse(folioFx.showBuiltInScene)
        assertFalse(folioFx.useRibbonGradient)
        assertFalse(folioFx.showLyricsMicroFlow)
        assertFalse(folioFx.showStardust)
        assertFalse(folioFx.allowPetalEffects)
    }

    @Test
    fun petalAndStardustParameterConstantsMatchV3Spec() {
        assertEquals(16, AstralPetalSpec.WIND_PATH_SEGMENTS)
        assertEquals(7, AstralPetalSpec.LikedPetals.size)
        assertEquals(listOf(0, 140, 290, 440, 580, 740, 900), AstralPetalSpec.LikedPetals.map { it.delayMs })

        val headerPetals = AstralPetalSpec.LikedPetals.filter { it.dyDp <= 96f }
        val rightCorridorPetals = AstralPetalSpec.LikedPetals.filter { it.dyDp > 96f }
        assertEquals(4, headerPetals.size)
        assertEquals(3, rightCorridorPetals.size)
        for (p in headerPetals) {
            assertTrue("Header petal dy=${p.dyDp} out of 82..96", p.dyDp in 82f..96f)
        }
        for (p in rightCorridorPetals) {
            assertTrue("Right flank x=${p.xFraction} out of 0.78..0.93", p.xFraction in 0.78f..0.93f)
            assertTrue("Right flank dy=${p.dyDp} out of 144..178", p.dyDp in 144f..178f)
        }
        for (p in AstralPetalSpec.LikedPetals) {
            assertTrue("Liked width=${p.widthDp}", p.widthDp in 7.8f..10.8f)
            assertTrue("Liked height=${p.heightDp}", p.heightDp in 12.4f..17.0f)
            assertTrue("Liked dur=${p.durationMs}", p.durationMs in 1680..2340)
            assertTrue("Liked swayAmp=${p.swayAmpDp}", p.swayAmpDp in 14f..20f)
            assertTrue("Liked swayCycles=${p.swayCycles}", p.swayCycles in 1.20f..1.50f)
            assertTrue("Liked peak=${p.peakAlpha}", p.peakAlpha in 0.62f..0.74f)
            // 三段透明度包络首尾必归零
            assertEquals(0f, AstralPetalSpec.sampleFrame(0f, p).alpha, 1e-4f)
            assertEquals(0f, AstralPetalSpec.sampleFrame(1f, p).alpha, 1e-4f)
            assertEquals(p.peakAlpha, AstralPetalSpec.sampleFrame(0.40f, p).alpha, 1e-4f)
        }

        // 收藏 6 瓣参数锁定
        assertEquals(6, AstralPetalSpec.FavoritePetals.size)
        assertEquals(listOf(0, 32, 64, 96, 128, 160), AstralPetalSpec.FavoritePetals.map { it.delayMs })
        for (p in AstralPetalSpec.FavoritePetals) {
            assertTrue("Fav width=${p.widthDp}", p.widthDp in 7.4f..10.2f)
            assertTrue("Fav height=${p.heightDp}", p.heightDp in 11.6f..16.2f)
            assertTrue("Fav lift=${p.liftYDp}", p.liftYDp in 12f..22f)
            assertTrue("Fav dy=${p.dyDp}", p.dyDp in 54f..102f)
            assertTrue("Fav dur=${p.durationMs}", p.durationMs in 1050..1370)
            assertEquals(0.82f, p.peakAlpha, 1e-4f)
            assertEquals(0f, AstralPetalSpec.sampleFrame(0f, p).alpha, 1e-4f)
            assertEquals(0f, AstralPetalSpec.sampleFrame(1f, p).alpha, 1e-4f)
        }

        // 14 颗星尘参数锁定
        assertEquals(14, AstralStardustSpec.Motes.size)
        assertEquals(640f, AstralStardustSpec.RISE_DISTANCE_PX, 0f)
        assertEquals(0.56f, AstralStardustSpec.MAX_PEAK_ALPHA, 0f)
        for (m in AstralStardustSpec.Motes) {
            assertTrue("Dust size=${m.sizePx}", m.sizePx in 1.8f..3.6f)
            assertTrue("Dust period=${m.periodMs}", m.periodMs in 9500..16000)
        }
    }

    @Test
    fun adaptiveResolutionTiersAndShortOrWideProtectionsMatchSpec() {
        val compact = computeAstralAdaptiveSpec(360, 740)
        assertEquals(ViewportTier.COMPACT, compact.tier)
        assertEquals(224, compact.playerCoverDp)
        assertEquals(196, compact.heroHeightDp)
        assertEquals(60, compact.companion01Dp)
        assertEquals(118, compact.splash02Dp)
        assertEquals(108, compact.playlistCardWidthDp)
        assertEquals(68, compact.listRowHeightDp)
        assertTrue(compact.isShortScreen)
        assertFalse(compact.hideCompanion01)
        assertFalse(compact.isWidePlayerLayout)

        val mainstream = computeAstralAdaptiveSpec(393, 873)
        assertEquals(ViewportTier.MAINSTREAM, mainstream.tier)
        assertEquals(264, mainstream.playerCoverDp)
        assertEquals(224, mainstream.heroHeightDp)
        assertEquals(82, mainstream.companion01Dp)
        assertEquals(142, mainstream.splash02Dp)
        assertEquals(116, mainstream.playlistCardWidthDp)
        assertEquals(68, mainstream.listRowHeightDp)
        assertFalse(mainstream.isShortScreen)
        assertFalse(mainstream.hideCompanion01)

        val flagship = computeAstralAdaptiveSpec(412, 915)
        assertEquals(ViewportTier.FLAGSHIP, flagship.tier)
        assertEquals(288, flagship.playerCoverDp)
        assertEquals(248, flagship.heroHeightDp)
        assertEquals(96, flagship.companion01Dp)
        assertEquals(156, flagship.splash02Dp)
        assertEquals(126, flagship.playlistCardWidthDp)
        assertEquals(68, flagship.listRowHeightDp)

        val veryShort = computeAstralAdaptiveSpec(393, 680)
        assertTrue(veryShort.isShortScreen)
        assertTrue(veryShort.hideCompanion01)
        assertEquals(60, veryShort.companion01Dp)

        val wide = computeAstralAdaptiveSpec(640, 800)
        assertTrue(wide.isWidePlayerLayout)
    }

    @Test
    fun dawnRiverColorMatrixInvertsDarkNightSkyIntoBrightWashAndPreservesAlpha() {
        val mat = buildDawnRiverColorMatrix().values
        // 对纯黑像素 (0,0,0,255) 施加矩阵，输出 RGB 应明显提亮（反相成浅霜底），Alpha 保持 1.0
        val outR = mat[4]
        val outG = mat[9]
        val outB = mat[14]
        assertTrue("Expected bright inverted R > 180, got $outR", outR > 180f)
        assertTrue("Expected bright inverted G > 180, got $outG", outG > 180f)
        assertTrue("Expected bright inverted B > 180, got $outB", outB > 180f)
        assertEquals(1f, mat[18], 1e-4f)
        assertEquals(0f, mat[19], 1e-4f)
    }
}
