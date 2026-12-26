package my.elyms.music.ui.theme.background

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.ElymsInsets
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.ElymsRadius
import my.elyms.music.ui.theme.ElymsSpacing
import my.elyms.music.ui.theme.FilmAura
import my.elyms.music.ui.theme.LocalElymsColors
import my.elyms.music.ui.theme.LocalElymsMotion
import my.elyms.music.ui.theme.LocalElymsTypography
import my.elyms.music.ui.theme.astral.AstralRiverImageCropped
import my.elyms.music.ui.theme.astral.AstralSceneFraming
import my.elyms.music.ui.theming.BackgroundEditScope
import my.elyms.music.ui.theming.ThemeUiController
import my.elyms.music.ui.theming.displayName

/** 背景设置页本地草稿（严格从单一 `BackgroundStore` 载入，仅在「保存并生效」时原子写回）。 */
internal data class BackgroundDraft(
    val mode: BgMode = BgMode.THEME,
    val fileName: String? = null,
    val scale: Float = CustomBackgroundFraming.DEFAULT_SCALE,
    val posX: Float = CustomBackgroundFraming.DEFAULT_POS_X,
    val posY: Float = CustomBackgroundFraming.DEFAULT_POS_Y,
    val manualDim: Float = CustomBackgroundFraming.MIN_MANUAL_DIM,
    val blurDp: Float = CustomBackgroundFraming.MIN_BLUR_DP,
    val lumMetrics: my.elyms.music.domain.LumMetrics? = null,
    val isStagedNewFile: Boolean = false,
) {
    fun toBgConfig(finalFileName: String?): BgConfig = if (mode == BgMode.CUSTOM && !finalFileName.isNullOrBlank()) {
        val (clampedX, clampedY) = CustomBackgroundFraming.clampPan(scale, posX, posY)
        BgConfig(
            mode = BgMode.CUSTOM,
            fileName = finalFileName,
            scale = CustomBackgroundFraming.clampScale(scale),
            posX = clampedX,
            posY = clampedY,
            manualDim = CustomBackgroundFraming.clampManualDim(manualDim),
            blurDp = CustomBackgroundFraming.clampBlurDp(blurDp),
            lumMetrics = lumMetrics,
        )
    } else {
        BgConfig(mode = BgMode.THEME)
    }
}

internal fun draftFromStore(
    store: BackgroundStore,
    scope: BackgroundEditScope,
    targetTheme: ThemeId,
): BackgroundDraft {
    val source: BgConfig = when (scope) {
        BackgroundEditScope.GLOBAL -> store.global
        BackgroundEditScope.THEME_OVERRIDE -> store.overrides[targetTheme.id] ?: BgConfig(mode = BgMode.THEME)
    }
    val (clampedX, clampedY) = CustomBackgroundFraming.clampPan(source.scale, source.posX, source.posY)
    return BackgroundDraft(
        mode = source.mode,
        fileName = source.fileName,
        scale = CustomBackgroundFraming.clampScale(source.scale),
        posX = clampedX,
        posY = clampedY,
        manualDim = CustomBackgroundFraming.clampManualDim(source.manualDim),
        blurDp = CustomBackgroundFraming.clampBlurDp(source.blurDp),
        lumMetrics = source.lumMetrics,
        isStagedNewFile = false,
    )
}

/**
 * 规格 §7.1 / §7.3 背景设置页全量实现（替换 U1/U4 占位页）：
 * - 单一数据源：`ThemeUiController` 持有的 `BackgroundStore`；
 * - ① 作用域切换（全局底图 / 仅目标主题覆盖；深链进入自动预选单主题上下文、返回原路出栈）；
 * - ② 来源二选一（跟随主题 / 自定义图片）；
 * - ③ Android Photo Picker（`PickVisualMedia`，由 `:app` 宿主回调注入，免存储权限）；
 * - ④ 9:19 视口裁剪（拖拽平移 X/Y + 缩放 1.00×–2.20× + 一键重置构图 + 封面/控件安全区虚线框）；
 * - ⑤ 压暗滑杆（护栏下限硬锁 + 锁区可视化 + WCAG 实测对比度实时回显）+ 模糊滑杆 0–24dp；
 * - ⑥ 双帧实时联动预览（播放页帧 + 主页帧）；
 * - ⑦ 保存并生效 + ⑧ 顶栏/底栏双入口恢复默认。
 */
