package my.elyms.music.ui.catalog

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CatalogPort
import my.elyms.music.domain.HistoryPort
import my.elyms.music.domain.PlaybackQueue
import my.elyms.music.domain.PlayerPort
import my.elyms.music.ui.history.HistoryReplayCommand
import my.elyms.music.ui.history.HistoryScreen
import my.elyms.music.ui.history.QueuePlayerHistoryReplayCommand

@Composable
fun CatalogShellScreen(
    scope: AccountScope,
    catalogPort: CatalogPort,
    onRefreshRequested: ((AppTab, AccountScope) -> Unit)? = null,
    modifier: Modifier = Modifier,
    historyPort: HistoryPort? = null,
    playbackQueue: PlaybackQueue? = null,
    playerPort: PlayerPort? = null,
    historyReplayCommand: HistoryReplayCommand? = null,
    onTrackClick: ((CatalogRowItem) -> Unit)? = null,
    headerActions: @Composable () -> Unit = {},
    recommendations: (@Composable () -> Unit)? = null,
    search: (@Composable () -> Unit)? = null,
) {
    // Isolate controller, collected state, and coroutines strictly by (scope, catalogPort)
    // so switching account or generation never shows stale data or runs stale click coroutines.
    key(scope, catalogPort) {
        val controller = remember(scope, catalogPort) {
            CatalogUiController(catalogPort = catalogPort, initialScope = scope)
        }
        val rawUiState by controller.state.collectAsState()
        val uiState = resolveScopedCatalogUiState(expectedScope = scope, state = rawUiState)
        val coroutineScope = rememberCoroutineScope()
        var isHistoryOpen by remember(scope, historyPort) { mutableStateOf(false) }
        val replayCommand = remember(historyReplayCommand, playbackQueue, playerPort) {
            historyReplayCommand ?: if (playbackQueue != null && playerPort != null) {
                QueuePlayerHistoryReplayCommand(
                    playbackQueue = playbackQueue,
                    playerPort = playerPort,
                )
            } else {
                null
            }
        }

        LaunchedEffect(scope, catalogPort) {
            controller.loadPlaylists()
            controller.loadLiked()
        }

        val renderedScope = uiState.activeScope
        CatalogShellContent(
            uiState = uiState,
            onSelectTab = { tab ->
                if (tab != AppTab.Mine) {
                    isHistoryOpen = false
                }
                controller.selectTab(tab)
            },
            onSelectMineSection = { section -> controller.selectMineSection(section) },
            onBackFromDetail = { controller.closePlaylistDetail() },
            onPlaylistClick = { playlistId ->
                val playlist = controller.findPlaylist(renderedScope, playlistId)
                    ?: return@CatalogShellContent
                coroutineScope.launch {
                    controller.openPlaylistDetail(
                        playlist = playlist,
                        expectedScope = renderedScope,
                    )
                }
            },
            onRefresh = onRefreshRequested?.let { callback ->
                { callback(uiState.selectedTab, renderedScope) }
            },
            onRetry = {
                coroutineScope.launch {
                    controller.retryCurrentTab()
                }
            },
            modifier = modifier,
            onTrackClick = onTrackClick,
            headerActions = headerActions,
            recommendations = recommendations,
            search = search,
            isHistoryOpen = isHistoryOpen && historyPort != null,
            onOpenHistory = historyPort?.let { { isHistoryOpen = true } },
            onCloseHistory = { isHistoryOpen = false },
            historyContent = historyPort?.let { port ->
                {
                    HistoryScreen(
                        scope = renderedScope,
                        historyPort = port,
                        replayCommand = replayCommand,
                        showTopBar = false,
                    )
                }
            },
        )
    }
}

