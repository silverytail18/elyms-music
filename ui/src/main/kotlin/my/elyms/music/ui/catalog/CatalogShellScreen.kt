package my.elyms.music.ui.catalog

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CatalogPort
import my.elyms.music.domain.HistoryPort
import my.elyms.music.domain.PlaybackQueue
import my.elyms.music.domain.PlayerPort
import my.elyms.music.ui.history.HistoryReplayCommand
import my.elyms.music.ui.history.HistoryScreen
import my.elyms.music.ui.history.QueuePlayerHistoryReplayCommand
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*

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
    onOpenSettings: (() -> Unit)? = null,
    settingsOpen: Boolean = false,
    settingsContent: @Composable () -> Unit = {},
    player: @Composable () -> Unit = {},
    secondaryBackHandler: @Composable (onBack: () -> Unit) -> Unit = {},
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

        var refreshing by remember { mutableStateOf(false) }
        val loads = remember { Mutex() }
        LaunchedEffect(scope, catalogPort) {
            loads.withLock {
                controller.loadPlaylists()
                controller.loadLiked()
            }
        }

        if (!settingsOpen && uiState.selectedTab == AppTab.Mine) {
            when {
                isHistoryOpen && historyPort != null -> secondaryBackHandler { isHistoryOpen = false }
                uiState.mineSection == MineSection.PlaylistDetail -> secondaryBackHandler { controller.closePlaylistDetail() }
            }
        }
        val renderedScope = uiState.activeScope
        CatalogShellContent(
            uiState = uiState.copy(isRefreshing = uiState.isRefreshing || refreshing),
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
            onRefresh = {
                if (!refreshing) {
                    refreshing = true
                    coroutineScope.launch {
                        try {
                            // 动画时长随系统缩放，真实请求未结束时不提前撤掉加载态。
                            val minimum = launch { Animatable(0f).animateTo(1f, tween(680, easing = ElymsMotion.standardFluid)) }
                            if (onRefreshRequested != null) {
                                onRefreshRequested(uiState.selectedTab, renderedScope)
                            } else if (uiState.mineSection == MineSection.PlaylistDetail) {
                                controller.retryCurrentTab()
                            } else {
                                loads.withLock {
                                    controller.loadPlaylists()
                                    controller.loadLiked()
                                }
                            }
                            minimum.join()
                        } finally {
                            refreshing = false
                        }
                    }
                }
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
            player = player,
            onOpenSettings = onOpenSettings,
            settingsOpen = settingsOpen,
            settingsContent = settingsContent,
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
    onOpenSettings: (() -> Unit)? = null,
    settingsOpen: Boolean = false,
    settingsContent: @Composable () -> Unit = {},
    player: @Composable () -> Unit = {},
) {
    key(uiState.activeScope) {
        val mine = uiState.selectedTab == AppTab.Mine
        val page = when {
            settingsOpen -> SubPage.Settings
            mine && isHistoryOpen && historyContent != null -> SubPage.History
            mine && uiState.mineSection == MineSection.PlaylistDetail -> SubPage.Playlist
            else -> null
        }
        // closePlaylistDetail 同步清空选择。返回动画只读上一帧，不向控制器回写快照。
        var outgoing by remember { mutableStateOf(page) }
        var detail by remember { mutableStateOf(uiState) }
        SideEffect {
            if (page != null) outgoing = page
            if (page == SubPage.Playlist) detail = uiState
        }
        Box(modifier.fillMaxSize()) {
            ShellLayers(page != null, uiState.selectedTab, onSelectTab, player,
                primary = {
                    PeerPages(uiState.selectedTab, Modifier.fillMaxSize()) { tab ->
                        Column(Modifier.fillMaxSize()) {
                            PageHeader(tab, uiState.isRefreshing, onRefresh, onOpenSettings, headerActions)
                            when (tab) {
                                AppTab.Recommend -> if (recommendations != null) recommendations()
                                    else Placeholder("推荐页占位，后续版本接入")
                                AppTab.Search -> if (search != null) search()
                                    else Placeholder("搜索页占位，后续版本接入")
                                AppTab.Mine -> MineCatalogPane(uiState, onSelectMineSection,
                                    onPlaylistClick, onRefresh, onRetry, onOpenHistory, onTrackClick)
                            }
                        }
                    }
                },
                secondary = {
                    when (page ?: outgoing) {
                        SubPage.Settings -> settingsContent()
                        SubPage.History -> Column {
                            SecondaryHeader("播放历史", onBack = { onCloseHistory?.invoke() })
                            historyContent?.invoke()
                        }
                        SubPage.Playlist -> Column {
                            val snapshot = if (page == SubPage.Playlist) uiState else detail
                            val playlist = snapshot.selectedPlaylist
                            SecondaryHeader(playlist?.title ?: MineSection.PlaylistDetail.title,
                                playlist?.let { "${it.count} 首曲目" }, onBackFromDetail)
                            CatalogListPane(snapshot.playlistDetailState, snapshot.isRefreshing, onRefresh,
                                onRetry, null, onRowClick = onTrackClick, secondary = true)
                        }
                        null -> Unit
                    }
                },
            )
        }
    }
}

private enum class SubPage { History, Playlist, Settings }

@Composable
private fun Placeholder(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, style = LocalElymsTypography.current.bodySmall)
    }
}

