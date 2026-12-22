package my.elyms.music.ui.player.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMotionSpecTest {

    @Test
    fun timingConstantsMatchSynthesisSection5() {
        assertEquals(340, PlayerMotionSpec.EXPAND_DURATION_MS)
        assertEquals(260, PlayerMotionSpec.COLLAPSE_DURATION_MS)
        assertEquals(120, PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS)
        assertEquals(520, PlayerMotionSpec.TRACK_CROSSFADE_DURATION_MS)
        assertEquals(14_000L, PlayerMotionSpec.BACKGROUND_FLOW_PERIOD_MS)
    }

    @Test
    fun levelMotionConfigMatchesEveryDegradationTier() {
        val l0 = motionConfigFor(AnimationLevel.LEVEL_0)
        assertEquals(340, l0.expandDurationMs)
        assertEquals(260, l0.collapseDurationMs)
        assertTrue(l0.useSpringTransition)
        assertTrue(l0.sharedElementTransitionEnabled)
        assertTrue(l0.coverRotationEnabled)
        assertTrue(l0.backgroundFlowEnabled)
        assertFalse(l0.useStaticCoverBackdrop)
        assertFalse(l0.useSolidFadeOnly)

        val l1 = motionConfigFor(AnimationLevel.LEVEL_1)
        assertEquals(340, l1.expandDurationMs)
        assertEquals(260, l1.collapseDurationMs)
        assertFalse(l1.useSpringTransition)
        assertTrue(l1.sharedElementTransitionEnabled)
        assertFalse(l1.coverRotationEnabled)
        assertFalse(l1.backgroundFlowEnabled)
        assertFalse(l1.useStaticCoverBackdrop)
        assertFalse(l1.useSolidFadeOnly)

        val l2 = motionConfigFor(AnimationLevel.LEVEL_2)
        assertEquals(0, l2.expandDurationMs)
        assertEquals(0, l2.collapseDurationMs)
        assertFalse(l2.useSpringTransition)
        assertFalse(l2.sharedElementTransitionEnabled)
        assertFalse(l2.coverRotationEnabled)
        assertFalse(l2.backgroundFlowEnabled)
        assertTrue(l2.useStaticCoverBackdrop)
        assertFalse(l2.useSolidFadeOnly)

        val l3 = motionConfigFor(AnimationLevel.LEVEL_3)
        assertEquals(120, l3.expandDurationMs)
        assertEquals(120, l3.collapseDurationMs)
        assertFalse(l3.useSpringTransition)
        assertFalse(l3.sharedElementTransitionEnabled)
        assertFalse(l3.coverRotationEnabled)
        assertFalse(l3.backgroundFlowEnabled)
        assertFalse(l3.useStaticCoverBackdrop)
        assertTrue(l3.useSolidFadeOnly)
    }

    @Test
    fun coverRotationAdvancesWhenPlayingAtLevel0AndFreezesOnPauseOrLowerLevel() {
        val after1Sec = advanceCoverRotation(
            currentDegrees = 10f,
            deltaMs = 1_000L,
            isPlaying = true,
            level = AnimationLevel.LEVEL_0,
            degreesPerSecond = 18f,
        )
        assertEquals(28f, after1Sec, 0.001f)

        // Wraps modulo 360.
        val wrapped = advanceCoverRotation(
            currentDegrees = 350f,
            deltaMs = 1_000L,
            isPlaying = true,
            level = AnimationLevel.LEVEL_0,
            degreesPerSecond = 18f,
        )
        assertEquals(8f, wrapped, 0.001f)

        // Paused freezes exact angle.
        val paused = advanceCoverRotation(
            currentDegrees = 123.5f,
            deltaMs = 2_000L,
            isPlaying = false,
            level = AnimationLevel.LEVEL_0,
            degreesPerSecond = 18f,
        )
        assertEquals(123.5f, paused, 0.001f)

        // Lower levels freeze rotation even while playing.
        for (degraded in listOf(
            AnimationLevel.LEVEL_1,
            AnimationLevel.LEVEL_2,
            AnimationLevel.LEVEL_3,
        )) {
            val frozen = advanceCoverRotation(
                currentDegrees = 45f,
                deltaMs = 2_000L,
                isPlaying = true,
                level = degraded,
                degreesPerSecond = 18f,
            )
            assertEquals(45f, frozen, 0.001f)
        }
    }

    @Test
    fun coverPaletteResolutionFallsBackToThemeColorsAndIsDeterministic() {
        val fallbackPrimary = 0xFF11695FL
        val fallbackSecondary = 0xFF334455L

        val nullResult = resolveCoverPaletteArgb(
            coverKey = null,
            fallbackPrimaryArgb = fallbackPrimary,
            fallbackSecondaryArgb = fallbackSecondary,
        )
        assertEquals(CoverPaletteArgb(fallbackPrimary, fallbackSecondary), nullResult)

        val blankResult = resolveCoverPaletteArgb(
            coverKey = "   ",
            fallbackPrimaryArgb = fallbackPrimary,
            fallbackSecondaryArgb = fallbackSecondary,
        )
        assertEquals(CoverPaletteArgb(fallbackPrimary, fallbackSecondary), blankResult)

        val first = resolveCoverPaletteArgb(
            coverKey = "cover_42",
            fallbackPrimaryArgb = fallbackPrimary,
            fallbackSecondaryArgb = fallbackSecondary,
        )
        val second = resolveCoverPaletteArgb(
            coverKey = "cover_42",
            fallbackPrimaryArgb = fallbackPrimary,
            fallbackSecondaryArgb = fallbackSecondary,
        )
        assertEquals(first, second)

        val custom = CoverPaletteArgb(0xFF123456L, 0xFF654321L)
        val overridden = resolveCoverPaletteArgb(
            coverKey = "cover_42",
            fallbackPrimaryArgb = fallbackPrimary,
            fallbackSecondaryArgb = fallbackSecondary,
            overrides = mapOf("cover_42" to custom),
        )
        assertEquals(custom, overridden)
    }
}
