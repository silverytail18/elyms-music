package my.elyms.music.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import kotlinx.coroutines.launch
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
) {
    Column(modifier = modifier.fillMaxSize()) {
        if (showTopBar) {
            HistoryTopBar(
                canRequestClear = uiState.canRequestClear,
                isClearing = uiState.isClearing,
                onBack = onBack,
                onRequestClear = onRequestClear,
            )
        } else if (uiState.content is HistoryContentState.Content) {
            HistoryActionStrip(
                songCount = uiState.content.items.size,
                canRequestClear = uiState.canRequestClear,
                isClearing = uiState.isClearing,
                onRequestClear = onRequestClear,
            )
        }

        if (!uiState.feedbackMessage.isNullOrBlank()) {
            HistoryFeedbackBanner(
                message = uiState.feedbackMessage,
                onDismiss = onDismissFeedback,
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            when (val content = uiState.content) {
                is HistoryContentState.Loading -> HistoryLoadingPane()
                is HistoryContentState.Empty -> HistoryEmptyPane(
                    title = content.title,
                    subtitle = content.subtitle,
                )
                is HistoryContentState.Content -> {
                    key(content.scope.accountKey, content.scope.generation) {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(
                                items = content.items,
                                key = { item -> item.trackId },
                            ) { item ->
                                HistoryTrackRow(
                                    item = item,
                                    onClick = { onTrackClick(item.trackId) },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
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
                        color = MaterialTheme.colorScheme.error,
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

@Composable
private fun HistoryTopBar(
    canRequestClear: Boolean,
    isClearing: Boolean,
    onBack: (() -> Unit)?,
    onRequestClear: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (onBack != null) {
                    TextButton(onClick = onBack) {
                        Text(text = "返回")
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = "播放历史",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onRequestClear,
                    enabled = canRequestClear && !isClearing,
                ) {
                    Text(text = if (isClearing) "清空中…" else "清空")
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun HistoryActionStrip(
    songCount: Int,
    canRequestClear: Boolean,
    isClearing: Boolean,
    onRequestClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "共 $songCount 首歌曲（按最近起播排序）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onRequestClear,
            enabled = canRequestClear && !isClearing,
        ) {
            Text(text = if (isClearing) "清空中…" else "清空历史")
        }
    }
    HorizontalDivider()
}

@Composable
private fun HistoryFeedbackBanner(
    message: String,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text(text = "知道了")
            }
        }
    }
}

@Composable
private fun HistoryLoadingPane() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "正在加载播放历史…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HistoryEmptyPane(
    title: String,
    subtitle: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun HistoryTrackRow(
    item: HistoryTrackRowItem,
    onClick: () -> Unit,
) {
    val subtitle = buildHistorySubtitle(artist = item.artist, album = item.album)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Cover placeholder keyed only by local opaque coverKey; falls back gracefully when absent.
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = item.title.trim().take(1).ifEmpty { "♪" },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = item.lastPlayedLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = item.playCountLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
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
