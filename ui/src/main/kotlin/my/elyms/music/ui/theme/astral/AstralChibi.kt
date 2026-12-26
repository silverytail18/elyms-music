package my.elyms.music.ui.theme.astral

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.sin
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.shell.LocalBackdrop
import my.elyms.music.ui.shell.paperEdges
import my.elyms.music.ui.theme.ElevationLevel
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.ElymsRadius
import my.elyms.music.ui.theme.ElymsSpacing
import my.elyms.music.ui.theme.LocalAstralPalette
import my.elyms.music.ui.theme.LocalElymsColors
import my.elyms.music.ui.theme.LocalElymsTypography
import my.elyms.music.ui.theme.LocalThemeConfig
import my.elyms.music.ui.theme.ShadowLayer
import my.elyms.music.ui.theming.computeAllowChibiMotion
import my.elyms.music.ui.theming.rememberChibiSystemRestrictions

/** 规格 §4.2 四张 Q 版定选静态 WebP 资产路径（生产路线：静态图 + Compose 动画驱动）。 */
object AstralChibiAssets {
    const val CHIBI_01_LISTENING = "theme/astral/chibi_01_listening.webp"
    const val CHIBI_02_WAVING = "theme/astral/chibi_02_waving.webp"
    const val CHIBI_03_DANCING = "theme/astral/chibi_03_dancing.webp"
    const val CHIBI_04_SLEEPY = "theme/astral/chibi_04_sleepy.webp"
    /** 原图高宽比 1408 × 1568 ≈ 0.898。 */
    const val ASPECT_RATIO = 1408f / 1568f
}

/** 01 陪伴角播放联动状态机（§4.2 全主题唯一全套播放状态联动）。 */
enum class CompanionPlaybackState {
    IDLE,
    PLAYING,
    PAUSED,
}

/** 实时计算三合一从严守卫结果（与配置页 `ChibiMotionNotice` 共用同一系统限制观测）。 */
@Composable
internal fun rememberAllowChibiMotion(): Boolean {
    val config = LocalThemeConfig.current
    val restrictions = rememberChibiSystemRestrictions()
    val composeReduced = isReducedMotionEnabled()
    return computeAllowChibiMotion(
        themeId = config.currentThemeId,
        chibiMotionConfig = config.astral.chibiMotion,
        isPowerSaveMode = restrictions.isPowerSaveMode,
        isReducedMotion = restrictions.isReducedMotion || composeReduced,
    )
}

/**
 * 规格 §4.1 统一磨砂徽章画框（Frosted Nocturnal Medallion）：
 * - 外框 3dp 内衬磨砂玻璃底（夜 `rgba(34,31,66,0.56)` / 晨 `rgba(255,255,255,0.78)`）
 * - `0.5dp` 银紫微光描边 + `10dp` 背景模糊（API 31+ / API 29-30 优雅回落高不透明底）+ 顶缘微高光
 * - 内图圆角减 `3dp` 严格同心嵌套。
 */
