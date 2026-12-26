package my.elyms.music.ui.history

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch
import my.elyms.music.ui.catalog.CatalogRow
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.PaperRow
import my.elyms.music.ui.catalog.SkeletonRows
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryPort

@Composable
fun HistoryScreen(
    scope: AccountScope,
    historyPort: HistoryPort,
    replayCommand: HistoryReplayCommand? = null,
    onBack: (() -> Unit)? = null,
    showTopBar: Boolean = true,
    nowMsProvider: () -> Long = { System.currentTimeMillis() },
    zoneId: ZoneId = ZoneId.systemDefault(),
    modifier: Modifier = Modifier,
) {
    // Isolate controller, subscription, and state strictly by (scope, historyPort) so switching
    // account generation never renders stale entries or leaves dangling observers.
    key(scope, historyPort) {
        val controller = remember(scope, historyPort, replayCommand) {
            HistoryUiController(
                historyPort = historyPort,
                initialScope = scope,
                replayCommand = replayCommand,
                nowMsProvider = nowMsProvider,
                zoneId = zoneId,
            )
        }
        val rawState by controller.state.collectAsState()
        val uiState = resolveScopedHistoryUiState(expectedScope = scope, state = rawState)
        val coroutineScope = rememberCoroutineScope()

        LaunchedEffect(controller) {
            controller.start()
        }
        DisposableEffect(controller) {
            onDispose {
                controller.close()
            }
        }

        HistoryContent(
            uiState = uiState,
            onTrackClick = { trackId -> controller.replayTrack(trackId) },
            onRequestClear = { controller.requestClear() },
            onConfirmClear = {
                coroutineScope.launch {
                    controller.confirmClear()
                }
            },
            onCancelClear = { controller.cancelClear() },
            onDismissFeedback = { controller.dismissFeedback() },
            onBack = onBack,
            showTopBar = showTopBar,
            zoneId = zoneId,
            modifier = modifier,
        )
    }
}

@Composable
fun HistoryContent(
    uiState: HistoryUiState,
    onTrackClick: (Long) -> Unit,
    onRequestClear: () -> Unit,
    onConfirmClear: () -> Unit,
    onCancelClear: () -> Unit,
    onDismissFeedback: () -> Unit,
    onBack: (() -> Unit)? = null,
    showTopBar: Boolean = true,
    modifier: Modifier = Modifier,
    zoneId: ZoneId = ZoneId.systemDefault(),
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val clear: @Composable () -> Unit = {
        val enabled = uiState.canRequestClear && !uiState.isClearing
        Box(Modifier.heightIn(min = 36.dp).folioEnabled(enabled).folioClick(enabled, onClick = onRequestClear),
            contentAlignment = Alignment.Center) {
            Text(if (uiState.isClearing) "清空中…" else "清空历史", style = type.metaCaption,
                color = colors.accentEmber)
        }
    }
    Column(modifier.fillMaxSize()) {
        if (showTopBar) SecondaryHeader("播放历史", onBack, action = clear)
        val content = uiState.content
        if (content is HistoryContentState.Content) {
            Row(Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.page).padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("共 ${content.items.size} 首歌曲（按最近起播排序）", Modifier.weight(1f),
                    style = type.metaCaption, color = colors.inkSecondary)
                if (!showTopBar) clear()
            }
        }
        if (!uiState.feedbackMessage.isNullOrBlank()) {
            InlineNotice(uiState.feedbackMessage, onDismissFeedback, error = true)
        }
        Box(Modifier.weight(1f)) {
            when (content) {
                is HistoryContentState.Loading -> Box(Modifier.padding(ElymsSpacing.page)) {
                    SkeletonRows("正在加载播放历史…")
                }
                is HistoryContentState.Empty -> FolioEmpty(Glyph.History,
                    if (content.title == HistoryContentState.DEFAULT_EMPTY_TITLE) "尚无聆听足迹" else content.title,
                    content.subtitle)
                is HistoryContentState.Content -> key(content.scope) {
                    HistoryGroups(content.items, zoneId, onTrackClick)
                    BottomFog()
                }
            }
        }
    }

    if (uiState.isClearDialogVisible) {
        AlertDialog(
            onDismissRequest = onCancelClear,
            title = { Text(text = "清空播放历史") },
            text = {
                Text(text = "将删除全部本地播放历史，且不可恢复。确认继续吗？")
            },
            confirmButton = {
                TextButton(onClick = onConfirmClear) {
                    Text(
                        text = "确认清空",
                        color = colors.accentDanger,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelClear) {
                    Text(text = "取消")
                }
            },
        )
    }
}

internal fun groupHistoryByDate(items: List<HistoryTrackRowItem>, zoneId: ZoneId) =
    items.groupBy { Instant.ofEpochMilli(it.lastPlayedAtMs.coerceAtLeast(0L)).atZone(zoneId).toLocalDate() }

@Composable
private fun HistoryGroups(items: List<HistoryTrackRowItem>, zoneId: ZoneId, onTrackClick: (Long) -> Unit) {
    val days = remember(items, zoneId) { groupHistoryByDate(items, zoneId) }
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = ElymsSpacing.page,
        end = ElymsSpacing.page, bottom = ElymsInsets.secondaryBottom - ElymsInsets.safeBottom)) {
        days.forEach { (date, rows) ->
            item("day:$date") {
                Text("${date.year} 年 ${date.monthValue} 月 ${date.dayOfMonth} 日",
                    Modifier.padding(top = 20.dp, bottom = ElymsSpacing.groupLabelGap),
                    style = type.sectionTitle.copy(fontFeatureSettings = type.metaCaption.fontFeatureSettings))
            }
            itemsIndexed(rows, key = { _, item -> item.trackId }) { index, item ->
                PaperRow(index, rows.lastIndex) {
                    CatalogRow(CatalogRowItem(item.trackId, item.title, buildHistorySubtitle(item.artist, item.album)),
                        onClick = { onTrackClick(item.trackId) }) {
                        Column(Modifier.width(ElymsSpacing.historyTimeMin), horizontalAlignment = Alignment.End) {
                            Text(item.lastPlayedLabel, style = type.metaCaption, color = colors.inkSecondary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(ElymsSpacing.rowTextGap))
                            Text(item.playCountLabel, style = type.microTime, color = colors.inkTertiary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

internal fun buildHistorySubtitle(artist: String?, album: String?): String {
    val cleanArtist = artist?.trim().orEmpty()
    val cleanAlbum = album?.trim().orEmpty()
    return when {
        cleanArtist.isNotEmpty() && cleanAlbum.isNotEmpty() -> "$cleanArtist · $cleanAlbum"
        cleanArtist.isNotEmpty() -> cleanArtist
        cleanAlbum.isNotEmpty() -> cleanAlbum
        else -> "未知歌手"
    }
}