@Composable
fun BackgroundSettingsScreen(
    editingTheme: ThemeId?,
    controller: ThemeUiController,
    onBack: () -> Unit,
    onPickImage: ((PickedVisualMediaResult) -> Unit) -> Unit,
) {
    val themeState by controller.state.collectAsState()
    val gateway = LocalCustomBackgroundGateway.current
    val coroutineScope = rememberCoroutineScope()
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current

    val targetTheme = editingTheme ?: themeState.currentTheme
    val initialScope = if (editingTheme != null) BackgroundEditScope.THEME_OVERRIDE else BackgroundEditScope.GLOBAL

    var editScope by remember(editingTheme) { mutableStateOf(initialScope) }
    var draft by remember(editingTheme) {
        mutableStateOf(draftFromStore(themeState.config.backgroundStore, initialScope, targetTheme))
    }
    var stagedFilesToClean by remember { mutableStateOf(emptySet<String>()) }
    var isImporting by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var inlineBanner by remember { mutableStateOf<String?>(null) }
    var inlineError by remember { mutableStateOf<String?>(null) }

    // 离开页面时通过应用级 IO 作用域异步清理尚未提交的暂存图片副本，避免页面销毁取消清理。
    DisposableEffect(gateway) {
        onDispose {
            val leftovers = stagedFilesToClean
            for (name in leftovers) {
                gateway.deleteFileAsync(name)
            }
        }
    }

    val switchScope: (BackgroundEditScope) -> Unit = { nextScope ->
        if (nextScope != editScope) {
            // 切作用域时清理上一段未提交的暂存副本并从单一 BackgroundStore 载入目标作用域快照
            val previousStaged = draft.fileName?.takeIf { draft.isStagedNewFile }
            if (previousStaged != null) {
                stagedFilesToClean = stagedFilesToClean - previousStaged
                gateway.deleteFileAsync(previousStaged)
            }
            editScope = nextScope
            draft = draftFromStore(themeState.config.backgroundStore, nextScope, targetTheme)
            inlineError = null
            inlineBanner = null
        }
    }

    val handleRestoreDefault: () -> Unit = {
        val pendingStaged = draft.fileName?.takeIf { draft.isStagedNewFile }
        if (pendingStaged != null) {
            stagedFilesToClean = stagedFilesToClean - pendingStaged
            gateway.deleteFileAsync(pendingStaged)
        }
        controller.restoreBackgroundDefault(
            scope = editScope,
            targetTheme = targetTheme,
            onCommitted = { updatedStore ->
                gateway.cleanupStaleFilesAsync(updatedStore)
            },
        )
        draft = BackgroundDraft(mode = BgMode.THEME)
        inlineError = null
        val defaultName = if (targetTheme == ThemeId.ASTRAL) "定选剪影「光河源头」" else "「柔光留声册」默认纸基"
        inlineBanner = "已恢复默认 · 回到$defaultName"
    }

    val handlePickImage: () -> Unit = {
        if (!isImporting && !isSaving) {
            inlineError = null
            onPickImage { result ->
                when (result) {
                    PickedVisualMediaResult.Cancelled -> {
                        val decision = CustomBackgroundFallback.decide(BackgroundFailureEvent.PickerCancelled)
                        if (decision.noticeMessage != null) inlineBanner = decision.noticeMessage
                    }

                    is PickedVisualMediaResult.Selected -> {
                        isImporting = true
                        val slot = gateway.slotFileName(
                            if (editScope == BackgroundEditScope.GLOBAL) null else targetTheme,
                        )
                        coroutineScope.launch {
                            val imported = gateway.importPickedImage(result.uriString, slot)
                            isImporting = false
                            when (imported) {
                                is ImportedBackgroundResult.Success -> {
                                    // 替换旧暂存文件
                                    val prevStaged = draft.fileName?.takeIf { draft.isStagedNewFile }
                                    if (prevStaged != null && prevStaged != imported.stagingFileName) {
                                        stagedFilesToClean = stagedFilesToClean - prevStaged
                                        gateway.deleteFile(prevStaged)
                                    }
                                    stagedFilesToClean = stagedFilesToClean + imported.stagingFileName
                                    draft = draft.copy(
                                        mode = BgMode.CUSTOM,
                                        fileName = imported.stagingFileName,
                                        scale = CustomBackgroundFraming.DEFAULT_SCALE,
                                        posX = CustomBackgroundFraming.DEFAULT_POS_X,
                                        posY = CustomBackgroundFraming.DEFAULT_POS_Y,
                                        lumMetrics = imported.lumMetrics,
                                        isStagedNewFile = true,
                                    )
                                    inlineError = null
                                    val floorPct = (imported.lumMetrics.floorDim * 100f).roundToInt()
                                    val sizeKb = (imported.sizeBytes / 1024).coerceAtLeast(1)
                                    inlineBanner = "已载入图片（${imported.widthPx}×${imported.heightPx} · ${sizeKb}KB WebP · 护栏下限 $floorPct%）"
                                }

                                is ImportedBackgroundResult.Failed -> {
                                    val decision = CustomBackgroundFallback.decide(
                                        BackgroundFailureEvent.ImportDecodeFailed(outOfMemory = imported.outOfMemory),
                                    )
                                    // 严格保留原背景与原草稿，仅展示温和提示
                                    inlineError = decision.noticeMessage
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val handleSave: () -> Unit = {
        if (!isSaving && !isImporting) {
            if (draft.mode == BgMode.CUSTOM && draft.fileName.isNullOrBlank()) {
                inlineError = "请先从相册选择一张图片，或切换回「跟随主题」"
            } else {
                isSaving = true
                inlineError = null
                coroutineScope.launch {
                    val slot = gateway.slotFileName(
                        if (editScope == BackgroundEditScope.GLOBAL) null else targetTheme,
                    )
                    val finalFileName: String? = if (draft.mode == BgMode.CUSTOM) {
                        val sourceName = draft.fileName
                        if (sourceName != null && gateway.commitStagedFile(sourceName, slot)) {
                            stagedFilesToClean = stagedFilesToClean - sourceName
                            slot
                        } else {
                            null
                        }
                    } else {
                        null
                    }

                    if (draft.mode == BgMode.CUSTOM && finalFileName == null) {
                        isSaving = false
                        inlineError = "保存图片副本失败，已保留原背景，请重试"
                    } else {
                        val nextBg = draft.toBgConfig(finalFileName)
                        val cleanupAfterCommit: (BackgroundStore) -> Unit = { updatedStore ->
                            gateway.cleanupStaleFilesAsync(updatedStore)
                        }
                        when (editScope) {
                            BackgroundEditScope.GLOBAL -> controller.setGlobalBackground(nextBg, cleanupAfterCommit)
                            BackgroundEditScope.THEME_OVERRIDE -> controller.setThemeBackgroundOverride(
                                themeId = targetTheme,
                                bg = nextBg,
                                onCommitted = cleanupAfterCommit,
                            )
                        }
                        isSaving = false
                        onBack()
                    }
                }
            }
        }
    }

    // 实时加载预览位图（支持已有槽位与新建暂存副本）
    val currentFile = draft.fileName
    val previewBitmap by produceState<ImageBitmap?>(
        initialValue = currentFile?.let { gateway.getCachedBitmap(it) },
        key1 = currentFile,
    ) {
        value = if (currentFile.isNullOrBlank()) null else gateway.loadBitmap(currentFile)
    }

    val evaluation = remember(draft.lumMetrics, draft.manualDim) {
        CustomBackgroundGuardrail.evaluate(
            lumMetrics = draft.lumMetrics,
            manualDimPercent = draft.manualDim,
        )
    }
    val previewTransform = remember(draft.scale, draft.posX, draft.posY, draft.blurDp) {
        CustomBackgroundFraming.resolveTransform(draft.scale, draft.posX, draft.posY, draft.blurDp)
    }
    val scopeThemeLabel = "仅${targetTheme.displayName}"
    val canSave = !isSaving && !isImporting && (draft.mode == BgMode.THEME || !draft.fileName.isNullOrBlank())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .padding(horizontal = ElymsSpacing.page),
    ) {
        // 顶栏：返回 + 标题 + 顶栏一键恢复默认入口（§7.3 第 8 步双入口之一）
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                text = "背景设置",
                style = type.subTopTitle,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = handleRestoreDefault, enabled = !isSaving && !isImporting) {
                Text("恢复默认")
            }
        }
        HorizontalDivider(thickness = ElymsSpacing.hairline, color = colors.hairlineBar)

        if (themeState.saveFailed) {
            Text(
                text = "保存失败，已保留原设置，请重试",
                style = type.bodySmall,
                color = colors.accentDanger,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        inlineError?.let { err ->
            Text(
                text = err,
                style = type.bodySmall,
                color = colors.accentDanger,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        inlineBanner?.let { note ->
            Text(
                text = note,
                style = type.bodySmall,
                color = colors.accentSage,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = ElymsSpacing.sectionTop, bottom = ElymsInsets.secondaryBottom),
            verticalArrangement = Arrangement.spacedBy(ElymsSpacing.groupGap),
        ) {
            // ① 生效作用域（全局底图 / 仅当前或目标主题独立覆盖）
            BgSection("生效作用域") {
                BgCard {
                    BgSegmentedRow(
                        options = listOf(
                            BackgroundEditScope.GLOBAL to "全局底图",
                            BackgroundEditScope.THEME_OVERRIDE to scopeThemeLabel,
                        ),
                        selected = editScope,
                        onSelect = switchScope,
                    )
                    Text(
                        text = "优先级：当前主题独立覆盖 > 全局自定义底图 > 主题内置默认。切换主题时全局底图自动沿用并重算对比护栏。",
                        style = type.bodySmall,
                        color = colors.inkSecondary,
                    )
                }
            }

            // ② 背景来源二选一（跟随主题 / 自定义图片）
            BgSection("背景来源") {
                BgCard {
                    BgSegmentedRow(
                        options = listOf(
                            BgMode.THEME to "跟随主题",
                            BgMode.CUSTOM to "自定义图片",
                        ),
                        selected = draft.mode,
                        onSelect = { nextMode ->
                            draft = draft.copy(mode = nextMode)
                            inlineError = null
                        },
                    )
                    if (draft.mode == BgMode.THEME) {
                        DefaultThemePreviewRow(targetTheme = targetTheme)
                    }
                }
            }

            // ③–⑥ 自定义图片完整编辑管线
            if (draft.mode == BgMode.CUSTOM) {
                // ③ 相册选图（Photo Picker，免存储权限）
                BgSection("1. 相册选图") {
                    BgCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (draft.fileName != null) "已选自定义图片" else "选择本地相册图片",
                                    style = type.rowTitle,
                                )
                                Text(
                                    text = "通过系统 Photo Picker 选取，免存储权限；自动转码压缩至应用私有目录（≤1.5MB WebP）",
                                    style = type.bodySmall,
                                    color = colors.inkSecondary,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            if (isImporting) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            } else {
                                OutlinedButton(onClick = handlePickImage) {
                                    Text(if (draft.fileName != null) "更换图片" else "选择图片")
                                }
                            }
                        }
                    }
                }

                // ④ 9:19 视口裁剪 + 缩放 1.00×–2.20× + 一键重置构图 + 安全区虚线框
                BgSection("2. 裁剪与缩放定位") {
                    BgCard {
                        CropViewportEditor(
                            bitmap = previewBitmap,
                            fileName = draft.fileName,
                            transform = previewTransform,
                            onDragDelta = { dxPx, dyPx, boxW, boxH ->
                                val (nx, ny) = CustomBackgroundFraming.applyDragDelta(
                                    currentPosX = draft.posX,
                                    currentPosY = draft.posY,
                                    scale = draft.scale,
                                    deltaPxX = dxPx,
                                    deltaPxY = dyPx,
                                    boxWidthPx = boxW,
                                    boxHeightPx = boxH,
                                )
                                draft = draft.copy(posX = nx, posY = ny)
                            },
                            onZoomChange = { nextScale ->
                                val clamped = CustomBackgroundFraming.clampScale(nextScale)
                                val (nx, ny) = CustomBackgroundFraming.clampPan(clamped, draft.posX, draft.posY)
                                draft = draft.copy(scale = clamped, posX = nx, posY = ny)
                            },
                            onResetCrop = {
                                draft = draft.copy(
                                    scale = CustomBackgroundFraming.DEFAULT_SCALE,
                                    posX = CustomBackgroundFraming.DEFAULT_POS_X,
                                    posY = CustomBackgroundFraming.DEFAULT_POS_Y,
                                )
                                inlineBanner = "已重置裁剪构图"
                            },
                        )
                    }
                }

                // ⑤ 压暗滑杆（护栏硬锁 + 锁区可视化 + 实测对比度）+ 模糊滑杆 0–24dp
                BgSection("3. 画面压暗、可读性护栏与模糊") {
                    BgCard {
                        GuardrailDimAndBlurPanel(
                            manualDim = draft.manualDim,
                            blurDp = draft.blurDp,
                            evaluation = evaluation,
                            onManualDimChange = { next ->
                                draft = draft.copy(manualDim = CustomBackgroundFraming.clampManualDim(next))
                            },
                            onBlurChange = { next ->
                                draft = draft.copy(blurDp = CustomBackgroundFraming.clampBlurDp(next))
                            },
                        )
                    }
                }

                // ⑥ 实时双帧预览（播放页帧 + 主页帧并排联动）
                BgSection("4. 实时双帧预览") {
                    BgCard {
                        DualLivePreviewRow(
                            bitmap = previewBitmap,
                            fileName = draft.fileName,
                            config = draft.toBgConfig(draft.fileName),
                            evaluation = evaluation,
                            previewTheme = targetTheme,
                            previewVariant = themeState.config.astral.variant,
                        )
                    }
                }
            }

            // ⑦ 保存并生效 & ⑧ 底栏一键恢复默认
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = handleRestoreDefault,
                    enabled = !isSaving && !isImporting,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("恢复默认")
                }
                Button(
                    onClick = handleSave,
                    enabled = canSave,
                    modifier = Modifier.weight(1.4f).heightIn(min = 48.dp),
                ) {
                    Text(if (isSaving) "保存中…" else "保存并生效")
                }
            }
        }
    }
}

@Composable
private fun DefaultThemePreviewRow(targetTheme: ThemeId) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ElymsRadius.thumb))
            .background(colors.surfaceRecessed)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (targetTheme == ThemeId.ASTRAL) {
            // §5.3 背景设置默认预览 46×62dp，center top 取顶约 60.65%（严禁露出裙侧弧）
            Box(
                Modifier
                    .size(46.dp, 62.dp)
                    .clip(RoundedCornerShape(ElymsRadius.thumb))
                    .background(Color(0xFF100E24)),
            ) {
                AstralRiverImageCropped(
                    spec = AstralSceneFraming.BgSettingsDefaultPreview,
                    variant = AstralVariant.NOCTURNE,
                    modifier = Modifier.matchParentSize(),
                )
            }
        } else {
            val aura = FilmAura.TokyoMidnight
            Box(
                Modifier
                    .size(46.dp, 62.dp)
                    .clip(RoundedCornerShape(ElymsRadius.thumb))
                    .background(Brush.linearGradient(listOf(Color(0xFFFCFBF8), Color(0xFFF4F1EA), Color(0xFFEAE5DB)))),
            ) {
                Spacer(
                    Modifier
                        .matchParentSize()
                        .background(
                            Brush.radialGradient(
                                0f to aura.auraWarm.copy(alpha = 0.45f),
                                0.65f to aura.auraDeep.copy(alpha = 0.16f),
                                0.78f to Color.Transparent,
                            ),
                        ),
                )
            }
        }
        Spacer(Modifier.width(ElymsSpacing.rowImageGap))
        Column(Modifier.weight(1f)) {
            Text(
                text = if (targetTheme == ThemeId.ASTRAL) "定选剪影背景 ·「光河源头」" else "默认宣白纸基与胶片光晕",
                style = type.rowTitle,
            )
            Text(
                text = if (targetTheme == ThemeId.ASTRAL) {
                    "播放与歌词取星空和人物头肩，推荐主视觉沿用横向裁切。"
                } else {
                    "保持宣白纸基与三层电影胶片柔焦光晕，随曲目自动流转色相。"
                },
                style = type.bodySmall,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun CropViewportEditor(
    bitmap: ImageBitmap?,
    fileName: String?,
    transform: CustomBackgroundFraming.ResolvedCropTransform,
    onDragDelta: (dxPx: Float, dyPx: Float, boxW: Float, boxH: Float) -> Unit,
    onZoomChange: (Float) -> Unit,
    onResetCrop: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
    val latestOnDragDelta by rememberUpdatedState(onDragDelta)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧 9:19 视口裁剪框（可拖拽平移 + 封面与底部控件安全区虚线框）
        Box(
            modifier = Modifier
                .width(126.dp)
                .aspectRatio(CustomBackgroundFraming.CROP_VIEWPORT_ASPECT_RATIO)
                .clip(RoundedCornerShape(ElymsRadius.card))
                .background(Color(0xFF0E0C22))
                .border(1.dp, colors.hairlineStrong, RoundedCornerShape(ElymsRadius.card))
                .onSizeChanged { if (it.width > 0 && it.height > 0) boxSize = it }
                .pointerInput(bitmap != null) {
                    if (bitmap == null) return@pointerInput
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        latestOnDragDelta(
                            dragAmount.x,
                            dragAmount.y,
                            boxSize.width.toFloat(),
                            boxSize.height.toFloat(),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                CustomBackgroundImageLayer(
                    bitmap = bitmap,
                    fileName = fileName,
                    transform = transform.copy(blurDp = 0f),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = "待选图",
                    style = type.metaCaption,
                    color = Color(0x99F3F2FC),
                )
            }
            // 安全区虚线引导框（封面安全区 + 底部播控安全区）
            Canvas(Modifier.fillMaxSize()) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                val stroke = Stroke(width = 1.25.dp.toPx(), pathEffect = dash)
                val cover = CustomBackgroundFraming.CoverSafeGuide
                drawRoundRect(
                    color = Color(0xCCFFFFFF),
                    topLeft = Offset(size.width * cover.left, size.height * cover.top),
                    size = Size(
                        size.width * (cover.right - cover.left),
                        size.height * (cover.bottom - cover.top),
                    ),
                    cornerRadius = CornerRadius(size.width * cover.cornerFraction, size.width * cover.cornerFraction),
                    style = stroke,
                )
                val bot = CustomBackgroundFraming.BottomControlsSafeGuide
                drawRoundRect(
                    color = Color(0xB36CE3D8),
                    topLeft = Offset(size.width * bot.left, size.height * bot.top),
                    size = Size(
                        size.width * (bot.right - bot.left),
                        size.height * (bot.bottom - bot.top),
                    ),
                    cornerRadius = CornerRadius(size.width * bot.cornerFraction, size.width * bot.cornerFraction),
                    style = stroke,
                )
            }
        }

        // 右侧构图控制区：说明 + 缩放滑杆（1.00×–2.20×）+ 偏移回显 + 重置构图
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "在左侧 9:19 视口内拖拽平移构图；白色虚线为封面安全区，青色虚线为底部播控安全区。",
                style = type.bodySmall,
                color = colors.inkSecondary,
            )
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("缩放倍率", style = type.rowTitle)
                    Text(
                        text = String.format(Locale.US, "%.2f×", transform.scale),
                        style = type.metaCaption,
                        color = colors.accentEmber,
                    )
                }
                Slider(
                    value = transform.scale,
                    onValueChange = onZoomChange,
                    valueRange = CustomBackgroundFraming.MIN_SCALE..CustomBackgroundFraming.MAX_SCALE,
                    enabled = bitmap != null,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.accentEmber,
                        activeTrackColor = colors.accentEmber,
                    ),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "偏移 X ${transform.posXPercent.roundToInt()}% · Y ${transform.posYPercent.roundToInt()}%",
                    style = type.metaCaption,
                    color = colors.inkSecondary,
                )
                TextButton(onClick = onResetCrop, enabled = bitmap != null) {
                    Text("重置构图")
                }
            }
        }
    }
}