@Composable
internal fun ChibiMedallionFrame(
    assetPath: String,
    contentDescriptionText: String,
    width: Dp,
    modifier: Modifier = Modifier,
    outerRadius: Dp = 18.dp,
    colorFilter: ColorFilter? = null,
) {
    val palette = LocalAstralPalette.current ?: return
    val bitmap = rememberAstralImageBitmap(assetPath)
    val framePadding = 3.dp
    val innerRadius = (outerRadius - framePadding).coerceAtLeast(2.dp)
    val backdrop = LocalBackdrop.current
    val shadowLevel = remember(palette) {
        ElevationLevel(
            surface = Color.Transparent,
            shadows = listOf(
                ShadowLayer(
                    y = if (palette.isDark) 12.dp else 10.dp,
                    blur = if (palette.isDark) 26.dp else 24.dp,
                    alpha = palette.chibiShadow.alpha,
                    color = palette.shadowBase,
                ),
            ),
            highlight = palette.topEdgeHighlight,
            rim = palette.chibiRim,
        )
    }
    val fallbackBg = if (backdrop == null) {
        palette.chibiBg.copy(alpha = (palette.chibiBg.alpha + 0.16f).coerceAtMost(0.92f))
    } else {
        palette.chibiBg
    }

    Box(
        modifier = modifier
            .width(width)
            .aspectRatio(AstralChibiAssets.ASPECT_RATIO)
            .paperEdges(shadowLevel, outerRadius)
            .clip(RoundedCornerShape(outerRadius))
            .then(if (backdrop == null) Modifier.background(fallbackBg) else Modifier)
            .border(ElymsSpacing.hairline, palette.chibiRim, RoundedCornerShape(outerRadius))
            .drawBehind {
                val edge = ElymsSpacing.hairline.toPx()
                val r = outerRadius.toPx().coerceAtMost(size.minDimension / 2f)
                drawLine(
                    palette.topEdgeHighlight,
                    Offset(r, edge / 2f),
                    Offset(size.width - r, edge / 2f),
                    edge,
                )
            }
            .semantics { contentDescription = contentDescriptionText },
    ) {
        if (backdrop != null) {
            var origin by remember { mutableStateOf(Offset.Zero) }
            Box(
                Modifier
                    .matchParentSize()
                    .onGloballyPositioned { origin = it.positionInRoot() }
                    .graphicsLayer {
                        renderEffect = BlurEffect(10.dp.toPx(), 10.dp.toPx(), TileMode.Clamp)
                    }
                    .drawBehind {
                        val delta = backdrop.origin - origin
                        translate(delta.x, delta.y) { drawLayer(backdrop.layer) }
                    },
            )
            Box(Modifier.matchParentSize().background(palette.chibiBg))
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(framePadding)
                .clip(RoundedCornerShape(innerRadius)),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * 规格 §4.2 · 02 挥手拿手机（启动迎人层）：
 * - 轻摆 `rotate(-1.5° ↔ +1.5°)` + `ty(0 ↔ -3px)`，周期 `3.6s ease-in-out`，锚点底心 `50% 88%`；
 * - 从严守卫关闭时立刻冻结呈静态图。
 */
@Composable
internal fun Chibi02SplashWaving(
    width: Dp,
    allowMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val swayPhase = if (allowMotion) {
        val infinite = rememberInfiniteTransition(label = "启动02迎人轻摆")
        val value by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "轻摆相位",
        )
        value
    } else {
        0.5f
    }

    ChibiMedallionFrame(
        assetPath = AstralChibiAssets.CHIBI_02_WAVING,
        contentDescriptionText = "曳尔沐 Q 版 · 挥手迎人",
        width = width,
        outerRadius = 22.dp,
        modifier = modifier.graphicsLayer {
            if (allowMotion) {
                transformOrigin = TransformOrigin(0.50f, 0.88f)
                rotationZ = -1.5f + 3.0f * swayPhase
                translationY = -3f * sin(swayPhase * Math.PI.toFloat())
            }
        },
    )
}

/**
 * 规格 §4.2 · 01 戴耳机听歌（播放页封面区右下外缘陪伴栖息位）：
 * - 待机：轻呼吸 `scale(1 ↔ 1.016) + ty(0 ↔ -2.2px)`，`4.4s`
 * - 播放：轻律动 `ty(0 ↔ -4.5px) + rotate(±0.9°)`，`1.4s` + 耳机旁两枚青色小音符微浮
 * - 暂停：`420ms StandardFluid` 缓动收势（`rotate(4.5°) + ty(4px)`，冻结律动并微降饱和 0.84 / 亮度 0.92，禁硬切）
 * - 收藏成功事件：叠加单次小跳（`480ms Decel`，跃高 `9px`）
 * - 三合一从严守卫关闭时立刻冻结全部动画与姿态偏移，直呈静态图。
 */
@Composable
internal fun Chibi01PlayerCompanion(
    playbackState: CompanionPlaybackState,
    width: Dp,
    favoriteHopToken: Int,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val allowMotion = rememberAllowChibiMotion()

    // 暂停收势 420ms StandardFluid 缓动（从严守卫关闭时归 0 冻结）
    val pausedProgress by animateFloatAsState(
        targetValue = if (allowMotion && playbackState == CompanionPlaybackState.PAUSED) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (allowMotion) 420 else 0,
            easing = if (allowMotion) ElymsMotion.standardFluid else LinearEasing,
        ),
        label = "01暂停收势",
    )

    // 收藏成功单次小跳（480ms Decel，跃高 9px）
    val hopProgress = remember { Animatable(0f) }
    LaunchedEffect(favoriteHopToken, allowMotion) {
        if (favoriteHopToken > 0 && allowMotion) {
            hopProgress.snapTo(0f)
            hopProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 480, easing = ElymsMotion.emphasizedDecel),
            )
            hopProgress.snapTo(0f)
        } else {
            hopProgress.snapTo(0f)
        }
    }

    // 待机呼吸 4.4s（2200ms 往返）
    val idlePhase = if (allowMotion && playbackState == CompanionPlaybackState.IDLE) {
        val infinite = rememberInfiniteTransition(label = "01待机呼吸")
        val v by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "待机呼吸相位",
        )
        v
    } else {
        0f
    }

    // 播放轻律动 1.4s（700ms 往返）
    val playPhase = if (allowMotion && playbackState == CompanionPlaybackState.PLAYING) {
        val infinite = rememberInfiniteTransition(label = "01播放律动")
        val v by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(700, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "播放律动相位",
        )
        v
    } else {
        0f
    }

    // 耳机旁两枚青色小音符微浮（仅播放态且允许动态）
    val notePhase = if (allowMotion && playbackState == CompanionPlaybackState.PLAYING) {
        val infinite = rememberInfiniteTransition(label = "01青色音符")
        val v by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "音符相位",
        )
        v
    } else {
        -1f
    }

    val pausedColorFilter = remember(pausedProgress, allowMotion) {
        if (!allowMotion || pausedProgress <= 0.01f) {
            null
        } else {
            val sat = 1f - 0.16f * pausedProgress
            val bright = 1f - 0.08f * pausedProgress
            val satMat = ColorMatrix().apply { setToSaturation(sat) }
            val brightMat = ColorMatrix(
                floatArrayOf(
                    bright, 0f, 0f, 0f, 0f,
                    0f, bright, 0f, 0f, 0f,
                    0f, 0f, bright, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            ColorFilter.colorMatrix(ColorMatrix(multiplyColorMatrix5x4(brightMat.values, satMat.values)))
        }
    }

    val hopT = hopProgress.value
    val hopArc = if (hopT > 0f && hopT < 1f) sin(hopT * Math.PI.toFloat()) else 0f
    val hopTy = -9f * hopArc
    val hopScale = 1f + 0.04f * hopArc

    val outerTy = if (allowMotion) 4f * pausedProgress + hopTy else 0f
    val outerRot = if (allowMotion) 4.5f * pausedProgress else 0f

    val innerTy = when {
        !allowMotion -> 0f
        playbackState == CompanionPlaybackState.PLAYING -> -4.5f * playPhase
        playbackState == CompanionPlaybackState.IDLE -> -2.2f * idlePhase
        else -> 0f
    }
    val innerRot = when {
        !allowMotion -> 0f
        playbackState == CompanionPlaybackState.PLAYING -> -0.9f + 1.8f * playPhase
        else -> 0f
    }
    val innerScale = when {
        !allowMotion -> 1f
        playbackState == CompanionPlaybackState.IDLE -> (1f + 0.016f * idlePhase) * hopScale
        else -> hopScale
    }

    Box(modifier = modifier) {
        // 耳机旁两枚青色小音符（仅播放且 allowChibiMotion == true）
        if (notePhase >= 0f) {
            FloatingCyanNotes(
                phase = notePhase,
                color = palette.gemBright,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-18).dp, y = (-8).dp)
                    .size(width = 28.dp, height = 38.dp),
            )
        }

        ChibiMedallionFrame(
            assetPath = AstralChibiAssets.CHIBI_01_LISTENING,
            contentDescriptionText = "曳尔沐 Q 版 · 戴耳机陪伴",
            width = width,
            outerRadius = 16.dp,
            colorFilter = pausedColorFilter,
            modifier = Modifier.graphicsLayer {
                translationY = outerTy + innerTy
                rotationZ = outerRot + innerRot
                scaleX = innerScale
                scaleY = innerScale
            },
        )
    }
}

