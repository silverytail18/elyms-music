package my.elyms.music.ui.theme.astral

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import my.elyms.music.domain.AstralVariant
import my.elyms.music.ui.player.REDUCED_MOTION_DURATION_MS
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.player.motion.AnimationLevel
import my.elyms.music.ui.theme.AstralPalette
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.FilmAura
import my.elyms.music.ui.theme.FolioAura
import my.elyms.music.ui.theme.LocalAstralPalette
import my.elyms.music.ui.theme.LocalThemeConfig

/** 溯星澜主题内置静态位图资产内存缓存（从 `:ui` assets 懒加载解码，切页/切变体零重复解码）。 */
internal object AstralAssetCache {
    private val bitmaps = ConcurrentHashMap<String, ImageBitmap>()

    fun getCached(assetPath: String): ImageBitmap? = bitmaps[assetPath]

    suspend fun load(context: Context, assetPath: String): ImageBitmap? {
        bitmaps[assetPath]?.let { return it }
        return withContext(Dispatchers.IO) {
            bitmaps[assetPath] ?: runCatching {
                context.assets.open(assetPath).use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()?.also { decoded ->
                bitmaps[assetPath] = decoded
            }
        }
    }
}

@Composable
internal fun rememberAstralImageBitmap(assetPath: String): ImageBitmap? {
    val context = LocalContext.current
    val cached = AstralAssetCache.getCached(assetPath)
    val state by produceState(initialValue = cached, key1 = assetPath) {
        if (value == null) {
            value = AstralAssetCache.load(context, assetPath)
        }
    }
    return state
}

/**
 * 规格 §5.4 银霜晨变体光河原图色相/反相校准矩阵：
 * 等效 CSS `invert(0.91) hue-rotate(178deg) saturate(s) brightness(1.06) contrast(c)`。
 */
internal fun buildDawnRiverColorMatrix(
    saturation: Float = 0.84f,
    brightness: Float = 1.06f,
    contrast: Float = 0.90f,
    invertAmount: Float = 0.91f,
    hueRotateDeg: Float = 178f,
): ColorMatrix {
    // 1. invert(p): c' = (1 - 2p) * c + p * 255
    val invScale = 1f - 2f * invertAmount
    val invOff = invertAmount * 255f
    val mInvert = floatArrayOf(
        invScale, 0f, 0f, 0f, invOff,
        0f, invScale, 0f, 0f, invOff,
        0f, 0f, invScale, 0f, invOff,
        0f, 0f, 0f, 1f, 0f,
    )

    // 2. W3C SVG/CSS hue-rotate(theta)
    val rad = hueRotateDeg * PI / 180.0
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    val mHue = floatArrayOf(
        0.213f + c * 0.787f - s * 0.213f, 0.715f - c * 0.715f - s * 0.715f, 0.072f - c * 0.072f + s * 0.928f, 0f, 0f,
        0.213f - c * 0.213f + s * 0.143f, 0.715f + c * 0.285f + s * 0.140f, 0.072f - c * 0.072f - s * 0.283f, 0f, 0f,
        0.213f - c * 0.213f - s * 0.787f, 0.715f - c * 0.715f + s * 0.715f, 0.072f + c * 0.928f + s * 0.072f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    // 3. saturate(sat)
    val sr = (1f - saturation) * 0.213f
    val sg = (1f - saturation) * 0.715f
    val sb = (1f - saturation) * 0.072f
    val mSat = floatArrayOf(
        sr + saturation, sg, sb, 0f, 0f,
        sr, sg + saturation, sb, 0f, 0f,
        sr, sg, sb + saturation, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    // 4. brightness(b)
    val mBright = floatArrayOf(
        brightness, 0f, 0f, 0f, 0f,
        0f, brightness, 0f, 0f, 0f,
        0f, 0f, brightness, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    // 5. contrast(k): c' = k * c + (1 - k) * 0.5 * 255
    val conOff = (1f - contrast) * 127.5f
    val mContrast = floatArrayOf(
        contrast, 0f, 0f, 0f, conOff,
        0f, contrast, 0f, 0f, conOff,
        0f, 0f, contrast, 0f, conOff,
        0f, 0f, 0f, 1f, 0f,
    )

    var combined = multiplyColorMatrix5x4(mHue, mInvert)
    combined = multiplyColorMatrix5x4(mSat, combined)
    combined = multiplyColorMatrix5x4(mBright, combined)
    combined = multiplyColorMatrix5x4(mContrast, combined)
    return ColorMatrix(combined)
}

/** 复合两个 4×5 RGBA 颜色矩阵：先应用 [first]，再应用 [second]。 */
internal fun multiplyColorMatrix5x4(second: FloatArray, first: FloatArray): FloatArray {
    val out = FloatArray(20)
    for (row in 0 until 4) {
        val r = row * 5
        for (col in 0 until 4) {
            out[r + col] =
                second[r + 0] * first[0 * 5 + col] +
                second[r + 1] * first[1 * 5 + col] +
                second[r + 2] * first[2 * 5 + col] +
                second[r + 3] * first[3 * 5 + col]
        }
        out[r + 4] =
            second[r + 0] * first[4] +
            second[r + 1] * first[9] +
            second[r + 2] * first[14] +
            second[r + 3] * first[19] +
            second[r + 4]
    }
    return out
}

/**
 * 严格按 [SceneFramingSpec] 精确绘制「光河源头」裁剪画面（零原图外光带/流光叠加）。
 */
@Composable
internal fun AstralRiverImageCropped(
    spec: SceneFramingSpec,
    modifier: Modifier = Modifier,
    variant: AstralVariant = AstralVariant.NOCTURNE,
    applyDawnInkWash: Boolean = false,
    dawnSaturation: Float = 0.84f,
    dawnContrast: Float = 0.90f,
    verticalAlphaMaskStops: List<Pair<Float, Float>>? = null,
    alphaOverride: Float? = null,
) {
    val bitmap = rememberAstralImageBitmap(spec.asset.assetPath)
    val isDawn = variant == AstralVariant.DAWN
    val targetAlpha = alphaOverride ?: spec.opacityFor(variant)
    val colorFilter = remember(isDawn, applyDawnInkWash, dawnSaturation, dawnContrast) {
        if (isDawn && applyDawnInkWash) {
            ColorFilter.colorMatrix(buildDawnRiverColorMatrix(saturation = dawnSaturation, contrast = dawnContrast))
        } else {
            null
        }
    }
    val blendMode = if (isDawn && applyDawnInkWash) BlendMode.Multiply else BlendMode.SrcOver
    val needsOffscreen = verticalAlphaMaskStops != null

    Canvas(
        modifier = modifier
            .clipToBounds()
            .then(
                if (needsOffscreen) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                else Modifier,
            ),
    ) {
        val img = bitmap ?: return@Canvas
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val src = AstralSceneFraming.computeSrcPixelRect(
            viewportWidth = size.width,
            viewportHeight = size.height,
            spec = spec,
            actualImageWidth = img.width,
            actualImageHeight = img.height,
        )
        drawImage(
            image = img,
            srcOffset = IntOffset(src.left, src.top),
            srcSize = IntSize(src.width, src.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
            alpha = targetAlpha,
            colorFilter = colorFilter,
            blendMode = blendMode,
        )
        if (verticalAlphaMaskStops != null) {
            val maskStops = verticalAlphaMaskStops.map { (stop, a) ->
                stop to Color.Black.copy(alpha = a)
            }.toTypedArray()
            drawRect(
                brush = Brush.verticalGradient(*maskStops),
                blendMode = BlendMode.DstIn,
            )
        }
    }
}

/**
 * 规格 §5.3 / §5.4 全局四层背景底幕（推荐 / 搜索 / 我的·歌单 / 我的·我喜欢 / 空态 / 迷你条下方）：
 * 1. Sky 纵渐变底（`sky0 → sky1 → sky2`）
 * 2. 静态星图连线 / 星点 / 四角耀星 / 下沿薄雾
 * 3. 「光河源头」竖图（100% × 160%、right top、≤顶部 62.5%、屏高 0/45/100% 透明遮罩、夜 0.44 / 晨 0.22 + 反相色相校准 Multiply）
 * 4. 顶光柔晕
 *
 * 当 `fx.scene=false`、自定义背景生效或主题为 Folio 时不渲染内置场景。
 */
@Composable
internal fun AstralGlobalBackdrop(
    modifier: Modifier = Modifier,
    customBackgroundAvailable: Boolean = true,
) {
    val palette = LocalAstralPalette.current ?: return
    val config = LocalThemeConfig.current
    val showScene = shouldRenderBuiltInAstralScene(config, customBackgroundAvailable)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(palette.sky0, palette.sky1, palette.sky2)),
            ),
    ) {
        if (showScene) {
            // Layer 2: 静态星图、四角耀星与下沿薄雾（无任何附加光河脉冲层）
            AstralGlobalSkyCanvas(palette = palette, modifier = Modifier.fillMaxSize())
            // Layer 3: 「光河源头」竖图按 §5.3 固定取景裁切
            AstralRiverImageCropped(
                spec = AstralSceneFraming.GlobalBackdrop,
                variant = palette.variant,
                applyDawnInkWash = true,
                dawnSaturation = 0.76f,
                dawnContrast = 0.88f,
                verticalAlphaMaskStops = AstralSceneFraming.GlobalBackdropScreenMaskStops,
                modifier = Modifier.fillMaxSize(),
            )
            // Layer 4: 顶部柔光天窗
            Canvas(Modifier.fillMaxSize()) {
                val skylightAlpha = if (palette.isDark) 0.14f else 0.26f
                drawOvalSoftGlow(
                    color = palette.accentDeep.copy(alpha = skylightAlpha),
                    center = Offset(size.width * 0.5f, size.height * 0.03f),
                    radiusX = size.width * 0.64f,
                    radiusY = size.height * 0.16f,
                )
            }
        }
    }
}

/**
 * 规格 §5.3 / §5.4 播放台与逐字歌词台共用四层背景节点：
 * - 切至歌词态仅把整体场景不透明度平缓降至 `0.56`，绝不平移或缩放背景；
 * - 严格按 `PlayerStage`（100% × 172%、right top、≤58.14%）取景，杜绝裙侧弧与脚边河线；
 * - 零附加背景流光层；三团曲目柔光右侧不透明度严格为 `0.08`。
 */
@Composable
internal fun AstralPlayerStageBackdrop(
    aura: FilmAura,
    inLyrics: Boolean,
    level: AnimationLevel = AnimationLevel.LEVEL_0,
    modifier: Modifier = Modifier,
    customBackgroundAvailable: Boolean = true,
) {
    val palette = LocalAstralPalette.current ?: return
    val config = LocalThemeConfig.current
    val showScene = shouldRenderBuiltInAstralScene(config, customBackgroundAvailable) &&
        level != AnimationLevel.LEVEL_3
    val reduced = isReducedMotionEnabled()

    val sceneAlpha by animateFloatAsState(
        targetValue = if (inLyrics) AstralSceneFraming.LYRICS_STAGE_SCENE_ALPHA else 1f,
        animationSpec = tween(
            durationMillis = if (reduced) REDUCED_MOTION_DURATION_MS else 360,
            easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
        ),
        label = "播放歌词场景透明度",
    )

    val auraDuration = if (reduced || level == AnimationLevel.LEVEL_1) REDUCED_MOTION_DURATION_MS else FolioAura.CrossfadeMs
    val auraSpec = tween<Color>(auraDuration, easing = if (reduced) LinearEasing else ElymsMotion.standardFluid)
    val auraLight by animateColorAsState(aura.auraLight, auraSpec, label = "溯星澜光晕L1")
    val auraWarm by animateColorAsState(aura.auraWarm, auraSpec, label = "溯星澜光晕L2")
    val auraDeep by animateColorAsState(aura.auraDeep, auraSpec, label = "溯星澜光晕L3")

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(palette.sky0, palette.sky1, palette.sky2)),
            ),
    ) {
        if (showScene) {
            // 封面与歌词共用同一已裁好节点，切台只调整体透明度 1.0 ↔ 0.56，零平移零缩放。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = sceneAlpha },
            ) {
                // Layer 2: 静态左上新月、星图、四角耀星、下沿薄雾
                AstralPlayerSkyCanvas(palette = palette, modifier = Modifier.fillMaxSize())
                // Layer 3: 「光河源头」竖图（100% × 172%, right top, ≤ 58.14%）
                AstralRiverImageCropped(
                    spec = AstralSceneFraming.PlayerStage,
                    variant = palette.variant,
                    applyDawnInkWash = true,
                    dawnSaturation = 0.84f,
                    dawnContrast = 0.90f,
                    modifier = Modifier.fillMaxSize(),
                )
                // Layer 4a: 渐进可读罩
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (palette.isDark) {
                                Brush.verticalGradient(
                                    0.00f to Color(0x570C0A1C),
                                    0.20f to Color(0x140C0A1C),
                                    0.48f to Color(0x1A0C0A1C),
                                    0.74f to Color(0x7A0C0A1C),
                                    1.00f to Color(0xC70B0919),
                                )
                            } else {
                                Brush.verticalGradient(
                                    0.00f to Color(0x5CF4F1FA),
                                    0.24f to Color(0x0FF4F1FA),
                                    0.56f to Color(0x1AF4F1FA),
                                    0.84f to Color(0x8FF0ECF8),
                                    1.00f to Color(0xC7F0ECF8),
                                )
                            },
                        ),
                )
            }
        }

        // Layer 4b: 三团曲目柔光（右侧 L3 不透明度严格为 0.08，符合 §5.4）
        if (level != AnimationLevel.LEVEL_2 && level != AnimationLevel.LEVEL_3) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawOvalSoftGlow(
                    color = auraLight.copy(alpha = AstralSceneFraming.PLAYER_AURA_L1_ALPHA),
                    center = Offset(w * 0.50f, h * 0.04f),
                    radiusX = w * 0.56f,
                    radiusY = h * 0.28f,
                )
                drawOvalSoftGlow(
                    color = auraWarm.copy(alpha = AstralSceneFraming.PLAYER_AURA_L2_ALPHA),
                    center = Offset(w * 0.20f, h * 0.24f),
                    radiusX = w * 0.42f,
                    radiusY = h * 0.24f,
                )
                drawOvalSoftGlow(
                    color = auraDeep.copy(alpha = AstralSceneFraming.PLAYER_AURA_L3_ALPHA),
                    center = Offset(w * 0.84f, h * 0.34f),
                    radiusX = w * 0.38f,
                    radiusY = h * 0.22f,
                )
            }
        }
    }
}