@Composable
fun CatalogShellContent(
    uiState: CatalogShellUiState,
    onSelectTab: (AppTab) -> Unit,
    onSelectMineSection: (MineSection) -> Unit,
    onBackFromDetail: () -> Unit,
    onPlaylistClick: (Long) -> Unit,
    onRefresh: (() -> Unit)?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    isHistoryOpen: Boolean = false,
    onOpenHistory: (() -> Unit)? = null,
    onCloseHistory: (() -> Unit)? = null,
    historyContent: (@Composable () -> Unit)? = null,
    onTrackClick: ((CatalogRowItem) -> Unit)? = null,
    headerActions: @Composable () -> Unit = {},
    recommendations: (@Composable () -> Unit)? = null,
    search: (@Composable () -> Unit)? = null,
) {
    val isInHistory = uiState.selectedTab == AppTab.Mine &&
        isHistoryOpen &&
        historyContent != null
    val isInPlaylistDetail = uiState.selectedTab == AppTab.Mine &&
        !isInHistory &&
        uiState.mineSection == MineSection.PlaylistDetail

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            CatalogHeader(
                title = when {
                    uiState.selectedTab == AppTab.Recommend -> AppTab.Recommend.title
                    uiState.selectedTab == AppTab.Search -> AppTab.Search.title
                    isInHistory -> "播放历史"
                    isInPlaylistDetail -> uiState.selectedPlaylist?.title ?: MineSection.PlaylistDetail.title
                    else -> AppTab.Mine.title
                },
                subtitle = if (isInPlaylistDetail) {
                    uiState.selectedPlaylist?.let { "${it.count} 首曲目" }
                } else {
                    null
                },
                onBack = when {
                    isInHistory -> onCloseHistory
                    isInPlaylistDetail -> onBackFromDetail
                    else -> null
                },
                onRefresh = if (uiState.selectedTab == AppTab.Mine && !isInHistory) onRefresh else null,
                actions = headerActions,
            )
        },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = uiState.selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        icon = {
                            Text(
                                text = tab.title.take(1),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        },
                        label = { Text(text = tab.title) },
                    )
                }
            }
        },
    ) { innerPadding ->
        // Reset list state completely when AccountScope generation changes so items never mix.
        key(uiState.activeScope.accountKey, uiState.activeScope.generation) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (uiState.selectedTab) {
                    AppTab.Recommend -> if (recommendations != null) recommendations() else PlaceholderTabPane(
                        title = AppTab.Recommend.title,
                        description = "推荐页占位，后续版本接入",
                    )

                    AppTab.Search -> if (search != null) search() else PlaceholderTabPane(
                        title = AppTab.Search.title,
                        description = "搜索页占位，后续版本接入",
                    )

                    AppTab.Mine -> if (isInHistory && historyContent != null) {
                        historyContent()
                    } else {
                        MineCatalogPane(
                            uiState = uiState,
                            onSelectMineSection = onSelectMineSection,
                            onPlaylistClick = onPlaylistClick,
                            onTrackClick = onTrackClick,
                            onRefresh = onRefresh,
                            onRetry = onRetry,
                            onOpenHistory = onOpenHistory,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceholderTabPane(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MineCatalogPane(
    uiState: CatalogShellUiState,
    onSelectMineSection: (MineSection) -> Unit,
    onPlaylistClick: (Long) -> Unit,
    onRefresh: (() -> Unit)?,
    onRetry: () -> Unit,
    onOpenHistory: (() -> Unit)? = null,
    onTrackClick: ((CatalogRowItem) -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (uiState.mineSection != MineSection.PlaylistDetail) {
            if (onOpenHistory != null) {
                CatalogRow(
                    item = CatalogRowItem(
                        id = -1L,
                        title = "播放历史",
                        countLabel = "本地记录 ›",
                    ),
                    onClick = onOpenHistory,
                )
                HorizontalDivider()
            }
            val primarySections = listOf(MineSection.Playlists, MineSection.Liked)
            val selectedIndex = primarySections.indexOf(uiState.mineSection).coerceAtLeast(0)
            TabRow(selectedTabIndex = selectedIndex) {
                primarySections.forEach { section ->
                    Tab(
                        selected = uiState.mineSection == section,
                        onClick = { onSelectMineSection(section) },
                        text = { Text(text = section.title) },
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            when (uiState.mineSection) {
                MineSection.Playlists -> CatalogListPane(
                    state = uiState.playlistsState,
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh,
                    onRetry = onRetry,
                    onItemClick = onPlaylistClick,
                )

                MineSection.Liked -> CatalogListPane(
                    state = uiState.likedState,
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh,
                    onRetry = onRetry,
                    onItemClick = null,
                    onRowClick = onTrackClick,
                )

                MineSection.PlaylistDetail -> CatalogListPane(
                    state = uiState.playlistDetailState,
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh,
                    onRetry = onRetry,
                    onItemClick = null,
                    onRowClick = onTrackClick,
                )
            }
        }
    }
}

@Composable
private fun CatalogHeader(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    onRefresh: (() -> Unit)?,
    actions: @Composable () -> Unit,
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onRefresh != null) {
                    TextButton(onClick = onRefresh) {
                        Text(text = "刷新")
                    }
                }
                actions()
            }
            HorizontalDivider()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogListPane(
    state: CatalogListUiState<CatalogRowItem>,
    isRefreshing: Boolean,
    onRefresh: (() -> Unit)?,
    onRetry: () -> Unit,
    onItemClick: ((Long) -> Unit)?,
    modifier: Modifier = Modifier,
    onRowClick: ((CatalogRowItem) -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        when (state) {
            is CatalogListUiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "正在加载…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is CatalogListUiState.Empty -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            is CatalogListUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onRetry) {
                            Text(text = "重试")
                        }
                    }
                }
            }

            is CatalogListUiState.Content -> {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(
                        items = state.items,
                        key = { index, item ->
                            item.itemKey.ifEmpty { catalogRowKey(state.scope, index, item.id) }
                        },
                    ) { _, item ->
                        CatalogRow(
                            item = item,
                            onClick = onRowClick?.let { click -> { click(item) } }
                                ?: onItemClick?.let { click -> { click(item.id) } },
                        )
                        HorizontalDivider()
                    }
                    item(key = "footer:${state.scope.accountKey}:${state.scope.generation}") {
                        if (footer != null) footer() else CatalogListFooter(footerState = state.footerState)
                    }
                }
            }
        }
    }

    if (onRefresh != null) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = modifier.fillMaxSize(),
        ) {
            content()
        }
    } else {
        Box(modifier = modifier.fillMaxSize()) {
            content()
        }
    }
}

@Composable
private fun CatalogRow(
    item: CatalogRowItem,
    onClick: (() -> Unit)?,
) {
    val rowModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = item.countLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CatalogListFooter(footerState: ListFooterState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (footerState == ListFooterState.LoadingMore) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = footerState.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
