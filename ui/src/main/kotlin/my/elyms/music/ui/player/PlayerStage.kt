package my.elyms.music.ui.player

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import my.elyms.music.ui.player.motion.AnimationLevel
import my.elyms.music.ui.player.motion.playerSharedCoverElement
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.ElymsSpacing
import my.elyms.music.ui.theme.FilmAura
import my.elyms.music.ui.theme.FolioAura
import my.elyms.music.ui.theme.LocalElymsColors

/** 减弱动画时的线性瞬切时长（§5.2：<= 10ms）。 */
internal const val REDUCED_MOTION_DURATION_MS: Int = 0

internal const val PULL_TRIGGER_THRESHOLD_DP: Float = 6f
internal const val PULL_DAMPING_KNEE_DP: Float = 120f
internal const val PULL_OVER_KNEE_DAMPING: Float = 0.42f
internal const val PULL_DISMISS_DISTANCE_DP: Float = 105f
internal const val PULL_DISMISS_VELOCITY_DP_PER_MS: Float = 0.55f
internal const val PULL_EXIT_FRACTION: Float = 0.76f
internal const val PULL_EXIT_DURATION_MS: Int = 280
internal const val PULL_RETURN_DURATION_MS: Int = 320
internal const val PULL_MAX_CORNER_RADIUS_DP: Float = 28f
internal const val PULL_MIN_SCALE: Float = 0.94f
internal const val QUEUE_BACKDROP_SCALE: Float = 0.968f

/**
 * §6.3 共享元素封面键：稳定输出 `cover_${track.id}`；曲目元数据尚未到达时按 `entryId` 兜底。
 */
fun sharedStageCoverKey(trackId: Long?, entryId: UUID? = null): String = when {
    trackId != null -> "cover_$trackId"
    entryId != null -> "cover_$entryId"
    else -> "cover_none"
}

/**
 * §5.2 反向 FLIP 底座隐藏态下移量数学补偿：确保收起播放页时迷你条封面目标坐标零上跳。
 */
internal fun compensateDockDropOffsetPx(
    rawTopPx: Float,
    dockDropPx: Float,
    isDockHidden: Boolean,
): Float = if (isDockHidden) rawTopPx - dockDropPx else rawTopPx

/**
 * §5.2 播放页下拉阻尼换算：
 * - `<= 6dp` 不触发位移（防误触）；
 * - `6..126dp`（净位移 `<= 120dp`）1:1 跟手；
 * - 超过 `120dp` 后按 `0.42×` 施加阻尼。
 */
internal fun applyPullDampingDp(rawDragDp: Float): Float {
    val positive = rawDragDp.coerceAtLeast(0f)
    if (positive <= PULL_TRIGGER_THRESHOLD_DP) return 0f
    val effective = positive - PULL_TRIGGER_THRESHOLD_DP
    return if (effective <= PULL_DAMPING_KNEE_DP) {
        effective
    } else {
        PULL_DAMPING_KNEE_DP + (effective - PULL_DAMPING_KNEE_DP) * PULL_OVER_KNEE_DAMPING
    }
}

/**
 * §5.2 下拉释手判定：位移超 `105dp` 或向下速度 `vy > 0.55 dp/ms` 顺势收起，否则回位。
 */
internal fun shouldDismissPlayerOnPullRelease(
    offsetDp: Float,
    velocityDpPerMs: Float,
): Boolean = offsetDp > PULL_DISMISS_DISTANCE_DP || velocityDpPerMs > PULL_DISMISS_VELOCITY_DP_PER_MS

/** 下拉进度对应的整层缩放（`1.0 → 0.94`）与圆角（`0 → 28dp`）。 */
internal data class PullVisualTransform(
    val scale: Float,
    val cornerRadiusDp: Float,
)

internal fun computePullVisualTransform(offsetDp: Float): PullVisualTransform {
    val progress = (offsetDp / 280f).coerceIn(0f, 1f)
    return PullVisualTransform(
        scale = 1f - (1f - PULL_MIN_SCALE) * progress,
        cornerRadiusDp = PULL_MAX_CORNER_RADIUS_DP * progress,
    )
}

internal enum class StageTransitionMode {
    ExpandToPlayer,
    CollapseToMini,
    ToggleLyrics,
    Instant,
}

internal data class StageMotionTiming(
    val durationMs: Int,
    val easing: Easing,
)

