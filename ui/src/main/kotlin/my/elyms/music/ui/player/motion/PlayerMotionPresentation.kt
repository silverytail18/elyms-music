package my.elyms.music.ui.player.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import my.elyms.music.ui.player.CoverSlot

/**
 * Compose connection point wiring an injectable [FrameBudgetSource] into
 * [MotionDegradationController] and exposing the resulting [AnimationLevel] to UI containers
 * and screens.
 *
 * - When [frameBudgetSource] is `null`, returns [baseLevel] directly.
 * - When [frameBudgetSource] is non-null, subscribes to discrete [MotionSampleWindow] events
 *   while composed, never auto-upgrades, and returns the stricter (more degraded) of [baseLevel]
 *   and the controller's active level.
 */
@Composable
fun rememberEffectiveAnimationLevel(
    baseLevel: AnimationLevel = AnimationLevel.LEVEL_0,
    frameBudgetSource: FrameBudgetSource? = null,
    policy: DegradationPolicy = DegradationPolicy(),
): AnimationLevel {
    if (frameBudgetSource == null) return baseLevel

    val controller = remember(frameBudgetSource, policy) {
        MotionDegradationController(
            source = frameBudgetSource,
            policy = policy,
            initialLevel = baseLevel,
        )
    }

    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }

    val degradationState by controller.state.collectAsState()
    return if (baseLevel > degradationState.level) baseLevel else degradationState.level
}

/**
 * Shared-transition context provided inside [PlayerExpandableContainer] so nested slots
 * (such as `MiniPlayerBar` and `PlayerScreen` hero covers) can attach real Compose
 * `sharedElement` modifiers while remaining standalone-safe outside the container.
 */
@ExperimentalSharedTransitionApi
internal data class PlayerSharedTransitionContext(
    val sharedTransitionScope: SharedTransitionScope,
    val animatedVisibilityScope: AnimatedVisibilityScope,
    val level: AnimationLevel,
    val expanding: Boolean,
)

@ExperimentalSharedTransitionApi
internal val LocalPlayerSharedTransition = compositionLocalOf<PlayerSharedTransitionContext?> { null }

/**
 * Attaches Compose `sharedElement` association to a cover composable when hosted inside
 * [PlayerExpandableContainer] at [AnimationLevel.LEVEL_0] or [AnimationLevel.LEVEL_1].
 *
 * Strictly a no-op outside [PlayerExpandableContainer] or at
 * [AnimationLevel.LEVEL_2] / [AnimationLevel.LEVEL_3].
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.playerSharedCoverElement(
    coverKey: String?,
): Modifier {
    val sharedContext = LocalPlayerSharedTransition.current ?: return this
    val boundsTransform = buildPlayerSharedBoundsTransform(
        level = sharedContext.level,
        expanding = sharedContext.expanding,
    ) ?: return this

    val elementKey = resolveSharedCoverElementKey(coverKey)
    return with(sharedContext.sharedTransitionScope) {
        this@playerSharedCoverElement.sharedElement(
            rememberSharedContentState(key = elementKey),
            sharedContext.animatedVisibilityScope,
            boundsTransform = boundsTransform,
        )
    }
}

/**
 * Single-switch player background layer implementing all four SYNTHESIS §5 degradation tiers.
 *
 * Level switching is centralized here so individual player sub-composables never scatter
 * `if (level == ...)` branches:
 * - [AnimationLevel.LEVEL_0]: Dynamic cover-key two-color flowing gradient (lightweight E5
 *   implementation; AGSL RuntimeShader is deferred to E6). Flows slowly while playing and
 *   freezes on pause; crossfades palette in 520 ms on track change.
 * - [AnimationLevel.LEVEL_1]: Static two-color radial gradient cached via `drawWithCache`.
 * - [AnimationLevel.LEVEL_2]: Static cover image (`CoverSlot` static form) + semantic scrim.
 * - [AnimationLevel.LEVEL_3]: Solid semantic surface background + 120 ms short fade-in.
 *
 * Never invokes any playback command or delays playback state rendering.
 */