@Composable
private fun GuardrailDimAndBlurPanel(
    manualDim: Float,
    blurDp: Float,
    evaluation: CustomBackgroundGuardrail.GuardrailEvaluation,
    onManualDimChange: (Float) -> Unit,
    onBlurChange: (Float) -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val floorPct = (evaluation.floorDim * 100f).roundToInt()
    val basePct = (evaluation.baseDim * 100f).roundToInt()
    val extraPct = (basePct - floorPct).coerceAtLeast(0)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 压暗程度滑杆（0..100% 严格映射至 [alpha_floor, 0.88]，拉至最左停在护栏下限）
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("压暗程度", style = type.rowTitle)
                Text(
                    text = if (extraPct == 0) {
                        "$basePct%（护栏下限）"
                    } else {
                        "$basePct%（护栏 $floorPct% + 手动 +$extraPct%）"
                    },
                    style = type.metaCaption,
                    color = colors.accentEmber,
                )
            }
            Slider(
                value = manualDim,
                onValueChange = onManualDimChange,
                valueRange = CustomBackgroundFraming.MIN_MANUAL_DIM..CustomBackgroundFraming.MAX_MANUAL_DIM,
                colors = SliderDefaults.colors(
                    thumbColor = colors.accentEmber,
                    activeTrackColor = colors.accentEmber,
                ),
            )

            // 护栏锁区可视化仪表条 + 实测对比度实时回显
            val meterBg = if (evaluation.isBrightImage) colors.accentEmberSoft else colors.accentSageSoft
            val meterBorder = if (evaluation.isBrightImage) {
                colors.accentEmber.copy(alpha = 0.34f)
            } else {
                colors.accentSage.copy(alpha = 0.30f)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(ElymsRadius.thumb))
                    .background(meterBg)
                    .border(ElymsSpacing.hairline, meterBorder, RoundedCornerShape(ElymsRadius.thumb))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 锁区进度条：[0..floor] 护栏锁定区 + [floor..baseDim] 手动加深区 + [baseDim..0.88] 剩余空间
                val maxRange = CustomBackgroundGuardrail.BASE_DIM_MAX
                val lockedFraction = (evaluation.floorDim / maxRange).coerceIn(0f, 1f)
                val totalFraction = (evaluation.baseDim / maxRange).coerceIn(lockedFraction, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceRecessed),
                ) {
                    // 护栏锁定区（不可低于此处）
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(lockedFraction)
                            .background(if (evaluation.isBrightImage) colors.accentEmber else colors.accentSage),
                    )
                    // 手动额外加深区
                    if (totalFraction > lockedFraction) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(totalFraction)
                                .background(colors.accentInk.copy(alpha = 0.32f)),
                        )
                    }
                }

                val lumText = String.format(Locale.US, "%.2f", evaluation.metrics.lumMean)
                Text(
                    text = if (evaluation.isBrightImage) {
                        "高亮图护栏已锁定（L=$lumText）· 压暗下限 $floorPct%，拉至最左仍可读"
                    } else {
                        "自动亮度护栏已就绪（L=$lumText）· 压暗下限锁定 $floorPct%"
                    },
                    style = type.bodySmall,
                    color = colors.inkPrimary,
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "控件区实测对比度：正文 %.1f:1（≥4.5 ✓）· 次要 %.1f:1 · 辅助 %.2f:1（≥3.0 ✓）",
                        evaluation.contrastInk1,
                        evaluation.contrastInk2,
                        evaluation.contrastInk3,
                    ),
                    style = type.metaCaption,
                    color = colors.inkSecondary,
                )
            }
        }

        HorizontalDivider(thickness = ElymsSpacing.hairline, color = colors.hairline)

        // 模糊程度滑杆 0–24 dp
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("模糊程度", style = type.rowTitle)
                Text(
                    text = "${blurDp.roundToInt()} dp",
                    style = type.metaCaption,
                    color = colors.accentEmber,
                )
            }
            Slider(
                value = blurDp,
                onValueChange = onBlurChange,
                valueRange = CustomBackgroundFraming.MIN_BLUR_DP..CustomBackgroundFraming.MAX_BLUR_DP,
                colors = SliderDefaults.colors(
                    thumbColor = colors.accentEmber,
                    activeTrackColor = colors.accentEmber,
                ),
            )
        }
    }
}