@Composable
private fun FloatingCyanNotes(
    phase: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        fun drawNote(p: Float, baseX: Float, baseY: Float, sz: Float) {
            val alpha = when {
                p < 0.30f -> (p / 0.30f) * 0.88f
                else -> (1f - (p - 0.30f) / 0.70f) * 0.88f
            }.coerceIn(0f, 0.88f)
            val dy = 4f - 19f * p
            val x = baseX
            val y = baseY + dy
            // 简洁八分音符（圆符头 + 符干 + 符尾）
            val headR = sz * 0.24f
            drawCircle(color.copy(alpha = alpha), radius = headR, center = Offset(x + headR, y + sz * 0.78f))
            val stemX = x + headR * 1.85f
            drawLine(
                color = color.copy(alpha = alpha),
                start = Offset(stemX, y + sz * 0.75f),
                end = Offset(stemX, y + sz * 0.14f),
                strokeWidth = (sz * 0.12f).coerceAtLeast(1.2f),
            )
            val flag = Path().apply {
                moveTo(stemX, y + sz * 0.14f)
                cubicTo(
                    stemX + sz * 0.36f, y + sz * 0.20f,
                    stemX + sz * 0.40f, y + sz * 0.44f,
                    stemX + sz * 0.12f, y + sz * 0.50f,
                )
            }
            drawPath(flag, color = color.copy(alpha = alpha), style = androidx.compose.ui.graphics.drawscope.Stroke(width = (sz * 0.12f).coerceAtLeast(1.2f)))
        }
        drawNote(phase, size.width * 0.12f, size.height * 0.55f, 12.dp.toPx())
        val phase2 = (phase + 0.464f) % 1f // 1.3s / 2.8s ≈ 0.464 错相
        drawNote(phase2, size.width * 0.52f, size.height * 0.35f, 9.5.dp.toPx())
    }
}

