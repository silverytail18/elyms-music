package my.elyms.music.ui.player.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import my.elyms.music.ui.player.CoverSlot

private val L0_SPRING_EXPAND_EASING = CubicBezierEasing(0.22f, 1.08f, 0.36f, 1f)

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

        var lastFrameNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            val deltaMs = ((nowNanos - lastFrameNanos).coerceAtLeast(0L)) / 1_000_000L
            lastFrameNanos = nowNanos
            rotationDegrees = advanceCoverRotation(
                currentDegrees = rotationDegrees,
                deltaMs = deltaMs,
                isPlaying = true,
                level = level,
            )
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
 * Container transform between [MiniPlayerBar] and full-screen [PlayerScreen] governed by a single
 * [AnimationLevel] switch:
 * - [AnimationLevel.LEVEL_0]: 340 ms expand (with spring-like overshoot) / 260 ms collapse.
 * - [AnimationLevel.LEVEL_1]: 340 ms expand / 260 ms collapse without spring/scale bounce.
 * - [AnimationLevel.LEVEL_2]: Shared/container transition disabled (immediate cut, 0 ms).
 * - [AnimationLevel.LEVEL_3]: 120 ms short cross-fade only.
 */
@Composable
fun PlayerExpandableContainer(
    expanded: Boolean,
    level: AnimationLevel,
    miniBar: @Composable () -> Unit,
    playerPage: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = expanded,
        modifier = modifier,
        label = "PlayerExpandableContainer",
        transitionSpec = {
            when (level) {
                AnimationLevel.LEVEL_0 -> {
                    if (targetState) {
                        (slideInVertically(
                            animationSpec = tween(
                                durationMillis = PlayerMotionSpec.EXPAND_DURATION_MS,
                                easing = L0_SPRING_EXPAND_EASING,
                            ),
                        ) { fullHeight -> fullHeight / 3 } +
                            scaleIn(
                                animationSpec = tween(
                                    durationMillis = PlayerMotionSpec.EXPAND_DURATION_MS,
                                    easing = L0_SPRING_EXPAND_EASING,
                                ),
                                initialScale = 0.94f,
                            ) +
                            fadeIn(
                                animationSpec = tween(
                                    durationMillis = PlayerMotionSpec.EXPAND_DURATION_MS,
                                ),
                            )) togetherWith fadeOut(
                            animationSpec = tween(durationMillis = 160),
                        )
                    } else {
                        fadeIn(
                            animationSpec = tween(durationMillis = 160),
                        ) togetherWith (slideOutVertically(
                            animationSpec = tween(
                                durationMillis = PlayerMotionSpec.COLLAPSE_DURATION_MS,
                                easing = FastOutSlowInEasing,
                            ),
                        ) { fullHeight -> fullHeight / 3 } +
                            scaleOut(
                                animationSpec = tween(
                                    durationMillis = PlayerMotionSpec.COLLAPSE_DURATION_MS,
                                    easing = FastOutSlowInEasing,
                                ),
                                targetScale = 0.94f,
                            ) +
                            fadeOut(
                                animationSpec = tween(
                                    durationMillis = PlayerMotionSpec.COLLAPSE_DURATION_MS,
                                ),
                            ))
                    }
                }

                AnimationLevel.LEVEL_1 -> {
                    if (targetState) {
                        (slideInVertically(
                            animationSpec = tween(
                                durationMillis = PlayerMotionSpec.EXPAND_DURATION_MS,
                                easing = FastOutSlowInEasing,
                            ),
                        ) { fullHeight -> fullHeight / 4 } +
                            fadeIn(
                                animationSpec = tween(
                                    durationMillis = PlayerMotionSpec.EXPAND_DURATION_MS,
                                    easing = FastOutSlowInEasing,
                                ),
                            )) togetherWith fadeOut(
                            animationSpec = tween(durationMillis = 140),
                        )
                    } else {
                        fadeIn(
                            animationSpec = tween(durationMillis = 140),
                        ) togetherWith (slideOutVertically(
                            animationSpec = tween(
                                durationMillis = PlayerMotionSpec.COLLAPSE_DURATION_MS,
                                easing = FastOutSlowInEasing,
                            ),
                        ) { fullHeight -> fullHeight / 4 } +
                            fadeOut(
                                animationSpec = tween(
                                    durationMillis = PlayerMotionSpec.COLLAPSE_DURATION_MS,
                                    easing = FastOutSlowInEasing,
                                ),
                            ))
                    }
                }

                AnimationLevel.LEVEL_2 -> {
                    EnterTransition.None togetherWith ExitTransition.None
                }

                AnimationLevel.LEVEL_3 -> {
                    fadeIn(
                        animationSpec = tween(
                            durationMillis = PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS,
                            easing = LinearEasing,
                        ),
                    ) togetherWith fadeOut(
                        animationSpec = tween(
                            durationMillis = PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS,
                            easing = LinearEasing,
                        ),
                    )
                }
            }
        },
    ) { isExpanded ->
        if (isExpanded) {
            playerPage()
        } else {
            miniBar()
        }
    }
}
