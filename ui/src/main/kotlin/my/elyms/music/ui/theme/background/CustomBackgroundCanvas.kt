package my.elyms.music.ui.theme.background

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.player.REDUCED_MOTION_DURATION_MS
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.LocalThemeConfig

/**
 * 自定义背景核心图像绘制层：
 * - 按 `CustomBackgroundFraming` 集中取景参数（124% 过扫出血 + 缩放 + 平移）以等比 `cover` 铺满容器，杜绝黑边与魔法数；
 * - API 31+ 使用硬件 `BlurEffect(TileMode.Clamp)`；API 29–30 自动切至网关缓存的轻量化软件模糊图兜底。
 */
@Composable
internal fun CustomBackgroundImageLayer(
    bitmap: ImageBitmap,
    fileName: String?,
    transform: CustomBackgroundFraming.ResolvedCropTransform,
    modifier: Modifier = Modifier,
    blurScale: Float = 1f,
    imageAlpha: Float = 1f,
) {
    val gateway = LocalCustomBackgroundGateway.current
    val effectiveBlurDp = (transform.blurDp * blurScale).coerceIn(0f, CustomBackgroundFraming.MAX_BLUR_DP)
    val useHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && effectiveBlurDp > 0.25f
    val compatBlurBucket = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && effectiveBlurDp >= 1f) {
        effectiveBlurDp.roundToInt().coerceIn(1, 24)
    } else {
        0
    }

    val drawnBitmap by produceState(
        initialValue = bitmap,
        key1 = bitmap,
        key2 = fileName,
        key3 = compatBlurBucket,
    ) {
        value = if (compatBlurBucket > 0 && !fileName.isNullOrBlank()) {
            gateway.loadBlurredBitmapCompat(fileName, compatBlurBucket) ?: bitmap
        } else {
            bitmap
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer {
                if (useHardwareBlur) {
                    val radiusPx = effectiveBlurDp.dp.toPx().coerceAtLeast(1f)
                    renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
                }
            },
    ) {
        val vw = size.width
        val vh = size.height
        if (vw <= 1f || vh <= 1f) return@Canvas
        val imgW = drawnBitmap.width.toFloat().coerceAtLeast(1f)
        val imgH = drawnBitmap.height.toFloat().coerceAtLeast(1f)

        // 先按过扫图框（1.24 * scale）执行等比 cover，再按 posX/posY 百分比平移
        val boxW = vw * transform.effectiveScale
        val boxH = vh * transform.effectiveScale
        val coverScale = max(boxW / imgW, boxH / imgH)
        val dstW = (imgW * coverScale).roundToInt().coerceAtLeast(1)
        val dstH = (imgH * coverScale).roundToInt().coerceAtLeast(1)
        val (tx, ty) = transform.translationPx(vw, vh)
        val dstLeft = ((vw - dstW) * 0.5f + tx).roundToInt()
        val dstTop = ((vh - dstH) * 0.5f + ty).roundToInt()

        drawImage(
            image = drawnBitmap,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(drawnBitmap.width, drawnBitmap.height),
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = IntSize(dstW, dstH),
            alpha = imageAlpha.coerceIn(0f, 1f),
        )
    }
}

/**
 * 渲染面 ①：全局列表底幕（推荐 / 搜索 / 我的·歌单 / 我的·我喜欢 / 空态 / 迷你条下方）。
 * - 星澜夜：深靛基础压暗 `baseDim` + 顶/中/底三段不可关闭渐进护栏罩；
 * - 银霜晨 / 柔光留声册：72% 霜白 / 76% 纸基磨砂幕 + 渐进纸面罩（确保卡片外侧页眉深墨字对比度恒 > 12:1）。
 */
@Composable
internal fun CustomBackgroundGlobalBackdrop(
    active: ActiveCustomBackground,
    modifier: Modifier = Modifier,
    themeIdOverride: ThemeId? = null,
    variantOverride: AstralVariant? = null,
    blurScale: Float = 1f,
) {
    val themeConfig = LocalThemeConfig.current
    val themeId = themeIdOverride ?: themeConfig.currentThemeId
    val variant = variantOverride ?: themeConfig.astral.variant
    val transform = remember(active.config) { CustomBackgroundFraming.resolveTransform(active.config) }
    val polarity = remember(themeId, variant) {
        CustomBackgroundPolarity.resolve(themeId, variant, CustomBgSurface.GLOBAL_LIST)
    }
    val eval = active.evaluation

    Box(modifier = modifier.fillMaxSize().background(polarity.baseScrimColor)) {
        CustomBackgroundImageLayer(
            bitmap = active.bitmap,
            fileName = active.fileName,
            transform = transform,
            blurScale = blurScale,
            modifier = Modifier.fillMaxSize(),
        )
        when (polarity.scrimMode) {
            CustomBgScrimMode.DARK_SCRIM_LIGHT_INK -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(polarity.baseScrimColor.copy(alpha = eval.baseDim)),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.00f to polarity.baseScrimColor.copy(alpha = eval.zoneTop),
                                0.22f to polarity.baseScrimColor.copy(alpha = 0.04f),
                                0.46f to polarity.baseScrimColor.copy(alpha = 0.06f),
                                0.66f to polarity.baseScrimColor.copy(alpha = eval.zoneMid),
                                1.00f to polarity.baseScrimColor.copy(alpha = eval.zoneBot),
                            ),
                        ),
                )
            }

            CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK -> {
                val baseAlpha = polarity.fixedBaseVeilAlpha ?: CustomBackgroundPolarity.FOLIO_PAPER_BASE_ALPHA
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(polarity.baseScrimColor.copy(alpha = baseAlpha)),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.00f to polarity.baseScrimColor.copy(alpha = polarity.veilTopAlpha),
                                0.45f to polarity.baseScrimColor.copy(alpha = polarity.veilMidAlpha),
                                1.00f to polarity.baseScrimColor.copy(alpha = polarity.veilBottomAlpha),
                            ),
                        ),
                )
            }
        }
    }
}