@Composable
private fun DualLivePreviewRow(
    bitmap: ImageBitmap?,
    fileName: String?,
    config: BgConfig,
    evaluation: CustomBackgroundGuardrail.GuardrailEvaluation,
    previewTheme: ThemeId,
    previewVariant: AstralVariant,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val active = if (bitmap != null && !fileName.isNullOrBlank()) {
        ActiveCustomBackground(
            config = config,
            fileName = fileName,
            bitmap = bitmap,
            evaluation = evaluation,
            source = EffectiveBgSource.GLOBAL_CUSTOM,
        )
    } else {
        null
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 预览帧 1：播放页实时联动（统一深色渐进护栏罩 + 高对比浅字）
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(CustomBackgroundFraming.CROP_VIEWPORT_ASPECT_RATIO)
                    .clip(RoundedCornerShape(ElymsRadius.card))
                    .background(Color(0xFF0E0C22))
                    .border(ElymsSpacing.hairline, colors.hairlineStrong, RoundedCornerShape(ElymsRadius.card)),
            ) {
                if (active != null) {
                    CustomBackgroundPlayerBackdrop(
                        active = active,
                        inLyrics = false,
                        blurScale = CustomBackgroundFraming.MINI_PREVIEW_BLUR_SCALE,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Column(
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(22.dp, 3.dp)
                            .clip(CircleShape)
                            .background(Color(0x66F4F2FC)),
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .fillMaxWidth(0.72f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF625BC4), Color(0xFF39C4BA), Color(0xFF15142C)),
                                    ),
                                ),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "松风与微雨",
                            style = type.metaCaption.copy(fontSize = 10.sp),
                            color = Color(0xFFF3F2FC),
                            maxLines = 1,
                        )
                        Text(
                            text = "林屿 · 雨夜胶片集",
                            style = type.microTime.copy(fontSize = 8.sp),
                            color = Color(0xFFBDB7DC),
                            maxLines = 1,
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(Color(0x40F4F2FC)),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(0.45f)
                                    .fillMaxHeight()
                                    .background(Color(0xFF6CE3D8)),
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0x88F4F2FC)))
                            Box(Modifier.size(20.dp).clip(CircleShape).background(Color(0xFFF4F2FC)))
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0x88F4F2FC)))
                        }
                    }
                }
            }
            Text("播放页预览", style = type.metaCaption, color = colors.inkSecondary)
        }

        // 预览帧 2：主页实时联动（推荐主视觉深罩 + 目标主题亮/暗列表磨砂幕）
        val homePolarity = remember(previewTheme, previewVariant) {
            CustomBackgroundPolarity.resolve(previewTheme, previewVariant, CustomBgSurface.GLOBAL_LIST)
        }
        val homeHeaderInk = if (homePolarity.scrimMode == CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK) {
            Color(0xFF1E1A36)
        } else {
            Color(0xFFF3F2FC)
        }
        val homeRowBg = if (homePolarity.scrimMode == CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK) {
            Color(0xDEFFFFFF)
        } else {
            Color(0xBD1D1B38)
        }
        val homeRowSubInk = if (homePolarity.scrimMode == CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK) {
            Color(0xFF575172)
        } else {
            Color(0xFFBDB7DC)
        }

        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(CustomBackgroundFraming.CROP_VIEWPORT_ASPECT_RATIO)
                    .clip(RoundedCornerShape(ElymsRadius.card))
                    .background(homePolarity.baseScrimColor)
                    .border(ElymsSpacing.hairline, colors.hairlineStrong, RoundedCornerShape(ElymsRadius.card)),
            ) {
                if (active != null) {
                    CustomBackgroundGlobalBackdrop(
                        active = active,
                        themeIdOverride = previewTheme,
                        variantOverride = previewVariant,
                        blurScale = CustomBackgroundFraming.MINI_PREVIEW_BLUR_SCALE,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Column(
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "推荐",
                        style = type.metaCaption.copy(fontSize = 11.sp),
                        color = homeHeaderInk,
                        maxLines = 1,
                    )
                    // 缩略主视觉卡片（统一深罩浅字）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(66.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xCC0D0C1D)),
                    ) {
                        if (active != null) {
                            CustomBackgroundHeroBackdrop(
                                active = active,
                                blurScale = CustomBackgroundFraming.MINI_PREVIEW_BLUR_SCALE,
                                modifier = Modifier.matchParentSize(),
                            )
                        }
                        Column(
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "精选乐章 · SQ",
                                style = type.microTime.copy(fontSize = 7.sp),
                                color = Color(0xCC6CE3D8),
                                maxLines = 1,
                            )
                            Column {
                                Text(
                                    text = "松风与微雨",
                                    style = type.metaCaption.copy(fontSize = 9.5.sp),
                                    color = Color(0xFFF3F2FC),
                                    maxLines = 1,
                                )
                                Text(
                                    text = "林屿 · 《雨夜胶片集》",
                                    style = type.microTime.copy(fontSize = 7.5.sp),
                                    color = Color(0xCCBDB7DC),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    // 缩略列表卡片
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(homeRowBg)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        MiniListRow("松风与微雨", "林屿", homeHeaderInk, homeRowSubInk)
                        MiniListRow("暮色邮差", "沈南枝", homeHeaderInk, homeRowSubInk)
                    }
                }
            }
            Text("主页预览", style = type.metaCaption, color = colors.inkSecondary)
        }
    }
}