@Composable
fun PlayerBackgroundLayer(
    level: AnimationLevel,
    coverKey: String?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    paletteOverrides: Map<String, CoverPaletteArgb> = emptyMap(),
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { key, slotModifier ->
        CoverSlot(coverKey = key, modifier = slotModifier)
    },
) {
    val fallbackPrimary = MaterialTheme.colorScheme.primaryContainer
    val fallbackSecondary = MaterialTheme.colorScheme.secondaryContainer
    val baseBackground = MaterialTheme.colorScheme.background
    val scrimBase = MaterialTheme.colorScheme.surface

    val resolvedPalette = remember(
        coverKey,
        fallbackPrimary,
        fallbackSecondary,
        paletteOverrides,
    ) {
        resolveCoverPaletteArgb(
            coverKey = coverKey,
            fallbackPrimaryArgb = fallbackPrimary.toArgb().toLong() and 0xFFFFFFFFL,
            fallbackSecondaryArgb = fallbackSecondary.toArgb().toLong() and 0xFFFFFFFFL,
            overrides = paletteOverrides,
        )
    }

    when (level) {
        AnimationLevel.LEVEL_0 -> {
            Level0DynamicGradientBackground(
                targetPrimary = Color(resolvedPalette.primaryArgb),
                targetSecondary = Color(resolvedPalette.secondaryArgb),
                baseColor = baseBackground,
                isPlaying = isPlaying,
                modifier = modifier,
            )
        }

        AnimationLevel.LEVEL_1 -> {
            Level1StaticRadialBackground(
                primaryColor = Color(resolvedPalette.primaryArgb),
                secondaryColor = Color(resolvedPalette.secondaryArgb),
                baseColor = baseBackground,
                modifier = modifier,
            )
        }

        AnimationLevel.LEVEL_2 -> {
            Level2StaticCoverScrimBackground(
                coverKey = coverKey,
                baseColor = baseBackground,
                scrimColor = scrimBase.copy(alpha = 0.78f),
                coverSlot = coverSlot,
                modifier = modifier,
            )
        }

        AnimationLevel.LEVEL_3 -> {
            Level3SolidFadeBackground(
                backgroundColor = baseBackground,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun Level0DynamicGradientBackground(
    targetPrimary: Color,
    targetSecondary: Color,
    baseColor: Color,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val primaryColor by animateColorAsState(
        targetValue = targetPrimary,
        animationSpec = tween(
            durationMillis = PlayerMotionSpec.TRACK_CROSSFADE_DURATION_MS,
            easing = FastOutSlowInEasing,
        ),
        label = "PlayerBgPrimary",
    )
    val secondaryColor by animateColorAsState(
        targetValue = targetSecondary,
        animationSpec = tween(
            durationMillis = PlayerMotionSpec.TRACK_CROSSFADE_DURATION_MS,
            easing = FastOutSlowInEasing,
        ),
        label = "PlayerBgSecondary",
    )

    var phaseRadians by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        val twoPi = (2.0 * PI).toFloat()
        val periodNanos = PlayerMotionSpec.BACKGROUND_FLOW_PERIOD_MS * 1_000_000f
        var lastNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            val deltaNanos = (nowNanos - lastNanos).coerceAtLeast(0L).toFloat()
            lastNanos = nowNanos
            phaseRadians = (phaseRadians + (deltaNanos / periodNanos) * twoPi) % twoPi
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val primaryOverlay = primaryColor.copy(alpha = 0.42f)
                val secondaryOverlay = secondaryColor.copy(alpha = 0.34f)
                val radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.95f
                onDrawBehind {
                    drawRect(color = baseColor)
                    val cx = size.width * (0.5f + 0.18f * cos(phaseRadians))
                    val cy = size.height * (0.28f + 0.12f * sin(phaseRadians))
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(primaryOverlay, secondaryOverlay, Color.Transparent),
                            center = Offset(cx, cy),
                            radius = radius,
                        ),
                    )
                }
            },
    )
}

@Composable
private fun Level1StaticRadialBackground(
    primaryColor: Color,
    secondaryColor: Color,
    baseColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.95f
                val brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.38f),
                        secondaryColor.copy(alpha = 0.28f),
                        baseColor,
                    ),
                    center = Offset(size.width * 0.35f, size.height * 0.25f),
                    radius = radius,
                )
                onDrawBehind {
                    drawRect(brush = brush)
                }
            },
    )
}

@Composable
private fun Level2StaticCoverScrimBackground(
    coverKey: String?,
    baseColor: Color,
    scrimColor: Color,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseColor),
        contentAlignment = Alignment.Center,
    ) {
        coverSlot(coverKey, Modifier.fillMaxSize())
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scrimColor),
        )
    }
}

@Composable
private fun Level3SolidFadeBackground(
    backgroundColor: Color,
    modifier: Modifier = Modifier,
) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        entered = true
    }
    val fadeAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(
            durationMillis = PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS,
            easing = LinearEasing,
        ),
        label = "PlayerBgL3Fade",
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fadeAlpha }
            .background(backgroundColor),
    )
}

/**
 * State-driven cover rotation wrapper for the player hero cover.
 *
 * - Rotates slowly while playing at [AnimationLevel.LEVEL_0] and freezes in place on pause.
 * - Driven strictly by Compose frame deltas via [advanceCoverRotation], never using
 *   `rememberInfiniteTransition` and never coupled to the playback clock.
 * - Static (0° / frozen, no frame loop) at [AnimationLevel.LEVEL_1] through [AnimationLevel.LEVEL_3].
 */