internal fun stageMotionTiming(
    mode: StageTransitionMode,
    reducedMotion: Boolean,
): StageMotionTiming {
    if (reducedMotion || mode == StageTransitionMode.Instant) {
        return StageMotionTiming(REDUCED_MOTION_DURATION_MS, LinearEasing)
    }
    return when (mode) {
        StageTransitionMode.ExpandToPlayer -> StageMotionTiming(ElymsMotion.T4, ElymsMotion.emphasizedDecel)
        StageTransitionMode.CollapseToMini -> StageMotionTiming(ElymsMotion.T3, ElymsMotion.standardFluid)
        StageTransitionMode.ToggleLyrics -> StageMotionTiming(ElymsMotion.T3, ElymsMotion.standardFluid)
        StageTransitionMode.Instant -> StageMotionTiming(REDUCED_MOTION_DURATION_MS, LinearEasing)
    }
}

internal fun resolveStageDuration(normalMs: Int, reducedMotion: Boolean): Int =
    if (reducedMotion) REDUCED_MOTION_DURATION_MS else normalMs

@Composable
internal fun isReducedMotionEnabled(): Boolean {
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    return scale?.scaleFactor == 0f
}

@ExperimentalSharedTransitionApi
internal val LocalStageSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

internal val LocalStageAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

internal val LocalStageTransitionMode = compositionLocalOf { StageTransitionMode.ExpandToPlayer }

internal val LocalStageSharedElementEnabled = compositionLocalOf { true }

/**
 * 为迷你条封面、播放页 264dp 大封面、歌词页 42dp 缩略封面绑定同一根 `SharedTransitionLayout` 下的
 * `sharedElement(key = "cover_${track.id}")`。外部独立容器未提供舞台上下文时回落旧 `playerSharedCoverElement`。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.stageSharedCover(
    trackId: Long?,
    entryId: UUID?,
    coverKey: String?,
): Modifier {
    val sharedScope = LocalStageSharedTransitionScope.current
    val visibilityScope = LocalStageAnimatedVisibilityScope.current
    val enabled = LocalStageSharedElementEnabled.current
    if (sharedScope == null || visibilityScope == null) {
        return this.playerSharedCoverElement(coverKey)
    }
    if (!enabled) return this
    val reducedMotion = isReducedMotionEnabled()
    val timing = stageMotionTiming(LocalStageTransitionMode.current, reducedMotion)
    val key = sharedStageCoverKey(trackId, entryId)
    return with(sharedScope) {
        this@stageSharedCover.sharedElement(
            state = rememberSharedContentState(key = key),
            animatedVisibilityScope = visibilityScope,
            boundsTransform = { _, _ -> tween(timing.durationMs, easing = timing.easing) },
        )
    }
}

/**
 * 播放页与歌词同台共用的下拉收起状态机（§5.2 / §6.6）。
 * - 6dp 触发阈值，1:1 跟手，>120dp 施加 0.42× 阻尼；
 * - 整层随拉动微缩至 0.94× + 圆角 0→28dp；
 * - 释手超 105dp 或 vy > 0.55 dp/ms 顺势滑至 76% 淡出（280ms Standard Fluid），无回弹残影；
 * - 未达阈值以 320ms Emphasized Decel 回位；
 * - 歌词列表通过 [nestedScrollConnection] 仅在置顶时移交向下拖拽。
 */