/**
 * 规格 §4.2 · 03 跳舞唱歌（「我的 → 我喜欢」页头陪伴卡，图本身恒为静态）。
 */
@Composable
internal fun Chibi03LikedHeaderCard(
    trackCount: Int?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ElymsRadius.card))
            .background(colors.surfaceElevated)
            .border(ElymsSpacing.hairline, colors.hairlineRim, RoundedCornerShape(ElymsRadius.card))
            .drawBehind {
                val edge = ElymsSpacing.hairline.toPx()
                val r = ElymsRadius.card.toPx()
                drawLine(palette.topEdgeHighlight, Offset(r, edge / 2f), Offset(size.width - r, edge / 2f), edge)
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ChibiMedallionFrame(
            assetPath = AstralChibiAssets.CHIBI_03_DANCING,
            contentDescriptionText = "曳尔沐 Q 版 · 我喜欢陪伴",
            width = 56.dp,
            outerRadius = 14.dp,
        )
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AstralMicroPetalPrefix(size = 7.dp)
                Text("我喜欢的旋律", style = type.sectionTitle, color = colors.inkPrimary)
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (trackCount != null && trackCount > 0) {
                    "已收藏 $trackCount 首 · 与曳尔沐静听夜色"
                } else {
                    "轻点曲目旁花瓣收藏心仪乐章"
                },
                style = type.metaCaption,
                color = colors.inkSecondary,
            )
        }
    }
}

/**
 * 规格 §4.2 · 04 抱星星枕头（空态占位，恒静态；切回柔光留声册时自动回到基底无角色圆章）。
 */
@Composable
internal fun Chibi04EmptyMedallion(
    modifier: Modifier = Modifier,
    width: Dp = 84.dp,
) {
    ChibiMedallionFrame(
        assetPath = AstralChibiAssets.CHIBI_04_SLEEPY,
        contentDescriptionText = "曳尔沐 Q 版 · 静谧空态",
        width = width,
        outerRadius = 20.dp,
        modifier = modifier,
    )
}
