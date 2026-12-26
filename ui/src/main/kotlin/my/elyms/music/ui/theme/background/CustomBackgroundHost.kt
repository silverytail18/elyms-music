package my.elyms.music.ui.theme.background

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.LumMetrics
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.ElymsRadius
import my.elyms.music.ui.theme.ElymsSpacing
import my.elyms.music.ui.theme.LocalElymsColors
import my.elyms.music.ui.theme.LocalElymsTypography
import my.elyms.music.ui.theme.LocalThemeConfig

/** 相册选图回调结果（由 `:app` 宿主 `PickVisualMedia` 桥接至 `:ui`，零 activity-compose 依赖）。 */
sealed interface PickedVisualMediaResult {
    data object Cancelled : PickedVisualMediaResult
    data class Selected(val uriString: String) : PickedVisualMediaResult
}

/** 私有目录图片转码导入结果（UI 层视图）。 */
sealed interface ImportedBackgroundResult {
    data class Success(
        val stagingFileName: String,
        val widthPx: Int,
        val heightPx: Int,
        val sizeBytes: Int,
        val lumMetrics: LumMetrics,
    ) : ImportedBackgroundResult

    data class Failed(
        val outOfMemory: Boolean,
    ) : ImportedBackgroundResult
}

/**
 * UI 侧自定义背景文件与缓存网关（由 `:app` 注入并委托 `:data` 的 `BackgroundImageStore` 执行真实 IO）。
 * 保持 `:ui` 不直接依赖 `:data` 或 `activity-compose`，且在无宿主单测/预览下安全回退。
 */
interface CustomBackgroundGateway {
    /** 每次提交新图或清理后递增，通知所有渲染面立刻重载对应槽位位图。 */
    val revision: StateFlow<Int>

    /** 异常回退轻量提示条文案（null 表示无提示）。 */
    val fallbackNotice: StateFlow<String?>

    fun slotFileName(themeId: ThemeId?): String

    fun checkFileStatus(fileName: String): BackgroundFileStatus

    fun getCachedBitmap(fileName: String): ImageBitmap?

    suspend fun loadBitmap(fileName: String): ImageBitmap?

    /** API 29–30 无硬件 `RenderEffect` 时的低分辨率软件模糊兜底（API 31+ 直接走 GPU `BlurEffect`）。 */
    suspend fun loadBlurredBitmapCompat(fileName: String, blurDp: Int): ImageBitmap?

    suspend fun importPickedImage(uriString: String, targetSlotFileName: String): ImportedBackgroundResult

    suspend fun commitStagedFile(sourceFileName: String, targetSlotFileName: String): Boolean

    suspend fun deleteFile(fileName: String)

    fun deleteFileAsync(fileName: String)

    suspend fun cleanupStaleFiles(store: BackgroundStore, extraKeep: Set<String> = emptySet())

    fun cleanupStaleFilesAsync(store: BackgroundStore, extraKeep: Set<String> = emptySet())

    fun markFileCorrupt(fileName: String)

    fun reportFallback(themeId: ThemeId, fileName: String?, message: String)

    fun dismissFallbackNotice()
}

private object NoOpCustomBackgroundGateway : CustomBackgroundGateway {
    override val revision: StateFlow<Int> = MutableStateFlow(0)
    override val fallbackNotice: StateFlow<String?> = MutableStateFlow(null)
    override fun slotFileName(themeId: ThemeId?): String =
        if (themeId == null) "bg_global.webp" else "bg_theme_${themeId.id}.webp"

    override fun checkFileStatus(fileName: String): BackgroundFileStatus = BackgroundFileStatus.MISSING
    override fun getCachedBitmap(fileName: String): ImageBitmap? = null
    override suspend fun loadBitmap(fileName: String): ImageBitmap? = null
    override suspend fun loadBlurredBitmapCompat(fileName: String, blurDp: Int): ImageBitmap? = null
    override suspend fun importPickedImage(uriString: String, targetSlotFileName: String): ImportedBackgroundResult =
        ImportedBackgroundResult.Failed(outOfMemory = false)

    override suspend fun commitStagedFile(sourceFileName: String, targetSlotFileName: String): Boolean = false
    override suspend fun deleteFile(fileName: String) = Unit
    override fun deleteFileAsync(fileName: String) = Unit
    override suspend fun cleanupStaleFiles(store: BackgroundStore, extraKeep: Set<String>) = Unit
    override fun cleanupStaleFilesAsync(store: BackgroundStore, extraKeep: Set<String>) = Unit
    override fun markFileCorrupt(fileName: String) = Unit
    override fun reportFallback(themeId: ThemeId, fileName: String?, message: String) = Unit
    override fun dismissFallbackNotice() = Unit
}

val LocalCustomBackgroundGateway = staticCompositionLocalOf<CustomBackgroundGateway> {
    NoOpCustomBackgroundGateway
}