/**
 * 规格 §5.3 推荐主视觉背景层（无损横图 `760×480`，`right center`，保留右置人物与相连腰侧短弧 + 左侧曲目柔光及文字可读罩）。
 */
@Composable
internal fun AstralHeroSceneBackground(
    aura: FilmAura,
    modifier: Modifier = Modifier,
    customBackgroundAvailable: Boolean = true,
) {
    val palette = LocalAstralPalette.current ?: return
    val config = LocalThemeConfig.current
    val showScene = shouldRenderBuiltInAstralScene(config, customBackgroundAvailable)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E0B22)),
    ) {
        if (showScene) {
            AstralRiverImageCropped(
                spec = AstralSceneFraming.RecommendHero,
                variant = palette.variant,
                applyDawnInkWash = false,
                modifier = Modifier.fillMaxSize(),
            )
            // 左上细月与星点（与右置人物剪影形成视觉平衡）
            AstralHeroSkyCanvas(modifier = Modifier.fillMaxSize())
            // 左侧曲目柔光轻染（不污染右侧原图光河像素本色）
            Canvas(Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.00f to aura.auraWarm.copy(alpha = 0.22f),
                        0.46f to aura.auraDeep.copy(alpha = 0.10f),
                        0.74f to Color.Transparent,
                    ),
                )
            }
        } else {
            // fx.scene 关闭或自定义背景接管时退回克制深靛胶片渐变底
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                aura.auraDeep.copy(alpha = 0.72f),
                                Color(0xFF15142C),
                                Color(0xFF0D0C1D),
                            ),
                        ),
                    ),
            )
        }
        // 双重文字可读罩（保障左侧主视觉标题与副标题高对比）
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.00f to Color(0xC70A091A),
                        0.44f to Color(0x700A091A),
                        0.76f to Color(0x0F0A091A),
                    ),
                ),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color(0x240A091A),
                        0.32f to Color.Transparent,
                        1.00f to Color(0x9E0A091A),
                    ),
                ),
        )
    }
}