@Composable
private fun PageHeader(
    tab: AppTab,
    refreshing: Boolean,
    onRefresh: (() -> Unit)?,
    onOpenSettings: (() -> Unit)?,
    actions: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.page)
            .padding(top = ElymsSpacing.headerTop, bottom = ElymsSpacing.headerBottom),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tab.title, Modifier.weight(1f), style = LocalElymsTypography.current.displayPage)
        if (tab == AppTab.Mine) {
            actions()
            if (onRefresh != null) {
                val angle = remember { Animatable(0f) }
                LaunchedEffect(refreshing) {
                    if (refreshing) {
                        angle.snapTo(0f)
                        angle.animateTo(360f, tween(540, easing = ElymsMotion.standardFluid))
                    }
                }
                RoundAction("刷新", Glyph.Refresh, onRefresh, Modifier.graphicsLayer { rotationZ = angle.value })
            }
            if (onOpenSettings != null) RoundAction("设置与关于", Glyph.Settings, onOpenSettings)
        }
    }
}

@Composable
private fun RoundAction(label: String, glyph: Glyph, onClick: () -> Unit, iconModifier: Modifier = Modifier) {
    FolioSurface(Modifier.size(38.dp), ElymsRadius.pill) {
        Box(Modifier.fillMaxSize().semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center) {
            FolioIcon(glyph, ElymsIcons.control, modifier = iconModifier)
        }
    }
}

@Composable
private fun SecondaryHeader(title: String, subtitle: String? = null, onBack: () -> Unit) {
    val type = LocalElymsTypography.current
    val colors = LocalElymsColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.barInset).drawBehind {
        val line = ElymsSpacing.hairline.toPx()
        drawRect(colors.hairlineBar, androidx.compose.ui.geometry.Offset(0f, size.height - line),
            androidx.compose.ui.geometry.Size(size.width, line))
    }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(60.dp).height(36.dp).clickable(onClick = onBack),
            verticalAlignment = Alignment.CenterVertically) {
            FolioIcon(Glyph.Back)
            Text("我的", style = type.rowTitle)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = type.subTopTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = type.metaCaption, color = colors.inkSecondary)
        }
        Spacer(Modifier.width(60.dp))
    }
}

@Composable
private fun MineCatalogPane(
    uiState: CatalogShellUiState,
    onSelectMineSection: (MineSection) -> Unit,
    onPlaylistClick: (Long) -> Unit,
    onRefresh: (() -> Unit)?,
    onRetry: () -> Unit,
    onOpenHistory: (() -> Unit)?,
    onTrackClick: ((CatalogRowItem) -> Unit)?,
) {
    val colors = LocalElymsColors.current
    val sections = listOf(MineSection.Playlists, MineSection.Liked)
    val selected = sections.indexOf(uiState.mineSection).coerceAtLeast(0)
    Column(Modifier.fillMaxSize()) {
        if (onOpenHistory != null) {
            FolioSurface(Modifier.padding(horizontal = ElymsSpacing.page)) {
                CatalogRow(CatalogRowItem(-1L, "播放历史", "本地记录"), onOpenHistory, archive = true)
            }
            Spacer(Modifier.height(ElymsSpacing.historyToSelector))
        }
        SlidingPill(sections.map { it.title }, selected, { onSelectMineSection(sections[it]) },
            Modifier.padding(horizontal = ElymsSpacing.page).fillMaxWidth().height(38.dp)
                .background(colors.surfaceRecessed, CircleShape))
        Spacer(Modifier.height(ElymsSpacing.selectorToList))
        PeerPages(sections[selected], Modifier.weight(1f)) { section ->
            val playlists = section == MineSection.Playlists
            CatalogListPane(
                state = if (playlists) uiState.playlistsState else uiState.likedState,
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                onRetry = onRetry,
                onItemClick = if (playlists) onPlaylistClick else null,
                onRowClick = if (playlists) null else onTrackClick,
            )
        }
    }
}