@Stable
internal class PlayerPullDismissState(
    private val scope: CoroutineScope,
    private val density: Density,
    private val reducedMotionProvider: () -> Boolean,
    private val onDismissCommitted: () -> Unit,
) {
    private val offsetDpAnim = Animatable(0f)
    private val alphaAnim = Animatable(1f)
    private var rawDragDp by mutableFloatStateOf(0f)

    var stageHeightPx by mutableFloatStateOf(1f)
    var isDragging by mutableStateOf(false)
        private set
    var isDismissing by mutableStateOf(false)
        private set

    val offsetDp: Float get() = offsetDpAnim.value
    val alpha: Float get() = alphaAnim.value

    fun resetImmediate() {
        rawDragDp = 0f
        isDragging = false
        isDismissing = false
        scope.launch {
            offsetDpAnim.snapTo(0f)
            alphaAnim.snapTo(1f)
        }
    }

    fun onDragDeltaPx(deltaPx: Float) {
        if (isDismissing) return
        val deltaDp = with(density) { deltaPx.toDp().value }
        rawDragDp = (rawDragDp + deltaDp).coerceAtLeast(0f)
        val damped = applyPullDampingDp(rawDragDp)
        isDragging = damped > 0f
        scope.launch {
            offsetDpAnim.snapTo(damped)
        }
    }

    fun onDragRelease(velocityPxPerSec: Float) {
        if (isDismissing) return
        val currentOffsetDp = offsetDpAnim.value
        val velocityDpPerMs = with(density) { (velocityPxPerSec / 1000f).toDp().value }
        rawDragDp = 0f
        isDragging = false
        if (currentOffsetDp <= 0f) return

        if (shouldDismissPlayerOnPullRelease(currentOffsetDp, velocityDpPerMs)) {
            commitSmoothDismiss()
        } else {
            val reduced = reducedMotionProvider()
            scope.launch {
                offsetDpAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = resolveStageDuration(PULL_RETURN_DURATION_MS, reduced),
                        easing = if (reduced) LinearEasing else ElymsMotion.emphasizedDecel,
                    ),
                )
            }
        }
    }

    private fun commitSmoothDismiss() {
        isDismissing = true
        val reduced = reducedMotionProvider()
        val targetDp = with(density) { (stageHeightPx * PULL_EXIT_FRACTION).toDp().value }
            .coerceAtLeast(offsetDpAnim.value + 160f)
        val duration = resolveStageDuration(PULL_EXIT_DURATION_MS, reduced)
        val easing = if (reduced) LinearEasing else ElymsMotion.standardFluid
        scope.launch {
            val slideJob = launch {
                offsetDpAnim.animateTo(targetDp, tween(duration, easing = easing))
            }
            val fadeJob = launch {
                alphaAnim.animateTo(0f, tween(duration, easing = easing))
            }
            slideJob.join()
            fadeJob.join()
            onDismissCommitted()
            offsetDpAnim.snapTo(0f)
            alphaAnim.snapTo(1f)
            isDismissing = false
        }
    }

    /** 仅当嵌套滚动子列表置顶且产生剩余向下拖拽时移交下拉收起，向上拉回时优先收回舞台位移。 */
    val nestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (available.y < 0f && (offsetDpAnim.value > 0f || rawDragDp > 0f)) {
                onDragDeltaPx(available.y)
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (available.y > 0f) {
                onDragDeltaPx(available.y)
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (offsetDpAnim.value > 0f || isDragging) {
                onDragRelease(available.y)
                return available
            }
            return Velocity.Zero
        }
    }
}

@Composable
internal fun rememberPlayerPullDismissState(
    onDismissCommitted: () -> Unit,
): PlayerPullDismissState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val reduced = isReducedMotionEnabled()
    val reducedState = androidx.compose.runtime.rememberUpdatedState(reduced)
    val dismissState = androidx.compose.runtime.rememberUpdatedState(onDismissCommitted)
    return remember(scope, density) {
        PlayerPullDismissState(
            scope = scope,
            density = density,
            reducedMotionProvider = { reducedState.value },
            onDismissCommitted = { dismissState.value() },
        )
    }
}

/** 挂在播放舞台上的垂直下拉拖拽监听（进度条横向拖拽消费事件，互不冲突）。 */
internal fun Modifier.playerPullToDismiss(
    state: PlayerPullDismissState,
    enabled: Boolean,
): Modifier = if (!enabled) this else pointerInput(state) {
    val tracker = VelocityTracker()
    detectVerticalDragGestures(
        onDragStart = { tracker.resetTracking() },
        onVerticalDrag = { change, dragAmount ->
            tracker.addPosition(change.uptimeMillis, change.position)
            if (dragAmount > 0f || state.offsetDp > 0f || state.isDragging) {
                state.onDragDeltaPx(dragAmount)
            }
        },
        onDragEnd = {
            val vy = tracker.calculateVelocity().y
            state.onDragRelease(vy)
        },
        onDragCancel = {
            state.onDragRelease(0f)
        },
    )
}

/** 将下拉位移、缩放与圆角应用到播放舞台本体（仅在拉动/退场时生效，静止与 FLIP 时零变换）。 */
internal fun Modifier.applyPlayerPullTransform(
    pullState: PlayerPullDismissState,
    queueBackdropScale: Float = 1f,
): Modifier = graphicsLayer {
    val offset = pullState.offsetDp
    val pullActive = offset > 0f || pullState.isDismissing
    val pullVisual = if (pullActive) computePullVisualTransform(offset) else null
    val combinedScale = (pullVisual?.scale ?: 1f) * queueBackdropScale
    if (combinedScale != 1f) {
        scaleX = combinedScale
        scaleY = combinedScale
    }
    if (pullActive) {
        translationY = offset.dp.toPx()
        alpha = pullState.alpha
        val radius = pullVisual?.cornerRadiusDp ?: 0f
        if (radius > 0f) {
            shape = RoundedCornerShape(radius.dp)
            clip = true
        }
    }
}

/**
 * 播放页与歌词同台共用的宣白纸基 + 三层电影胶片柔焦光晕（§2.1D / §6.4）：
 * - L1 顶光漫射（72%）、L2 暖主色柔晕（19%）、L3 冷平衡晕（13%）；
 * - 切曲 600ms Standard Fluid 跨色相平滑流转；屏幕 54% 纵深以下衰减归零，确保文字对比度恒 > 7:1；
 * - 降级到 LEVEL_2 / LEVEL_3 时退回纯纸基画布。
 */