@Composable
private fun AstralGlobalSkyCanvas(palette: AstralPalette, modifier: Modifier) {
    Canvas(modifier) {
        val sx = size.width / 412f
        val sy = size.height / 915f
        val star = palette.sceneStar
        val stroke = Stroke(width = 0.65f * sx.coerceAtLeast(0.8f))

        // 左上 / 右上静态星图连线（避开挖孔与右缘光河）
        drawPath(
            Path().apply {
                moveTo(28f * sx, 84f * sy)
                lineTo(74f * sx, 62f * sy)
                lineTo(116f * sx, 98f * sy)
            },
            color = star.copy(alpha = 0.16f),
            style = stroke,
        )
        drawPath(
            Path().apply {
                moveTo(276f * sx, 76f * sy)
                lineTo(322f * sx, 60f * sy)
                lineTo(352f * sx, 102f * sy)
            },
            color = star.copy(alpha = 0.16f),
            style = stroke,
        )

        val dots = listOf(
            Triple(28f, 84f, 1.4f to 0.72f),
            Triple(74f, 62f, 1.1f to 0.52f),
            Triple(116f, 98f, 1.5f to 0.66f),
            Triple(276f, 76f, 1.1f to 0.52f),
            Triple(322f, 60f, 1.5f to 0.74f),
            Triple(352f, 102f, 1.0f to 0.48f),
            Triple(52f, 168f, 1.0f to 0.36f),
            Triple(158f, 134f, 0.9f to 0.30f),
        )
        for ((x, y, spec) in dots) {
            drawCircle(star.copy(alpha = spec.second), radius = spec.first * sx, center = Offset(x * sx, y * sy))
        }

        // 四角耀星（74, 62）
        drawFourPointStar(
            center = Offset(74f * sx, 62f * sy),
            outerRadius = 9f * sx,
            innerRadius = 1.6f * sx,
            color = star.copy(alpha = 0.58f),
        )

        // 下沿薄雾带
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.5f to palette.sceneMist.copy(alpha = palette.sceneMist.alpha * 0.72f * 0.42f),
                1f to Color.Transparent,
                startY = 650f * sy,
                endY = 790f * sy,
            ),
            topLeft = Offset(0f, 650f * sy),
            size = Size(size.width, 140f * sy),
        )
    }
}

