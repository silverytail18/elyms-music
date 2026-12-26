package my.elyms.music.ui.queue

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.QueuePort
import my.elyms.music.domain.RepeatMode
import my.elyms.music.ui.catalog.SkeletonRows
import my.elyms.music.ui.player.MiniCoverSlot
import my.elyms.music.ui.player.Rhythm
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*
import my.elyms.music.ui.theme.astral.AstralFourPointStarIcon

/**
 * 队列入口统一路由到毛砂底部抽屉实现（§3.7）：不再与整页形态两套并存。
 * 保留既有公开签名供外部预览/宿主兼容调用。
 */
@Composable
fun QueueScreen(
    queuePort: QueuePort,
    playerPort: PlayerPort,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        QueueCoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
    onLoadFeaturedQueue: (() -> Unit)? = null,
) {
    QueueDrawerOverlay(
        visible = true,
        queuePort = queuePort,
        playerPort = playerPort,
        onDismiss = { onBack?.invoke() },
        modifier = modifier,
        onLoadFeaturedQueue = onLoadFeaturedQueue,
        coverSlot = coverSlot,
    )
}

/**
 * 抽屉内部队列主体，复用既有 [QueueUiController] 全部交互语义（拖拽重排、滑动删除、延迟提交撤销方案 A、超时检查）。
 */
@Composable
internal fun QueueScreenBody(
    queuePort: QueuePort,
    playerPort: PlayerPort,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onLoadFeaturedQueue: (() -> Unit)? = null,
    coverSlot: (@Composable (coverKey: String?, modifier: Modifier) -> Unit)? = null,
) {
    val controller = remember(queuePort, playerPort) {
        QueueUiController(
            queuePort = queuePort,
            playerPort = playerPort,
        )
    }

    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }

    val uiState by controller.state.collectAsState()

    // 严格按控制器时钟驱动延迟提交撤销窗口超时检查（方案 A）。
    LaunchedEffect(controller, uiState.pendingRemoval?.entryId, uiState.pendingRemoval?.deadlineMs) {
        if (uiState.pendingRemoval != null) {
            delay(controller.undoWindowMs)
            controller.checkPendingRemovalTimeout()
        }
    }

    val resolvedCoverSlot: @Composable (String?, Modifier) -> Unit = coverSlot ?: { key, slotModifier ->
        QueueCoverSlot(coverKey = key, modifier = slotModifier)
    }

    key(controller) {
        QueueContent(
            uiState = uiState,
            onItemClick = { entryId -> controller.onItemClick(entryId) },
            onRetryCurrent = { controller.retryCurrent() },
            onCycleRepeatMode = { controller.cycleRepeatMode() },
            onToggleShuffle = { controller.toggleShuffle() },
            onRequestRemove = { entryId -> controller.requestRemove(entryId) },
            onUndoRemove = { controller.undoPendingRemove() },
            onDismissPendingRemove = { controller.commitPendingRemoval() },
            onBeginDrag = { entryId -> controller.beginDrag(entryId) },
            onUpdateDragTarget = { toIndex -> controller.updateDragTarget(toIndex) },
            onFinishDrag = { controller.finishDrag() },
            onCancelDrag = { controller.cancelDrag() },
            onUserScrollStarted = { controller.onUserScrollStarted() },
            onUserScrollEnded = { controller.onUserScrollEnded() },
            onCurrentItemVisibilityChanged = { visible -> controller.onCurrentItemVisibilityChanged(visible) },
            onLocateCurrent = { controller.requestLocateCurrent() },
            onBack = onBack,
            coverSlot = resolvedCoverSlot,
            modifier = modifier,
            onClearQueue = { controller.clearQueue() },
            onLoadFeaturedQueue = onLoadFeaturedQueue,
        )
    }
}

/**
 * 无状态队列抽屉内容布局（§3.7），供抽屉本体与预览/自定义宿主复用。
 */
