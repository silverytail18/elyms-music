package my.elyms.music.ui.queue

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.QueuePort
import my.elyms.music.ui.catalog.SkeletonRows
import my.elyms.music.ui.catalog.rowDivider
import my.elyms.music.ui.player.MiniCoverSlot
import my.elyms.music.ui.player.Rhythm
import my.elyms.music.ui.player.edgeGlow
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*

/**
 * Full queue screen wired to [QueuePort] and [PlayerPort].
 * Subscribes on composition entry, commits pending delayed removals and closes subscriptions on disposal.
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

    // Drive delayed-commit undo window expiration strictly against the controller clock.
    LaunchedEffect(controller, uiState.pendingRemoval?.entryId, uiState.pendingRemoval?.deadlineMs) {
        if (uiState.pendingRemoval != null) {
            delay(controller.undoWindowMs)
            controller.checkPendingRemovalTimeout()
        }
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
            coverSlot = coverSlot,
            modifier = modifier,
        )
    }
}

/**
 * Stateless queue screen layout suitable for previews and custom hosts.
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
) {
    val listState = rememberLazyListState()
    val isSingleItem = (uiState.contentState as? QueueContentState.Content)?.isSingleItem == true
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    // Report user scroll transitions to enforce the user-scroll-first auto-follow policy.
    LaunchedEffect(listState.isScrollInProgress) {
        if (!isProgrammaticScroll) {
            if (listState.isScrollInProgress) {
                onUserScrollStarted()
            } else {
                onUserScrollEnded()
            }
        }
    }

    // Auto-scroll strictly when a new scroll request token arrives, targeting that request's index.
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

    // Track whether the current row is visible in the viewport.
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

    Scaffold(
        containerColor = LocalElymsColors.current.canvas,
        modifier = modifier.fillMaxSize(),
        topBar = {
            QueueTopBar(
                totalCount = uiState.totalCount,
                isSingleItem = isSingleItem,
                onBack = onBack,
            )
        },
        bottomBar = {
            uiState.pendingRemoval?.let { pending ->
                UndoRemovalBar(
                    pending = pending,
                    onUndo = onUndoRemove,
                    onDismiss = onDismissPendingRemove,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                QueueModeBar(
                    mode = uiState.mode,
                    enabled = uiState.contentState !is QueueContentState.Empty,
                    onCycleRepeatMode = onCycleRepeatMode,
                    onToggleShuffle = onToggleShuffle,
                )

                Box(modifier = Modifier.weight(1f)) {
                    when (val body = uiState.contentState) {
                        is QueueContentState.Loading -> {
                            Box(Modifier.padding(ElymsSpacing.page)) { SkeletonRows(body.message) }
                        }

                        is QueueContentState.Empty -> {
                            FolioEmpty(Glyph.Queue, "当前队列为空",
                                if (body.hasPendingRemoval || body.message != QUEUE_EMPTY_MESSAGE) body.message
                                else "从歌单或歌曲列表播放曲目后，当前队列会显示在这里")
                        }

                        is QueueContentState.Error -> {
                            FolioEmpty(Glyph.Queue, "未能载入队列", body.message)
                        }

                        is QueueContentState.Content -> {
                            QueueListPane(
                                items = body.items,
                                canReorder = body.canReorder,
                                listState = listState,
                                onItemClick = onItemClick,
                                onRetryCurrent = onRetryCurrent,
                                onRequestRemove = onRequestRemove,
                                onBeginDrag = onBeginDrag,
                                onUpdateDragTarget = onUpdateDragTarget,
                                onFinishDrag = onFinishDrag,
                                onCancelDrag = onCancelDrag,
                                coverSlot = coverSlot,
                            )
                            BottomFog(ElymsInsets.queueFog)
                        }
                    }

                    if (uiState.scrollFollow.showLocateCurrentButton &&
                        uiState.scrollFollow.currentVisibleIndex != null
                    ) {
                        FolioAction("定位当前", onLocateCurrent,
                            Modifier.align(Alignment.BottomEnd).padding(16.dp), selected = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueTopBar(
    totalCount: Int,
    isSingleItem: Boolean,
    onBack: (() -> Unit)?,
) {
    val subtitle = when {
        totalCount <= 0 -> "空队列"
        isSingleItem -> "共 1 首 · 单曲队列"
        else -> "共 $totalCount 首"
    }
    val type = LocalElymsTypography.current
    Row(Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.page, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("当前队列", style = type.subTopTitle)
        Text(subtitle, Modifier.weight(1f).padding(horizontal = 10.dp), style = type.metaCaption,
            color = LocalElymsColors.current.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onBack != null) FolioAction("完成", onBack, selected = true)
    }
}

@Composable
private fun QueueModeBar(
    mode: QueueModeUiState,
    enabled: Boolean,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.barInset)
        .barLine().padding(bottom = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FolioAction(mode.repeatLabel, onCycleRepeatMode, enabled = enabled)
            FolioAction(mode.shuffleLabel, onToggleShuffle, enabled = enabled, selected = mode.shuffle)
        }
        mode.reorderHint?.let { hint ->
            Text(hint, Modifier.padding(top = 6.dp), style = LocalElymsTypography.current.metaCaption,
                color = LocalElymsColors.current.inkSecondary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueListPane(
    items: List<QueueEntryUiState>,
    canReorder: Boolean,
    listState: LazyListState,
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
        contentPadding = PaddingValues(bottom = ElymsInsets.queueBottom - ElymsInsets.safeBottom),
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
                    showDivider = entry.displayIndex < items.lastIndex,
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
    showDivider: Boolean,
    canReorder: Boolean,
    onClick: () -> Unit,
    onRetry: () -> Unit,
    dragHandleModifier: Modifier,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val surface = when {
        entry.isBeingDragged -> colors.surfaceRecessed
        entry.isCurrent -> colors.surfaceElevated
        else -> colors.canvas
    }
    // 滑动底色只在前景移开后出现。不可用项仍遵从既有跳播和手动重试判定。
    Row(Modifier.fillMaxWidth().background(surface).edgeGlow(entry.aura, entry.isCurrent)
        .rowDivider(showDivider).folioClick(entry.isRowClickable, onClick = onClick)
        .padding(horizontal = ElymsSpacing.queueHorizontal, vertical = ElymsSpacing.queueVertical),
        verticalAlignment = Alignment.CenterVertically) {
        val alpha = if (entry.isDimmed) 0.55f else 1f
        CompositionLocalProvider(LocalQueueAura provides entry.aura) {
            coverSlot(entry.coverKey, Modifier.size(ElymsSpacing.queueCover)
                .clip(RoundedCornerShape(ElymsRadius.thumb)).alpha(alpha))
        }
        Spacer(Modifier.width(ElymsSpacing.rowImageGap))
        Column(Modifier.weight(1f).alpha(alpha)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(entry.title, Modifier.weight(1f, fill = false),
                    style = if (entry.isCurrent) type.currentRowTitle else type.rowTitle,
                    color = if (entry.isCurrent) colors.accentEmber else colors.inkPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (entry.isCurrent) {
                    Box(Modifier.semantics {
                        contentDescription = when {
                            entry.isBusy -> "加载中"
                            entry.isActivelyPlaying -> "播放中"
                            else -> "当前"
                        }
                    }) { Rhythm(entry.isActivelyPlaying) }
                    if (entry.isBusy) Text("加载中", style = type.microTime, color = colors.accentEmber)
                }
            }
            Spacer(Modifier.height(ElymsSpacing.rowTextGap))
            val availability = entry.availability
            val badge = availabilityBadgeText(availability)
            val downgraded = availability is QueueAvailabilityPresentation.Quality && availability.isDowngraded
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (badge != null && !downgraded) {
                    val ink = when (availability) {
                        is QueueAvailabilityPresentation.Preview -> colors.accentEmber
                        is QueueAvailabilityPresentation.Unavailable -> colors.accentDanger
                        else -> colors.accentSage
                    }
                    QueueBadge(badge, ink)
                }
                Text(entry.artist, Modifier.weight(1f), style = type.metaCaption,
                    color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (badge != null && downgraded) {
                Spacer(Modifier.height(4.dp))
                QueueBadge(badge, colors.accentSage)
            }
        }
        if (entry.canRetry) FolioAction("重试", onRetry, Modifier.padding(start = 8.dp))
        if (canReorder) {
            Spacer(Modifier.width(8.dp))
            Box(dragHandleModifier.size(width = 32.dp, height = 40.dp)
                .semantics { contentDescription = "拖动调整顺序" }, contentAlignment = Alignment.Center) {
                FolioIcon(Glyph.Drag, color = colors.inkTertiary)
            }
        }
    }
}

@Composable
private fun UndoRemovalBar(pending: PendingRemovalUiState, onUndo: () -> Unit, onDismiss: () -> Unit) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
        .background(colors.accentInk, RoundedCornerShape(ElymsRadius.card)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("已移出「${pending.title}」", Modifier.weight(1f), color = colors.inkInverse,
            style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        FolioAction("撤销", onUndo)
        Text("确认", Modifier.folioClick(onClick = onDismiss).padding(8.dp), color = colors.inkInverse,
            style = type.rowTitle)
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
    Text(text, Modifier.background(background, shape)
        .border(0.75.dp, ink.copy(alpha = 0.28f), shape).padding(horizontal = 5.dp),
        style = LocalElymsTypography.current.qualityBadge, color = ink)
}

private val LocalQueueAura = staticCompositionLocalOf { FilmAura.TokyoMidnight }

@Composable
private fun QueueCoverSlot(coverKey: String?, modifier: Modifier) {
    MiniCoverSlot(coverKey, modifier, LocalQueueAura.current, ElymsRadius.thumb)
}