@Composable
fun RotatingCoverFrame(
    level: AnimationLevel,
    isPlaying: Boolean,
    trackKey: Any?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val config = motionConfigFor(level)
    var rotationDegrees by remember(trackKey) { mutableFloatStateOf(0f) }

    LaunchedEffect(level, isPlaying, trackKey) {
        if (!config.coverRotationEnabled) {
            rotationDegrees = 0f
            return@LaunchedEffect
        }
        if (!isPlaying) return@LaunchedEffect

        var remainderNanos = 0L
        var lastFrameNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            val step = accumulateFrameMillis(
                deltaNanos = nowNanos - lastFrameNanos,
                remainderNanos = remainderNanos,
            )
            lastFrameNanos = nowNanos
            remainderNanos = step.remainderNanos
            if (step.elapsedMs > 0L) {
                rotationDegrees = advanceCoverRotation(
                    currentDegrees = rotationDegrees,
                    deltaMs = step.elapsedMs,
                    isPlaying = true,
                    level = level,
                )
            }
        }
    }

    Box(
        modifier = modifier.graphicsLayer {
            rotationZ = rotationDegrees
        },
    ) {
        content()
    }
}

/**
 * Builds the [ContentTransform] (including explicit [SizeTransform] control) used by
 * [PlayerExpandableContainer] for each [AnimationLevel]:
 * - [AnimationLevel.LEVEL_0]: 340 ms expand / 260 ms collapse opacity & size interpolation paired
 *   with [PlayerMotionSpec.LEVEL_0_AUXILIARY_FADE_DURATION_MS] (160 ms) auxiliary fade.
 * - [AnimationLevel.LEVEL_1]: 340 ms expand / 260 ms collapse opacity & size interpolation paired
 *   with [PlayerMotionSpec.LEVEL_1_AUXILIARY_FADE_DURATION_MS] (140 ms) auxiliary fade.
 * - [AnimationLevel.LEVEL_2]: Truly immediate cut (`EnterTransition.None`, `ExitTransition.None`,
 *   and `sizeTransform = null` so slots of different heights never interpolate size).
 * - [AnimationLevel.LEVEL_3]: 120 ms opacity-only cross-fade (`LinearEasing`), no slide/scale,
 *   and `sizeTransform = null` so slots of different heights never interpolate size.
 */
fun buildPlayerContainerContentTransform(
    level: AnimationLevel,
    expanding: Boolean,
): ContentTransform {
    val config = motionConfigFor(level)
    return when (level) {
        AnimationLevel.LEVEL_0 -> {
            val primaryDurationMs = if (expanding) config.expandDurationMs else config.collapseDurationMs
            val auxFadeMs = PlayerMotionSpec.LEVEL_0_AUXILIARY_FADE_DURATION_MS
            val enter = fadeIn(
                animationSpec = tween(
                    durationMillis = if (expanding) primaryDurationMs else auxFadeMs,
                    easing = FastOutSlowInEasing,
                ),
            )
            val exit = fadeOut(
                animationSpec = tween(
                    durationMillis = if (expanding) auxFadeMs else primaryDurationMs,
                    easing = FastOutSlowInEasing,
                ),
            )
            ContentTransform(
                targetContentEnter = enter,
                initialContentExit = exit,
                sizeTransform = SizeTransform(clip = false) { _, _ ->
                    tween(
                        durationMillis = primaryDurationMs,
                        easing = FastOutSlowInEasing,
                    )
                },
            )
        }

        AnimationLevel.LEVEL_1 -> {
            val primaryDurationMs = if (expanding) config.expandDurationMs else config.collapseDurationMs
            val auxFadeMs = PlayerMotionSpec.LEVEL_1_AUXILIARY_FADE_DURATION_MS
            val enter = fadeIn(
                animationSpec = tween(
                    durationMillis = if (expanding) primaryDurationMs else auxFadeMs,
                    easing = FastOutSlowInEasing,
                ),
            )
            val exit = fadeOut(
                animationSpec = tween(
                    durationMillis = if (expanding) auxFadeMs else primaryDurationMs,
                    easing = FastOutSlowInEasing,
                ),
            )
            ContentTransform(
                targetContentEnter = enter,
                initialContentExit = exit,
                sizeTransform = SizeTransform(clip = false) { _, _ ->
                    tween(
                        durationMillis = primaryDurationMs,
                        easing = FastOutSlowInEasing,
                    )
                },
            )
        }

        AnimationLevel.LEVEL_2 -> {
            ContentTransform(
                targetContentEnter = EnterTransition.None,
                initialContentExit = ExitTransition.None,
                sizeTransform = null,
            )
        }

        AnimationLevel.LEVEL_3 -> {
            ContentTransform(
                targetContentEnter = fadeIn(
                    animationSpec = tween(
                        durationMillis = PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS,
                        easing = LinearEasing,
                    ),
                ),
                initialContentExit = fadeOut(
                    animationSpec = tween(
                        durationMillis = PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS,
                        easing = LinearEasing,
                    ),
                ),
                sizeTransform = null,
            )
        }
    }
}