@Composable
fun QueueContent(
    uiState: QueueUiState,
    onItemClick: (UUID) -> Unit,
    onRetryCurrent: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onRequestRemove: (UUID) -> Unit,
    onUndoRemove: () -> Unit,
    onDismissPendingRemove: () -> Unit,
    onBeginDrag: (UUID) -> Boolean,
    onUpdateDragTarget: (Int) -> Boolean,
    onFinishDrag: () -> Boolean,
    onCancelDrag: () -> Boolean,
    onUserScrollStarted: () -> Unit,
    onUserScrollEnded: () -> Unit,
    onCurrentItemVisibilityChanged: (Boolean) -> Unit,
    onLocateCurrent: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        QueueCoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
    onClearQueue: (() -> Unit)? = null,
    onLoadFeaturedQueue: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val isSingleItem = (uiState.contentState as? QueueContentState.Content)?.isSingleItem == true
    val actions = uiState.toDrawerActionsState(hasFeaturedAction = onLoadFeaturedQueue != null)
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (!isProgrammaticScroll) {
            if (listState.isScrollInProgress) {
                onUserScrollStarted()
            } else {
                onUserScrollEnded()
            }
        }
    }

    val currentVisibleIndex = uiState.scrollFollow.currentVisibleIndex
    var lastHandledScrollToken by remember { mutableLongStateOf(0L) }
    val scrollRequestToken = uiState.scrollFollow.scrollRequest?.token
    LaunchedEffect(scrollRequestToken) {
        val nextRequest = resolveNextScrollTarget(
            scrollFollow = uiState.scrollFollow,
            lastHandledToken = lastHandledScrollToken,
        )
        if (nextRequest != null) {
            lastHandledScrollToken = nextRequest.token
            isProgrammaticScroll = true
            try {
                listState.animateScrollToItem(index = nextRequest.targetIndex)
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    val isCurrentVisible by remember(listState, currentVisibleIndex) {
        derivedStateOf {
            if (currentVisibleIndex == null) {
                true
            } else {
                val visibleItems = listState.layoutInfo.visibleItemsInfo
                if (visibleItems.isEmpty()) {
                    true
                } else {
                    visibleItems.any { it.index == currentVisibleIndex }
                }
            }
        }
    }

    LaunchedEffect(isCurrentVisible) {
        onCurrentItemVisibilityChanged(isCurrentVisible)
    }

    val colors = LocalElymsColors.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listBottomPadding = (ElymsInsets.queueBottom - ElymsInsets.safeBottom) + navBottom

    Column(modifier = modifier.fillMaxSize()) {
        // 抽屉顶部 34×4dp 握把条
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 10.dp)
                .size(width = 34.dp, height = 4.dp)
                .background(colors.hairlineStrong, CircleShape),
        )

        QueueSheetHeader(
            totalCount = uiState.totalCount,
            isSingleItem = isSingleItem,
            canClear = actions.canClear && onClearQueue != null,
            onClear = { onClearQueue?.invoke() },
            onBack = onBack,
        )

        QueueModeBar(
            mode = uiState.mode,
            repeatEnabled = actions.canToggleRepeat,
            shuffleEnabled = actions.canToggleShuffle,
            onCycleRepeatMode = onCycleRepeatMode,
            onToggleShuffle = onToggleShuffle,
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val body = uiState.contentState) {
                is QueueContentState.Loading -> {
                    Box(Modifier.padding(ElymsSpacing.page)) { SkeletonRows(body.message) }
                }

                is QueueContentState.Empty -> {
                    FolioEmpty(
                        icon = Glyph.Queue,
                        title = "当前队列为空",
                        description = if (body.hasPendingRemoval || body.message != QUEUE_EMPTY_MESSAGE) {
                            body.message
                        } else {
                            "从歌单或歌曲列表播放曲目后，当前队列会显示在这里"
                        },
                        action = if (actions.showLoadFeaturedAction) "载入精选队列" else null,
                        onAction = if (actions.showLoadFeaturedAction) onLoadFeaturedQueue else null,
                        bottom = listBottomPadding,
                    )
                }

                is QueueContentState.Error -> {
                    FolioEmpty(Glyph.Queue, "未能载入队列", body.message, bottom = listBottomPadding)
                }

                is QueueContentState.Content -> {
                    QueueListPane(
                        items = body.items,
                        canReorder = body.canReorder,
                        listState = listState,
                        bottomPadding = listBottomPadding,
                        onItemClick = onItemClick,
                        onRetryCurrent = onRetryCurrent,
                        onRequestRemove = onRequestRemove,
                        onBeginDrag = onBeginDrag,
                        onUpdateDragTarget = onUpdateDragTarget,
                        onFinishDrag = onFinishDrag,
                        onCancelDrag = onCancelDrag,
                        coverSlot = coverSlot,
                    )
                    // 32dp 毛砂底部微雾（§3.7）
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(ElymsInsets.queueFog)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        colors.surfaceSheet.copy(alpha = 0f),
                                        colors.surfaceSheet,
                                    ),
                                ),
                            ),
                    )
                }
            }

            if (uiState.scrollFollow.showLocateCurrentButton &&
                uiState.scrollFollow.currentVisibleIndex != null
            ) {
                FolioAction(
                    label = "定位当前",
                    onClick = onLocateCurrent,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = ElymsSpacing.page, vertical = 14.dp)
                        .navigationBarsPadding(),
                    selected = true,
                )
            }
        }

        uiState.pendingRemoval?.let { pending ->
            UndoRemovalBar(
                pending = pending,
                onUndo = onUndoRemove,
                onDismiss = onDismissPendingRemove,
                modifier = Modifier.navigationBarsPadding(),
            )
        }
    }
}