@Composable
private fun MiniListRow(
    title: String,
    artist: String,
    titleColor: Color,
    artistColor: Color,
) {
    val type = LocalElymsTypography.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(14.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF625BC4)),
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(title, style = type.microTime.copy(fontSize = 8.5.sp), color = titleColor, maxLines = 1)
            Text(artist, style = type.microTime.copy(fontSize = 7.sp), color = artistColor, maxLines = 1)
        }
    }
}

@Composable
private fun BgSection(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(label, color = LocalElymsColors.current.inkSecondary, style = LocalElymsTypography.current.eyebrow)
        Spacer(Modifier.height(ElymsSpacing.groupLabelGap))
        Column(verticalArrangement = Arrangement.spacedBy(ElymsSpacing.sectionContent), content = content)
    }
}

@Composable
private fun BgCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = LocalElymsColors.current.surfaceElevated, shape = RoundedCornerShape(ElymsRadius.card)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = ElymsSpacing.cardHorizontal, vertical = ElymsSpacing.cardVertical),
            verticalArrangement = Arrangement.spacedBy(ElymsSpacing.descriptionGap),
            content = content,
        )
    }
}

@Composable
private fun <T> BgSegmentedRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val colors = LocalElymsColors.current
    val motion = LocalElymsMotion.current
    val pill = RoundedCornerShape(ElymsRadius.pill)
    Row(
        Modifier
            .fillMaxWidth()
            .selectableGroup()
            .background(colors.surfaceRecessed, pill)
            .padding(ElymsSpacing.baseline),
    ) {
        for ((value, label) in options) {
            val active = value == selected
            val fill by animateColorAsState(
                if (active) colors.surfaceElevated else Color.Transparent,
                animationSpec = tween(ElymsMotion.T2, easing = motion.standardFluid),
                label = "背景分段选择",
            )
            Box(
                Modifier
                    .weight(1f)
                    .clip(pill)
                    .background(fill)
                    .selectable(active, role = Role.RadioButton) { onSelect(value) }
                    .heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = LocalElymsTypography.current.rowTitle,
                    color = if (active) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
