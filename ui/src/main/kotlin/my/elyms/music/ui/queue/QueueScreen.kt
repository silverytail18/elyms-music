package my.elyms.music.ui.queue

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.QueuePort
import my.elyms.music.ui.player.CoverSlot
import my.elyms.music.ui.player.DefaultCoverPlaceholder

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
                    onCycleRepeatMode = onCycleRepeatMode,
                    onToggleShuffle = onToggleShuffle,
                )

                HorizontalDivider()

                Box(modifier = Modifier.weight(1f)) {
                    when (val body = uiState.contentState) {
                        is QueueContentState.Loading -> {
                            QueueLoadingPane(message = body.message)
                        }

                        is QueueContentState.Empty -> {
                            QueueEmptyPane(message = body.message)
                        }

                        is QueueContentState.Error -> {
                            QueueErrorPane(message = body.message)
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
                        }
                    }

                    if (uiState.scrollFollow.showLocateCurrentButton &&
                        uiState.scrollFollow.currentVisibleIndex != null
                    ) {
                        FilledTonalButton(
                            onClick = onLocateCurrent,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(16.dp),
                        ) {
                            Text(text = "定位当前")
                        }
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
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    TextButton(onClick = onBack) {
                        Text(text = "返回")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "当前队列",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun QueueModeBar(
    mode: QueueModeUiState,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(onClick = onCycleRepeatMode) {
                Text(text = mode.repeatLabel)
            }
            if (mode.shuffle) {
                Button(onClick = onToggleShuffle) {
                    Text(text = mode.shuffleLabel)
                }
            } else {
                OutlinedButton(onClick = onToggleShuffle) {
                    Text(text = mode.shuffleLabel)
                }
            }
        }
        mode.reorderHint?.let { hint ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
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
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            text = "移出队列",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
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
            HorizontalDivider()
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
    val containerColor = when {
        entry.isBeingDragged -> MaterialTheme.colorScheme.surfaceContainerHighest
        entry.isCurrent -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.surface
    }
    val contentAlpha = if (entry.isDimmed) 0.55f else 1f
    val titleColor = if (entry.isCurrent) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.isRowClickable, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.alpha(contentAlpha)) {
                coverSlot(
                    entry.coverKey,
                    Modifier.size(44.dp),
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(contentAlpha),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (entry.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (entry.isCurrent) {
                        QueueBadge(
                            text = when {
                                entry.isBusy -> "加载中"
                                entry.isActivelyPlaying -> "播放中"
                                else -> "当前"
                            },
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    when (val availability = entry.availability) {
                        QueueAvailabilityPresentation.Normal -> Unit

                        is QueueAvailabilityPresentation.Quality -> {
                            if (!availability.isDowngraded) {
                                availabilityBadgeText(availability)?.let { text ->
                                    QueueBadge(
                                        text = text,
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }

                        is QueueAvailabilityPresentation.Preview -> {
                            availabilityBadgeText(availability)?.let { text ->
                                QueueBadge(
                                    text = text,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            }
                        }

                        is QueueAvailabilityPresentation.Unavailable -> {
                            availabilityBadgeText(availability)?.let { text ->
                                QueueBadge(
                                    text = text,
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }

                val downgradedQuality = entry.availability as? QueueAvailabilityPresentation.Quality
                if (downgradedQuality != null && downgradedQuality.isDowngraded) {
                    availabilityBadgeText(downgradedQuality)?.let { text ->
                        Spacer(modifier = Modifier.height(4.dp))
                        QueueBadge(
                            text = text,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            if (entry.canRetry) {
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = onRetry) {
                    Text(text = "重试")
                }
            }

            if (canReorder) {
                Spacer(modifier = Modifier.width(8.dp))
                DragHandleGlyph(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = dragHandleModifier
                        .size(width = 32.dp, height = 40.dp)
                        .semantics { contentDescription = "拖动调整顺序" },
                )
            }
        }
    }
}

@Composable
private fun UndoRemovalBar(
    pending: PendingRemovalUiState,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已移出「${pending.title}」",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onUndo) {
                Text(
                    text = "撤销",
                    color = MaterialTheme.colorScheme.inversePrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            TextButton(onClick = onDismiss) {
                Text(
                    text = "确认",
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
    }
}

@Composable
private fun QueueLoadingPane(
    message: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QueueEmptyPane(
    message: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "从歌单或歌曲列表播放曲目后，当前队列会显示在这里",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QueueErrorPane(
    message: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.errorContainer,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun QueueBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun QueueCoverSlot(
    coverKey: String?,
    modifier: Modifier = Modifier,
) {
    CoverSlot(
        coverKey = coverKey,
        modifier = modifier,
        cornerRadius = 8.dp,
    ) { key ->
        DefaultCoverPlaceholder(
            coverKey = key,
            cornerRadius = 8.dp,
            iconSize = 22.dp,
        )
    }
}

@Composable
private fun DragHandleGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val left = size.width * 0.25f
        val right = size.width * 0.75f
        val stroke = 2.dp.toPx()
        val ys = listOf(size.height * 0.34f, size.height * 0.50f, size.height * 0.66f)
        ys.forEach { y ->
            drawLine(
                color = color,
                start = Offset(left, y),
                end = Offset(right, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}
