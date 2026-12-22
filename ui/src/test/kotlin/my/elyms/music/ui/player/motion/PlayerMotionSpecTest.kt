package my.elyms.music.ui.player.motion

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMotionSpecTest {

    @Test
    fun timingConstantsMatchSynthesisSection5() {
        assertEquals(340, PlayerMotionSpec.EXPAND_DURATION_MS)
        assertEquals(260, PlayerMotionSpec.COLLAPSE_DURATION_MS)
        assertEquals(160, PlayerMotionSpec.LEVEL_0_AUXILIARY_FADE_DURATION_MS)
        assertEquals(140, PlayerMotionSpec.LEVEL_1_AUXILIARY_FADE_DURATION_MS)
        assertEquals(120, PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS)
        assertEquals(520, PlayerMotionSpec.TRACK_CROSSFADE_DURATION_MS)
        assertEquals(14_000L, PlayerMotionSpec.BACKGROUND_FLOW_PERIOD_MS)
        assertEquals(18f, PlayerMotionSpec.COVER_ROTATION_DEG_PER_SEC, 0.0001f)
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
        // Default rotation speed matches PlayerMotionSpec.COVER_ROTATION_DEG_PER_SEC (18 deg/s).
        val defaultAfter1Sec = advanceCoverRotation(
            currentDegrees = 0f,
            deltaMs = 1_000L,
            isPlaying = true,
            level = AnimationLevel.LEVEL_0,
        )
        assertEquals(PlayerMotionSpec.COVER_ROTATION_DEG_PER_SEC, defaultAfter1Sec, 0.001f)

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
    fun frameMillisAccumulatorRetainsSubMillisecondRemainderAt120Hz() {
        // At 120 Hz, each frame is ~8_333_333 ns. Truncating per frame would yield 960 ms/sec
        // instead of ~1000 ms/sec; carrying remainder preserves full precision.
        var remainder = 0L
        var totalMs = 0L
        var rotation = 0f
        repeat(120) {
            val step = accumulateFrameMillis(
                deltaNanos = 8_333_333L,
                remainderNanos = remainder,
            )
            remainder = step.remainderNanos
            totalMs += step.elapsedMs
            rotation = advanceCoverRotation(
                currentDegrees = rotation,
                deltaMs = step.elapsedMs,
                isPlaying = true,
                level = AnimationLevel.LEVEL_0,
            )
        }

        assertEquals(999L, totalMs)
        assertEquals(999_960L, remainder)
        assertEquals(17.982f, rotation, 0.01f)
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test
    fun containerTransitionParamsAcrossDifferentHeightSlotsMatchAllLevels() {
        // Different-height slots representing mini player bar (168 px) vs full player page (2400 px).
        val miniSlotSize = IntSize(width = 1080, height = 168)
        val fullSlotSize = IntSize(width = 1080, height = 2400)
        val miniSlotBounds = Rect(left = 0f, top = 2232f, right = 1080f, bottom = 2400f)
        val fullSlotBounds = Rect(left = 0f, top = 0f, right = 1080f, bottom = 2400f)

        // LEVEL_0: shared bounds/element enabled (spring expand, 260 ms collapse),
        // SizeTransform uses 340 ms expand / 260 ms collapse with 160 ms auxiliary fade.
        val l0ExpandTransform = buildPlayerContainerContentTransform(
            level = AnimationLevel.LEVEL_0,
            expanding = true,
        )
        assertEquals(
            fadeIn(tween(durationMillis = 340, easing = FastOutSlowInEasing)),
            l0ExpandTransform.targetContentEnter,
        )
        assertEquals(
            fadeOut(tween(durationMillis = 160, easing = FastOutSlowInEasing)),
            l0ExpandTransform.initialContentExit,
        )
        val l0ExpandSizeTransform = l0ExpandTransform.sizeTransform
        assertNotNull(l0ExpandSizeTransform)
        val l0ExpandSizeSpec = l0ExpandSizeTransform!!.createAnimationSpec(miniSlotSize, fullSlotSize)
        assertTrue(l0ExpandSizeSpec is TweenSpec<*>)
        assertEquals(340, (l0ExpandSizeSpec as TweenSpec<*>).durationMillis)

        val l0CollapseTransform = buildPlayerContainerContentTransform(
            level = AnimationLevel.LEVEL_0,
            expanding = false,
        )
        assertEquals(
            fadeIn(tween(durationMillis = 160, easing = FastOutSlowInEasing)),
            l0CollapseTransform.targetContentEnter,
        )
        assertEquals(
            fadeOut(tween(durationMillis = 260, easing = FastOutSlowInEasing)),
            l0CollapseTransform.initialContentExit,
        )
        val l0CollapseSizeSpec = l0CollapseTransform.sizeTransform!!
            .createAnimationSpec(fullSlotSize, miniSlotSize)
        assertTrue(l0CollapseSizeSpec is TweenSpec<*>)
        assertEquals(260, (l0CollapseSizeSpec as TweenSpec<*>).durationMillis)

        val l0ExpandBounds = buildPlayerSharedBoundsTransform(
            level = AnimationLevel.LEVEL_0,
            expanding = true,
        )
        assertNotNull(l0ExpandBounds)
        val l0ExpandBoundsSpec = l0ExpandBounds!!.transform(miniSlotBounds, fullSlotBounds)
        assertTrue(l0ExpandBoundsSpec is SpringSpec<*>)
        assertEquals(
            PlayerMotionSpec.LEVEL_0_SPRING_DAMPING_RATIO,
            (l0ExpandBoundsSpec as SpringSpec<*>).dampingRatio,
            0.0001f,
        )
        assertEquals(
            PlayerMotionSpec.LEVEL_0_SPRING_STIFFNESS,
            l0ExpandBoundsSpec.stiffness,
            0.0001f,
        )

        val l0CollapseBounds = buildPlayerSharedBoundsTransform(
            level = AnimationLevel.LEVEL_0,
            expanding = false,
        )
        assertNotNull(l0CollapseBounds)
        val l0CollapseBoundsSpec = l0CollapseBounds!!.transform(fullSlotBounds, miniSlotBounds)
        assertTrue(l0CollapseBoundsSpec is TweenSpec<*>)
        assertEquals(260, (l0CollapseBoundsSpec as TweenSpec<*>).durationMillis)

        // LEVEL_1: shared bounds/element kept with deterministic tween (340/260, no spring),
        // 140 ms auxiliary fade, and 340/260 SizeTransform.
        val l1ExpandTransform = buildPlayerContainerContentTransform(
            level = AnimationLevel.LEVEL_1,
            expanding = true,
        )
        assertEquals(
            fadeIn(tween(durationMillis = 340, easing = FastOutSlowInEasing)),
            l1ExpandTransform.targetContentEnter,
        )
        assertEquals(
            fadeOut(tween(durationMillis = 140, easing = FastOutSlowInEasing)),
            l1ExpandTransform.initialContentExit,
        )
        val l1ExpandSizeSpec = l1ExpandTransform.sizeTransform!!
            .createAnimationSpec(miniSlotSize, fullSlotSize)
        assertTrue(l1ExpandSizeSpec is TweenSpec<*>)
        assertEquals(340, (l1ExpandSizeSpec as TweenSpec<*>).durationMillis)

        val l1CollapseTransform = buildPlayerContainerContentTransform(
            level = AnimationLevel.LEVEL_1,
            expanding = false,
        )
        assertEquals(
            fadeIn(tween(durationMillis = 140, easing = FastOutSlowInEasing)),
            l1CollapseTransform.targetContentEnter,
        )
        assertEquals(
            fadeOut(tween(durationMillis = 260, easing = FastOutSlowInEasing)),
            l1CollapseTransform.initialContentExit,
        )
        val l1CollapseSizeSpec = l1CollapseTransform.sizeTransform!!
            .createAnimationSpec(fullSlotSize, miniSlotSize)
        assertTrue(l1CollapseSizeSpec is TweenSpec<*>)
        assertEquals(260, (l1CollapseSizeSpec as TweenSpec<*>).durationMillis)

        val l1ExpandBoundsSpec = buildPlayerSharedBoundsTransform(
            level = AnimationLevel.LEVEL_1,
            expanding = true,
        )!!.transform(miniSlotBounds, fullSlotBounds)
        assertTrue(l1ExpandBoundsSpec is TweenSpec<*>)
        assertEquals(340, (l1ExpandBoundsSpec as TweenSpec<*>).durationMillis)

        val l1CollapseBoundsSpec = buildPlayerSharedBoundsTransform(
            level = AnimationLevel.LEVEL_1,
            expanding = false,
        )!!.transform(fullSlotBounds, miniSlotBounds)
        assertTrue(l1CollapseBoundsSpec is TweenSpec<*>)
        assertEquals(260, (l1CollapseBoundsSpec as TweenSpec<*>).durationMillis)

        // LEVEL_2: truly immediate cut — Enter/Exit None, SizeTransform disabled (null),
        // shared bounds/element disabled (null).
        for (expanding in listOf(true, false)) {
            val l2Transform = buildPlayerContainerContentTransform(
                level = AnimationLevel.LEVEL_2,
                expanding = expanding,
            )
            assertEquals(EnterTransition.None, l2Transform.targetContentEnter)
            assertEquals(ExitTransition.None, l2Transform.initialContentExit)
            assertNull(l2Transform.sizeTransform)
            assertNull(
                buildPlayerSharedBoundsTransform(
                    level = AnimationLevel.LEVEL_2,
                    expanding = expanding,
                ),
            )
        }

        // LEVEL_3: 120 ms opacity-only fade (no slide/scale), SizeTransform disabled (null),
        // shared bounds/element disabled (null).
        val expectedL3Enter = fadeIn(tween(durationMillis = 120, easing = LinearEasing))
        val expectedL3Exit = fadeOut(tween(durationMillis = 120, easing = LinearEasing))
        for (expanding in listOf(true, false)) {
            val l3Transform = buildPlayerContainerContentTransform(
                level = AnimationLevel.LEVEL_3,
                expanding = expanding,
            )
            assertEquals(expectedL3Enter, l3Transform.targetContentEnter)
            assertEquals(expectedL3Exit, l3Transform.initialContentExit)
            assertNull(l3Transform.sizeTransform)
            assertNull(
                buildPlayerSharedBoundsTransform(
                    level = AnimationLevel.LEVEL_3,
                    expanding = expanding,
                ),
            )
        }
    }

    @Test
    fun sharedCoverElementKeyDeterministicallyPairsMiniBarAndPlayerCovers() {
        assertEquals(
            resolveSharedCoverElementKey("cover_demo_1001"),
            resolveSharedCoverElementKey("  cover_demo_1001  "),
        )
        assertNotEquals(
            resolveSharedCoverElementKey("cover_demo_1001"),
            resolveSharedCoverElementKey("cover_demo_1002"),
        )
        assertEquals(
            resolveSharedCoverElementKey(null),
            resolveSharedCoverElementKey("   "),
        )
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