@Composable
internal fun FilmAuraStageBackground(
    aura: FilmAura,
    level: AnimationLevel = AnimationLevel.LEVEL_0,
    modifier: Modifier = Modifier,
) {
    val colors = LocalElymsColors.current
    if (level == AnimationLevel.LEVEL_2 || level == AnimationLevel.LEVEL_3) {
        Box(modifier.fillMaxSize().background(colors.canvas))
        return
    }
    val reduced = isReducedMotionEnabled()
    val duration = if (reduced || level == AnimationLevel.LEVEL_1) REDUCED_MOTION_DURATION_MS else FolioAura.CrossfadeMs
    val easing = if (reduced) LinearEasing else ElymsMotion.standardFluid
    val spec = tween<Color>(duration, easing = easing)

    val light by animateColorAsState(aura.auraLight, spec, label = "光晕顶光")
    val warm by animateColorAsState(aura.auraWarm, spec, label = "光晕暖色")
    val deep by animateColorAsState(aura.auraDeep, spec, label = "光晕冷色")

    Box(
        modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                onDrawBehind {
                    drawRect(colors.canvas)

                    // L1 顶光漫射（50%, 4%），覆盖 108% × 46%，72% 不透明。
                    drawOvalAura(
                        color = light.copy(alpha = FolioAura.light.alpha),
                        center = Offset(w * FolioAura.light.x, h * FolioAura.light.y),
                        radiusX = w * FolioAura.light.width * 0.56f,
                        radiusY = h * FolioAura.light.height * 0.65f,
                    )
                    // L2 暖主色柔晕（20%, 24%），覆盖 72% × 42%，19% 不透明。
                    drawOvalAura(
                        color = warm.copy(alpha = FolioAura.warm.alpha),
                        center = Offset(w * FolioAura.warm.x, h * FolioAura.warm.y),
                        radiusX = w * FolioAura.warm.width * 0.56f,
                        radiusY = h * FolioAura.warm.height * 0.52f,
                    )
                    // L3 冷深色平衡晕（84%, 34%），覆盖 68% × 40%，13% 不透明。
                    drawOvalAura(
                        color = deep.copy(alpha = FolioAura.deep.alpha),
                        center = Offset(w * FolioAura.deep.x, h * FolioAura.deep.y),
                        radiusX = w * FolioAura.deep.width * 0.56f,
                        radiusY = h * FolioAura.deep.height * 0.48f,
                    )

                    // 54% 纵深以下线性归零至纯纸基，保证曲名/控件/歌词稳定高对比。
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.36f to colors.canvas.copy(alpha = 0f),
                            FolioAura.FadeEnd to colors.canvas,
                            1f to colors.canvas,
                            startY = 0f,
                            endY = h,
                        ),
                    )
                }
            },
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOvalAura(
    color: Color,
    center: Offset,
    radiusX: Float,
    radiusY: Float,
) {
    if (radiusX <= 0f || radiusY <= 0f) return
    val ratioY = radiusY / radiusX
    scale(scaleX = 1f, scaleY = ratioY, pivot = center) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to color,
                0.55f to color.copy(alpha = color.alpha * 0.42f),
                1f to Color.Transparent,
                center = center,
                radius = radiusX,
            ),
            radius = radiusX,
            center = center,
        )
    }
}

/**
 * 胶片渐变封面首帧兜底绘制（§6.3）：按确定性 [FilmAura] 四色梯度与细线同心圆绘制，保证 FLIP 零白屏。
 */
@Composable
internal fun FilmCoverArtwork(
    aura: FilmAura,
    showCenterDot: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.fillMaxSize()) {
        drawRect(
            Brush.linearGradient(
                colors = listOf(aura.auraLight, aura.auraWarm, aura.auraDeep, aura.auraDark),
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height),
            ),
        )
        val minDim = size.minDimension
        val strokeWidth = ElymsSpacing.hairline.toPx()
        val ringColor = Color.White.copy(alpha = 0.36f)
        drawCircle(ringColor, minDim * 0.36f, style = Stroke(strokeWidth))
        drawCircle(ringColor.copy(alpha = 0.24f), minDim * 0.24f, style = Stroke(strokeWidth))
        if (showCenterDot) {
            drawCircle(Color.White.copy(alpha = 0.42f), minDim * 0.055f, style = Stroke(strokeWidth))
            drawCircle(Color.White.copy(alpha = 0.28f), minDim * 0.022f)
        }
    }
}