@Composable
private fun AstralPlayerSkyCanvas(palette: AstralPalette, modifier: Modifier) {
    Canvas(modifier) {
        val sx = size.width / 412f
        val sy = size.height / 915f
        val star = palette.sceneStar
        val stroke = Stroke(width = 0.65f * sx.coerceAtLeast(0.8f))

        // 左上细月与月晕（72, 116）
        val moonCenter = Offset(72f * sx, 116f * sy)
        drawCircle(
            brush = Brush.radialGradient(
                0f to palette.sceneMoonHalo,
                1f to Color.Transparent,
                center = moonCenter,
                radius = 36f * sx,
            ),
            radius = 36f * sx,
            center = moonCenter,
        )
        drawCrescentMoon(
            center = moonCenter,
            radius = 15.5f * sx,
            color = palette.sceneMoon.copy(alpha = 0.88f),
        )

        // 静态星图连线
        drawPath(
            Path().apply {
                moveTo(26f * sx, 178f * sy)
                lineTo(72f * sx, 158f * sy)
                lineTo(114f * sx, 190f * sy)
            },
            color = star.copy(alpha = 0.16f),
            style = stroke,
        )
        drawPath(
            Path().apply {
                moveTo(254f * sx, 96f * sy)
                lineTo(304f * sx, 82f * sy)
                lineTo(334f * sx, 120f * sy)
            },
            color = star.copy(alpha = 0.16f),
            style = stroke,
        )

        val dots = listOf(
            Triple(26f, 178f, 1.2f to 0.68f),
            Triple(72f, 158f, 1.0f to 0.52f),
            Triple(114f, 190f, 1.2f to 0.58f),
            Triple(254f, 96f, 1.0f to 0.52f),
            Triple(304f, 82f, 1.4f to 0.72f),
            Triple(334f, 120f, 1.0f to 0.48f),
            Triple(40f, 284f, 0.9f to 0.34f),
            Triple(132f, 244f, 0.9f to 0.32f),
            Triple(38f, 436f, 0.9f to 0.28f),
        )
        for ((x, y, spec) in dots) {
            drawCircle(star.copy(alpha = spec.second), radius = spec.first * sx, center = Offset(x * sx, y * sy))
        }

        // 右上四角耀星（304, 82）
        drawFourPointStar(
            center = Offset(304f * sx, 82f * sy),
            outerRadius = 8f * sx,
            innerRadius = 1.4f * sx,
            color = star.copy(alpha = 0.60f),
        )

        // 下沿柔雾薄纱
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.55f to palette.sceneMist.copy(alpha = palette.sceneMist.alpha * 0.34f),
                1f to Color.Transparent,
                startY = 640f * sy,
                endY = 830f * sy,
            ),
            topLeft = Offset(0f, 640f * sy),
            size = Size(size.width, 190f * sy),
        )
    }
}

