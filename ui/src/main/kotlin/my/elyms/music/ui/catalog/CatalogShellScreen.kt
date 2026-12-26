package my.elyms.music.ui.catalog

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import my.elyms.music.ui.theme.astral.Chibi03LikedHeaderCard
import my.elyms.music.ui.theme.astral.FavoritePetalBurstOverlay
import my.elyms.music.ui.theme.astral.LikedPetalFallOverlay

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
    playerExpanded: Boolean = false,
    queueOpen: Boolean = false,
    playerOverlay: @Composable () -> Unit = {},
    queueOverlay: @Composable () -> Unit = {},
    requestedTab: AppTab? = null,
    requestedTabToken: Int = 0,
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
        LaunchedEffect(requestedTab, requestedTabToken) {
            if (requestedTab != null && requestedTabToken > 0) {
                if (requestedTab != AppTab.Mine) {
                    isHistoryOpen = false
                }
                controller.selectTab(requestedTab)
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
            playerExpanded = playerExpanded,
            queueOpen = queueOpen,
            playerOverlay = playerOverlay,
            queueOverlay = queueOverlay,
            onOpenSettings = onOpenSettings,
            settingsOpen = settingsOpen,
            settingsContent = settingsContent,
            isHistoryOpen = isHistoryOpen && historyPort != null,
            historyHasHeader = true,
            onOpenHistory = historyPort?.let { { isHistoryOpen = true } },
            onCloseHistory = { isHistoryOpen = false },
            historyContent = historyPort?.let { port ->
                {
                    HistoryScreen(
                        scope = renderedScope,
                        historyPort = port,
                        replayCommand = replayCommand,
                        onBack = { isHistoryOpen = false },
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
    historyHasHeader: Boolean = false,
    player: @Composable () -> Unit = {},
    playerExpanded: Boolean = false,
    queueOpen: Boolean = false,
    playerOverlay: @Composable () -> Unit = {},
    queueOverlay: @Composable () -> Unit = {},
    requestedTab: AppTab? = null,
    requestedTabToken: Int = 0,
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
            ShellLayers(
                pushed = page != null,
                tab = uiState.selectedTab,
                onSelectTab = onSelectTab,
                player = player,
                primary = {
                    PeerPages(uiState.selectedTab, Modifier.fillMaxSize()) { tab ->
                        Column(Modifier.fillMaxSize()) {
                            PageHeader(tab, uiState.isRefreshing, onRefresh, onOpenSettings, headerActions) {
                                onSelectTab(AppTab.Search)
                            }
                            when (tab) {
                                AppTab.Recommend -> if (recommendations != null) recommendations()
                                    else RecommendationEmpty()
                                AppTab.Search -> if (search != null) search()
                                    else PrimaryEmpty(Glyph.Search, "搜索", "搜索内容将在后续版本接入")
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
                            if (!historyHasHeader) SecondaryHeader("播放历史", onBack = { onCloseHistory?.invoke() })
                            historyContent?.invoke()
                        }
                        SubPage.Playlist -> Column {
                            val snapshot = if (page == SubPage.Playlist) uiState else detail
                            val playlist = snapshot.selectedPlaylist
                            SecondaryHeader(playlist?.title ?: MineSection.PlaylistDetail.title,
                                onBackFromDetail, playlist?.let { "${it.count} 首曲目" })
                            CatalogListPane(snapshot.playlistDetailState, snapshot.isRefreshing, onRefresh,
                                onRetry, null, onRowClick = onTrackClick, secondary = true)
                        }
                        null -> Unit
                    }
                },
                playerExpanded = playerExpanded,
                queueOpen = queueOpen,
                playerOverlay = playerOverlay,
                queueOverlay = queueOverlay,
            )
        }
    }
}

private enum class SubPage { History, Playlist, Settings }

@Composable
private fun PageHeader(
    tab: AppTab,
    refreshing: Boolean,
    onRefresh: (() -> Unit)?,
    onOpenSettings: (() -> Unit)?,
    actions: @Composable () -> Unit,
    onSearch: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.page)
            .padding(top = ElymsSpacing.headerTop, bottom = ElymsSpacing.headerBottom),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tab.title, Modifier.weight(1f), style = LocalElymsTypography.current.displayPage)
        if (tab == AppTab.Recommend) RoundAction("快捷搜索", Glyph.Search, onSearch)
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
            .folioClick(scale = 0.96f, onClick = onClick),
            contentAlignment = Alignment.Center) {
            FolioIcon(glyph, ElymsIcons.control, modifier = iconModifier)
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
            val astral = LocalAstralPalette.current
            if (!playlists && astral != null) {
                var likedPetalToken by remember { mutableIntStateOf(0) }
                var favBurstToken by remember { mutableIntStateOf(0) }
                LaunchedEffect(Unit) {
                    likedPetalToken += 1
                }
                val likedCount = (uiState.likedState as? CatalogListUiState.Content)?.items?.size
                Box(Modifier.fillMaxSize()) {
                    // 面板内低层风吹落瓣（7 瓣，不拦截点击/滚动，播完自动移除）
                    LikedPetalFallOverlay(
                        triggerToken = likedPetalToken,
                        modifier = Modifier.matchParentSize(),
                    )
                    CatalogListPane(
                        state = uiState.likedState,
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = onRefresh,
                        onRetry = onRetry,
                        onItemClick = null,
                        onRowClick = onTrackClick,
                        header = {
                            Chibi03LikedHeaderCard(
                                trackCount = likedCount,
                                modifier = Modifier.padding(bottom = ElymsSpacing.sectionContent),
                            )
                        },
                        showFavoritePetal = true,
                        defaultFavorited = true,
                        onFavoriteLit = { favBurstToken += 1 },
                    )
                    FavoritePetalBurstOverlay(
                        triggerToken = favBurstToken,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            } else {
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
}