@Composable
private fun QueueSheetHeader(
    totalCount: Int,
    isSingleItem: Boolean,
    canClear: Boolean,
    onClear: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val subtitle = when {
        totalCount <= 0 -> "共 0 首 · 队列为空"
        isSingleItem -> "共 1 首 · 单曲队列"
        else -> "共 $totalCount 首 · 轻触切歌"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ElymsSpacing.page)
            .padding(top = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "当前队列",
                style = type.subTopTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = type.microTime,
                color = colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SheetQuietAction(
                label = "清空",
                enabled = canClear,
                color = colors.accentEmber,
                onClick = onClear,
            )
            if (onBack != null) {
                SheetQuietAction(
                    label = "完成",
                    enabled = true,
                    color = colors.inkSecondary,
                    onClick = onBack,
                )
            }
        }
    }
}

@Composable
private fun SheetQuietAction(
    label: String,
    enabled: Boolean,
    color: Color,
    onClick: () -> Unit,
) {
    val type = LocalElymsTypography.current
    Box(
        modifier = Modifier
            .folioEnabled(enabled)
            .clip(CircleShape)
            .folioClick(enabled = enabled, scale = 0.96f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = type.metaCaption.copy(fontWeight = FontWeight.Medium),
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
private fun QueueModeBar(
    mode: QueueModeUiState,
    repeatEnabled: Boolean,
    shuffleEnabled: Boolean,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val repeatActive = mode.repeatMode != RepeatMode.OFF
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ElymsSpacing.barInset)
            .barLine()
            .padding(bottom = 12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QueueModeChip(
                label = mode.repeatLabel,
                active = repeatActive,
                enabled = repeatEnabled,
                onClick = onCycleRepeatMode,
            )
            QueueModeChip(
                label = mode.shuffleLabel,
                active = mode.shuffle,
                enabled = shuffleEnabled,
                onClick = onToggleShuffle,
            )
        }
        mode.reorderHint?.let { hint ->
            Text(
                text = hint,
                modifier = Modifier.padding(top = 6.dp),
                style = type.metaCaption,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun QueueModeChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val surface = if (active) colors.accentEmberSoft else colors.surfaceRecessed
    val ink = if (active) colors.accentEmber else colors.inkSecondary
    Box(
        modifier = Modifier
            .folioEnabled(enabled)
            .clip(CircleShape)
            .folioClick(enabled = enabled, scale = 0.965f, surface = surface, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = type.metaCaption.copy(fontWeight = FontWeight.Medium),
            color = ink,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueListPane(
    items: List<QueueEntryUiState>,
    canReorder: Boolean,
    listState: LazyListState,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onItemClick: (UUID) -> Unit,
    onRetryCurrent: () -> Unit,
    onRequestRemove: (UUID) -> Unit,
    onBeginDrag: (UUID) -> Boolean,
    onUpdateDragTarget: (Int) -> Boolean,
    onFinishDrag: () -> Boolean,
    onCancelDrag: () -> Boolean,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    val latestItems by rememberUpdatedState(items)
    val colors = LocalElymsColors.current

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottomPadding),
    ) {
        items(
            items = items,
            key = { it.entryId },
        ) { entry ->
            var rowHeightPx by remember(entry.entryId) { mutableIntStateOf(0) }
            var dragAccumulatedY by remember(entry.entryId) { mutableFloatStateOf(0f) }
            var dragVisualOffsetY by remember(entry.entryId) { mutableFloatStateOf(0f) }
            var dragStartDisplayIndex by remember(entry.entryId) { mutableIntStateOf(entry.displayIndex) }

            val dismissState = rememberSwipeToDismissBoxState(
                confirmValueChange = { targetValue ->
                    if (targetValue == SwipeToDismissBoxValue.EndToStart) {
                        onRequestRemove(entry.entryId)
                        true
                    } else {
                        false
                    }
                },
            )

            SwipeToDismissBox(
                state = dismissState,
                enableDismissFromStartToEnd = false,
                enableDismissFromEndToStart = !entry.isBeingDragged,
                backgroundContent = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.dangerPressed)
                            .padding(horizontal = ElymsSpacing.page),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            text = "移出队列",
                            style = LocalElymsTypography.current.rowTitle,
                            color = colors.accentDanger,
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(if (entry.isBeingDragged) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (entry.isBeingDragged) dragVisualOffsetY else 0f
                    }
                    .onSizeChanged { size ->
                        if (size.height > 0) {
                            rowHeightPx = size.height
                        }
                    },
            ) {
                QueueEntryRow(
                    entry = entry,
                    canReorder = canReorder,
                    onClick = { onItemClick(entry.entryId) },
                    onRetry = onRetryCurrent,
                    dragHandleModifier = if (canReorder) {
                        Modifier.pointerInput(entry.entryId) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    val currentIdx = latestItems
                                        .indexOfFirst { it.entryId == entry.entryId }
                                        .coerceAtLeast(0)
                                    dragStartDisplayIndex = currentIdx
                                    dragAccumulatedY = 0f
                                    dragVisualOffsetY = 0f
                                    onBeginDrag(entry.entryId)
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    val stepPx = rowHeightPx.coerceAtLeast(1).toFloat()
                                    dragAccumulatedY += dragAmount
                                    val deltaSteps = (dragAccumulatedY / stepPx).roundToInt()
                                    val targetIndex = (dragStartDisplayIndex + deltaSteps)
                                        .coerceIn(0, (latestItems.size - 1).coerceAtLeast(0))
                                    val appliedSteps = targetIndex - dragStartDisplayIndex
                                    dragVisualOffsetY = dragAccumulatedY - appliedSteps * stepPx
                                    onUpdateDragTarget(targetIndex)
                                },
                                onDragEnd = {
                                    dragAccumulatedY = 0f
                                    dragVisualOffsetY = 0f
                                    onFinishDrag()
                                },
                                onDragCancel = {
                                    dragAccumulatedY = 0f
                                    dragVisualOffsetY = 0f
                                    onCancelDrag()
                                },
                            )
                        }
                    } else {
                        Modifier
                    },
                    coverSlot = coverSlot,
                )
            }
        }
    }
}

@Composable
private fun QueueEntryRow(
    entry: QueueEntryUiState,
    canReorder: Boolean,
    onClick: () -> Unit,
    onRetry: () -> Unit,
    dragHandleModifier: Modifier,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val rowShape = RoundedCornerShape(14.dp)
    val rowBgModifier = when {
        entry.isBeingDragged -> Modifier.background(colors.surfaceRecessed, rowShape)
        entry.isCurrent -> Modifier.background(
            Brush.horizontalGradient(
                listOf(colors.accentEmberSoft, colors.accentEmber.copy(alpha = 0.02f)),
            ),
            rowShape,
        )
        else -> Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .then(rowBgModifier)
            .folioClick(entry.isRowClickable, onClick = onClick)
            .padding(horizontal = ElymsSpacing.queueHorizontal, vertical = ElymsSpacing.queueVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (entry.isDimmed) 0.55f else 1f
        if (astral != null) {
            Box(
                modifier = Modifier.width(16.dp).alpha(alpha),
                contentAlignment = Alignment.Center,
            ) {
                AstralFourPointStarIcon(
                    size = 8.dp,
                    color = if (entry.isCurrent) astral.gemBright else colors.inkTertiary,
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        CompositionLocalProvider(LocalQueueAura provides entry.aura) {
            coverSlot(
                entry.coverKey,
                Modifier
                    .size(ElymsSpacing.queueCover)
                    .clip(RoundedCornerShape(ElymsRadius.thumb))
                    .alpha(alpha),
            )
        }
        Spacer(Modifier.width(ElymsSpacing.rowImageGap))
        Column(Modifier.weight(1f).alpha(alpha)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = if (entry.isCurrent) type.currentRowTitle else type.rowTitle,
                    color = if (entry.isCurrent) colors.accentEmber else colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.isCurrent) {
                    Box(
                        Modifier.semantics {
                            contentDescription = when {
                                entry.isBusy -> "加载中"
                                entry.isActivelyPlaying -> "播放中"
                                else -> "当前"
                            }
                        },
                    ) { Rhythm(entry.isActivelyPlaying) }
                    if (entry.isBusy) Text("加载中", style = type.microTime, color = colors.accentEmber)
                }
            }
            Spacer(Modifier.height(ElymsSpacing.rowTextGap))
            val availability = entry.availability
            val badge = availabilityBadgeText(availability)
            val downgraded = availability is QueueAvailabilityPresentation.Quality && availability.isDowngraded
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (badge != null && !downgraded) {
                    val ink = when (availability) {
                        is QueueAvailabilityPresentation.Preview -> colors.accentEmber
                        is QueueAvailabilityPresentation.Unavailable -> colors.accentDanger
                        else -> colors.accentSage
                    }
                    QueueBadge(badge, ink)
                }
                Text(
                    text = entry.artist,
                    modifier = Modifier.weight(1f),
                    style = type.metaCaption,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (badge != null && downgraded) {
                Spacer(Modifier.height(4.dp))
                QueueBadge(badge, colors.accentSage)
            }
        }
        if (entry.canRetry) FolioAction("重试", onRetry, Modifier.padding(start = 8.dp))
        if (canReorder) {
            Spacer(Modifier.width(8.dp))
            Box(
                dragHandleModifier
                    .size(width = 32.dp, height = 40.dp)
                    .semantics { contentDescription = "拖动调整顺序" },
                contentAlignment = Alignment.Center,
            ) {
                FolioIcon(Glyph.Drag, color = colors.inkTertiary)
            }
        }
    }
}

@Composable
private fun UndoRemovalBar(
    pending: PendingRemovalUiState,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .background(colors.accentInk, RoundedCornerShape(ElymsRadius.card))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "已移出「${pending.title}」",
            modifier = Modifier.weight(1f),
            color = colors.inkInverse,
            style = type.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FolioAction("撤销", onUndo)
        Text(
            text = "确认",
            modifier = Modifier.folioClick(onClick = onDismiss).padding(8.dp),
            color = colors.inkInverse,
            style = type.rowTitle,
        )
    }
}

@Composable
private fun QueueBadge(text: String, ink: Color) {
    val shape = RoundedCornerShape(ElymsRadius.micro)
    val colors = LocalElymsColors.current
    val background = when (ink) {
        colors.accentEmber -> colors.accentEmberSoft
        colors.accentSage -> colors.accentSageSoft
        else -> colors.dangerPressed
    }
    Text(
        text = text,
        modifier = Modifier
            .background(background, shape)
            .border(0.75.dp, ink.copy(alpha = 0.28f), shape)
            .padding(horizontal = 5.dp),
        style = LocalElymsTypography.current.qualityBadge,
        color = ink,
        maxLines = 1,
    )
}

private val LocalQueueAura = staticCompositionLocalOf { FilmAura.TokyoMidnight }

@Composable
private fun QueueCoverSlot(coverKey: String?, modifier: Modifier) {
    MiniCoverSlot(coverKey, modifier, LocalQueueAura.current, ElymsRadius.thumb)
}