/** 运行期已校验且就绪的自定义背景渲染上下文。 */
data class ActiveCustomBackground(
    val config: BgConfig,
    val fileName: String,
    val bitmap: ImageBitmap,
    val evaluation: CustomBackgroundGuardrail.GuardrailEvaluation,
    val source: EffectiveBgSource,
)

/** 运行期背景解析快照（同时告知三大渲染面与摘要卡片是否发生异常回退）。 */
data class ResolvedBackgroundSnapshot(
    val active: ActiveCustomBackground?,
    val resolution: RuntimeBackgroundResolution,
    val isLoadingBitmap: Boolean,
)

/**
 * 解析当前主题的运行期背景态：
 * - 复用 U4 `resolveEffectiveBgConfig`（通过 [CustomBackgroundFallback.resolveRuntime]）；
 * - 若私有文件缺失或解码失败，立即在内存态静默回退主题默认（不修改持久配置）并触发轻量提示条；
 * - 未启用自定义背景时零 IO 开销，返回 `active = null`。
 */
@Composable
fun rememberResolvedBackground(
    themeId: ThemeId = LocalThemeConfig.current.currentThemeId,
    emitFallbackNotice: Boolean = true,
): ResolvedBackgroundSnapshot {
    val config = LocalThemeConfig.current
    val gateway = LocalCustomBackgroundGateway.current
    val rev by gateway.revision.collectAsState()
    var decodeFailedRev by remember(themeId, rev) { mutableIntStateOf(-1) }

    val resolution = remember(config, themeId, rev, decodeFailedRev) {
        CustomBackgroundFallback.resolveRuntime(
            config = config,
            themeId = themeId,
            fileStatus = { fileName ->
                if (decodeFailedRev == rev) {
                    BackgroundFileStatus.CORRUPT_OR_UNREADABLE
                } else {
                    gateway.checkFileStatus(fileName)
                }
            },
        )
    }

    LaunchedEffect(resolution, themeId, emitFallbackNotice) {
        if (emitFallbackNotice && resolution is RuntimeBackgroundResolution.FallbackToDefault) {
            gateway.reportFallback(
                themeId = themeId,
                fileName = resolution.failedFileName,
                message = resolution.noticeMessage,
            )
        }
    }

    if (resolution !is RuntimeBackgroundResolution.CustomActive) {
        return ResolvedBackgroundSnapshot(
            active = null,
            resolution = resolution,
            isLoadingBitmap = false,
        )
    }

    val fileName = resolution.fileName
    val cached = remember(fileName, rev) { gateway.getCachedBitmap(fileName) }
    var loadedFinished by remember(fileName, rev) { mutableStateOf(cached != null) }
    val bitmap by produceState(initialValue = cached, key1 = fileName, key2 = rev) {
        if (value == null) {
            val decoded = gateway.loadBitmap(fileName)
            value = decoded
            loadedFinished = true
            if (decoded == null) {
                gateway.markFileCorrupt(fileName)
                decodeFailedRev = rev
            }
        }
    }

    val currentBitmap = bitmap
    if (currentBitmap == null) {
        return ResolvedBackgroundSnapshot(
            active = null,
            resolution = resolution,
            isLoadingBitmap = !loadedFinished,
        )
    }

    val evaluation = remember(resolution.config.lumMetrics, resolution.config.manualDim) {
        CustomBackgroundGuardrail.evaluate(
            lumMetrics = resolution.config.lumMetrics,
            manualDimPercent = resolution.config.manualDim,
        )
    }
    return ResolvedBackgroundSnapshot(
        active = ActiveCustomBackground(
            config = resolution.config,
            fileName = fileName,
            bitmap = currentBitmap,
            evaluation = evaluation,
            source = resolution.source,
        ),
        resolution = resolution,
        isLoadingBitmap = false,
    )
}

/**
 * 顶层非阻塞轻量回退提示条（§7.5：文件缺失或损坏时自动回退主题默认，温和提示后自动收起）。
 */
@Composable
fun CustomBackgroundFallbackBanner(
    modifier: Modifier = Modifier,
) {
    val gateway = LocalCustomBackgroundGateway.current
    val notice by gateway.fallbackNotice.collectAsState()
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(4200L)
            gateway.dismissFallbackNotice()
        }
    }

    AnimatedVisibility(
        visible = notice != null,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = ElymsSpacing.page, vertical = 10.dp),
    ) {
        val message = notice ?: return@AnimatedVisibility
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(ElymsRadius.pill))
                    .background(colors.surfaceGlass)
                    .border(ElymsSpacing.hairline, colors.hairlineRim, RoundedCornerShape(ElymsRadius.pill))
                    .clickable { gateway.dismissFallbackNotice() }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = message,
                    style = type.bodySmall,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "知道了",
                    style = type.metaCaption,
                    color = colors.accentEmber,
                )
            }
        }
    }
}