/**
 * Builds the [BoundsTransform] applied to Compose `sharedBounds` (container slot link) and
 * `sharedElement` (cover link) inside [PlayerExpandableContainer]:
 * - [AnimationLevel.LEVEL_0]: Genuine Compose `spring` on expand (`useSpringTransition == true`)
 *   and 260 ms `tween` on collapse.
 * - [AnimationLevel.LEVEL_1]: Deterministic `tween` (340 ms expand / 260 ms collapse, no spring).
 * - [AnimationLevel.LEVEL_2] and [AnimationLevel.LEVEL_3]: `null` (shared transition disabled).
 */
@ExperimentalSharedTransitionApi
fun buildPlayerSharedBoundsTransform(
    level: AnimationLevel,
    expanding: Boolean,
): BoundsTransform? {
    val config = motionConfigFor(level)
    if (!config.sharedElementTransitionEnabled) return null

    return if (config.useSpringTransition && expanding) {
        BoundsTransform { _, _ ->
            spring<Rect>(
                dampingRatio = PlayerMotionSpec.LEVEL_0_SPRING_DAMPING_RATIO,
                stiffness = PlayerMotionSpec.LEVEL_0_SPRING_STIFFNESS,
            )
        }
    } else {
        val durationMs = if (expanding) config.expandDurationMs else config.collapseDurationMs
        BoundsTransform { _, _ ->
            tween<Rect>(
                durationMillis = durationMs,
                easing = FastOutSlowInEasing,
            )
        }
    }
}

/**
 * Container transform between [MiniPlayerBar] and full-screen [PlayerScreen] governed by a single
 * [AnimationLevel] switch (optionally driven by an injectable [FrameBudgetSource]):
 * - [AnimationLevel.LEVEL_0]: Real Compose `SharedTransitionLayout` (`sharedBounds` between the
 *   two container slots + `sharedElement` on covers via [playerSharedCoverElement]) with spring
 *   expand bounds and 340 ms expand / 260 ms collapse container timing.
 * - [AnimationLevel.LEVEL_1]: Shared bounds & cover shared element kept with 340 ms / 260 ms tween
 *   (no spring).
 * - [AnimationLevel.LEVEL_2]: Shared transition and `SizeTransform` completely disabled (0 ms cut).
 * - [AnimationLevel.LEVEL_3]: 120 ms opacity-only cross-fade with `SizeTransform` disabled.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun PlayerExpandableContainer(
    expanded: Boolean,
    level: AnimationLevel,
    miniBar: @Composable () -> Unit,
    playerPage: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    frameBudgetSource: FrameBudgetSource? = null,
    degradationPolicy: DegradationPolicy = DegradationPolicy(),
    sharedContainerKey: Any = PlayerMotionSpec.SHARED_CONTAINER_KEY,
) {
    val effectiveLevel = rememberEffectiveAnimationLevel(
        baseLevel = level,
        frameBudgetSource = frameBudgetSource,
        policy = degradationPolicy,
    )
    val boundsTransform = buildPlayerSharedBoundsTransform(
        level = effectiveLevel,
        expanding = expanded,
    )

    SharedTransitionLayout(modifier = modifier) {
        val sharedTransitionScope = this
        AnimatedContent(
            targetState = expanded,
            label = "PlayerExpandableContainer",
            transitionSpec = {
                buildPlayerContainerContentTransform(
                    level = effectiveLevel,
                    expanding = targetState,
                )
            },
        ) { isExpanded ->
            val animatedVisibilityScope = this
            val slotModifier = if (boundsTransform != null) {
                with(sharedTransitionScope) {
                    Modifier.sharedBounds(
                        sharedContentState = rememberSharedContentState(key = sharedContainerKey),
                        animatedVisibilityScope = animatedVisibilityScope,
                        enter = EnterTransition.None,
                        exit = ExitTransition.None,
                        boundsTransform = boundsTransform,
                    )
                }
            } else {
                Modifier
            }
            val sharedContext = if (boundsTransform != null) {
                PlayerSharedTransitionContext(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    level = effectiveLevel,
                    expanding = expanded,
                )
            } else {
                null
            }
            CompositionLocalProvider(LocalPlayerSharedTransition provides sharedContext) {
                Box(modifier = slotModifier) {
                    if (isExpanded) {
                        playerPage()
                    } else {
                        miniBar()
                    }
                }
            }
        }
    }
}