/**
 * 渲染面 ②：播放页与逐字歌词同台底幕。
 * 遵循 §7.4 极性保护：无论星澜夜、银霜晨还是柔光留声册，均统一采用深靛双层护栏罩配高对比浅字；
 * 切至逐字歌词态仅微降图像不透明度（零平移、零缩放），确保歌词活动行与次要行清晰可读。
 */
@Composable
internal fun CustomBackgroundPlayerBackdrop(
    active: ActiveCustomBackground,
    inLyrics: Boolean,
    modifier: Modifier = Modifier,
    blurScale: Float = 1f,
) {
    val transform = remember(active.config) { CustomBackgroundFraming.resolveTransform(active.config) }
    val eval = active.evaluation
    val reduced = isReducedMotionEnabled()
    val imageAlpha by animateFloatAsState(
        targetValue = if (inLyrics) CustomBackgroundFraming.LYRICS_STAGE_BG_IMAGE_ALPHA else 1f,
        animationSpec = tween(
            durationMillis = if (reduced) REDUCED_MOTION_DURATION_MS else 360,
            easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
        ),
        label = "自定义背景歌词态亮度",
    )
    val scrim = CustomBackgroundPolarity.DarkGuardrailScrimColor

    Box(modifier = modifier.fillMaxSize().background(scrim)) {
        CustomBackgroundImageLayer(
            bitmap = active.bitmap,
            fileName = active.fileName,
            transform = transform,
            blurScale = blurScale,
            imageAlpha = imageAlpha,
            modifier = Modifier.fillMaxSize(),
        )
        // Layer A: 全图基础压暗（已硬锁 >= alpha_floor）
        Box(
            Modifier
                .fillMaxSize()
                .background(scrim.copy(alpha = eval.baseDim)),
        )
        // Layer B: 不可关闭三段文字/播控渐进保护罩（顶栏 0–22%、底部 56–100%）
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to scrim.copy(alpha = eval.zoneTop),
                        0.22f to scrim.copy(alpha = 0.04f),
                        0.46f to scrim.copy(alpha = 0.06f),
                        0.66f to scrim.copy(alpha = eval.zoneMid),
                        1.00f to scrim.copy(alpha = eval.zoneBot),
                    ),
                ),
        )
    }
}

/**
 * 渲染面 ③：推荐页主视觉卡片背景。
 * 遵循 §7.4：左下标题区与顶/底边缘叠加双向不可关闭深色渐进护栏罩，确保主视觉浅色标题恒定高对比。
 */
@Composable
internal fun CustomBackgroundHeroBackdrop(
    active: ActiveCustomBackground,
    modifier: Modifier = Modifier,
    blurScale: Float = 1f,
) {
    val transform = remember(active.config) { CustomBackgroundFraming.resolveTransform(active.config) }
    val eval = active.evaluation
    val scrim = CustomBackgroundPolarity.DarkGuardrailScrimColor

    Box(modifier = modifier.fillMaxSize().background(scrim)) {
        CustomBackgroundImageLayer(
            bitmap = active.bitmap,
            fileName = active.fileName,
            transform = transform,
            blurScale = blurScale,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(scrim.copy(alpha = eval.baseDim)),
        )
        // 左下标题区强护栏斜向罩（对齐原型 `.hero-custom-bg .cbg-guardrail` 74deg）
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.linearGradient(
                    0.00f to scrim.copy(alpha = eval.zoneBot),
                    0.48f to scrim.copy(alpha = eval.zoneMid),
                    0.84f to scrim.copy(alpha = 0.14f),
                    start = Offset(0f, size.height),
                    end = Offset(size.width * 0.92f, size.height * 0.18f),
                ),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    0.00f to scrim.copy(alpha = eval.zoneTop.coerceAtMost(0.60f)),
                    0.38f to scrim.copy(alpha = 0.08f),
                    1.00f to scrim.copy(alpha = eval.zoneBot),
                ),
            )
        }
    }
}

/**
 * 主题管理页当前背景 `48×64dp` 自定义图缩略预览（§5.3：自定义图按居中+裁剪参数与基础压暗呈现）。
 */
@Composable
internal fun CustomBackgroundThumbnail(
    active: ActiveCustomBackground,
    modifier: Modifier = Modifier,
) {
    val transform = remember(active.config) { CustomBackgroundFraming.resolveTransform(active.config) }
    val scrim = CustomBackgroundPolarity.DarkGuardrailScrimColor
    Box(modifier = modifier.background(scrim)) {
        CustomBackgroundImageLayer(
            bitmap = active.bitmap,
            fileName = active.fileName,
            transform = transform,
            blurScale = 0.25f,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(scrim.copy(alpha = (active.evaluation.baseDim * 0.65f).coerceIn(0f, 0.55f))),
        )
    }
}