@Composable
private fun AstralHeroSkyCanvas(modifier: Modifier) {
    Canvas(modifier) {
        val sx = size.width / 372f
        val sy = size.height / 248f
        val moonCenter = Offset(72f * sx, 58f * sy)
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color(0x1CD4CCFF),
                1f to Color.Transparent,
                center = moonCenter,
                radius = 28f * sx,
            ),
            radius = 28f * sx,
            center = moonCenter,
        )
        drawCrescentMoon(
            center = moonCenter,
            radius = 12f * sx,
            color = Color(0xD6F3EFFF),
        )
        val stars = listOf(
            Triple(28f, 42f, 1.1f to 0.56f),
            Triple(118f, 36f, 1.0f to 0.44f),
            Triple(154f, 64f, 1.2f to 0.54f),
            Triple(44f, 94f, 0.85f to 0.38f),
            Triple(218f, 76f, 1.0f to 0.48f),
        )
        for ((x, y, spec) in stars) {
            drawCircle(
                Color(0xFFEFEBFF).copy(alpha = spec.second),
                radius = spec.first * sx,
                center = Offset(x * sx, y * sy),
            )
        }
    }
}

/** 绘制细月牙（以两圆弦交路径构造干净弯月，无杂边）。 */
private fun DrawScope.drawCrescentMoon(center: Offset, radius: Float, color: Color) {
    val path = Path().apply {
        val steps = 28
        for (i in 0..steps) {
            val angle = (-0.35f * PI + 1.55f * PI * i / steps).toFloat()
            val x = center.x + radius * cos(angle)
            val y = center.y + radius * sin(angle)
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        val innerR = radius * 0.82f
        val innerCx = center.x + radius * 0.36f
        val innerCy = center.y - radius * 0.16f
        for (i in steps downTo 0) {
            val angle = (-0.28f * PI + 1.42f * PI * i / steps).toFloat()
            val x = innerCx + innerR * cos(angle)
            val y = innerCy + innerR * sin(angle)
            lineTo(x, y)
        }
        close()
    }
    drawPath(path, color = color)
}

internal fun DrawScope.drawFourPointStar(
    center: Offset,
    outerRadius: Float,
    innerRadius: Float,
    color: Color,
) {
    val path = Path().apply {
        moveTo(center.x, center.y - outerRadius)
        lineTo(center.x + innerRadius, center.y - innerRadius)
        lineTo(center.x + outerRadius, center.y)
        lineTo(center.x + innerRadius, center.y + innerRadius)
        lineTo(center.x, center.y + outerRadius)
        lineTo(center.x - innerRadius, center.y + innerRadius)
        lineTo(center.x - outerRadius, center.y)
        lineTo(center.x - innerRadius, center.y - innerRadius)
        close()
    }
    drawPath(path, color = color)
}

private fun DrawScope.drawOvalSoftGlow(
    color: Color,
    center: Offset,
    radiusX: Float,
    radiusY: Float,
) {
    if (radiusX <= 0f || radiusY <= 0f || color.alpha <= 0f) return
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
