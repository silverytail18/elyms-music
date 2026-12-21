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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.launch
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CatalogPort

@Composable
fun CatalogShellScreen(
    scope: AccountScope,
    catalogPort: CatalogPort,
    onRefreshRequested: (CatalogTab, AccountScope) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val controller = remember(catalogPort) {
        CatalogUiController(catalogPort = catalogPort, initialScope = scope)
    }
    val uiState by controller.state.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(scope) {
        controller.onScopeChanged(scope)
        controller.loadPlaylists()
        controller.loadLiked()
    }

    CatalogShellContent(
        uiState = uiState,
        onSelectTab = { tab -> controller.selectTab(tab) },
        onPlaylistClick = { playlistId ->
            val playlist = controller.findPlaylist(playlistId) ?: return@CatalogShellContent
            coroutineScope.launch {
                controller.openPlaylistDetail(playlist)
            }
        },
        onRefresh = {
            onRefreshRequested(uiState.selectedTab, uiState.activeScope)
        },
        onRetry = {
            coroutineScope.launch {
                controller.retryCurrentTab()
            }
        },
        modifier = modifier,
    )
}

@Composable
fun CatalogShellContent(
    uiState: CatalogShellUiState,
    onSelectTab: (CatalogTab) -> Unit,
    onPlaylistClick: (Long) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            CatalogHeader(
                title = when (uiState.selectedTab) {
                    CatalogTab.Playlists -> CatalogTab.Playlists.title
                    CatalogTab.Liked -> CatalogTab.Liked.title
                    CatalogTab.PlaylistDetail -> uiState.selectedPlaylist?.title ?: CatalogTab.PlaylistDetail.title
                },
                subtitle = when (uiState.selectedTab) {
                    CatalogTab.PlaylistDetail -> uiState.selectedPlaylist?.let { "${it.count} 首曲目" }
                    else -> null
                },
                onRefresh = onRefresh,
            )
        },
        bottomBar = {
            NavigationBar {
                CatalogTab.entries.forEach { tab ->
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
                    CatalogTab.Playlists -> CatalogListPane(
                        state = uiState.playlistsState,
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = onRefresh,
                        onRetry = onRetry,
                        onItemClick = onPlaylistClick,
                    )

                    CatalogTab.Liked -> CatalogListPane(
                        state = uiState.likedState,
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = onRefresh,
                        onRetry = onRetry,
                        onItemClick = null,
                    )

                    CatalogTab.PlaylistDetail -> CatalogListPane(
                        state = uiState.playlistDetailState,
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = onRefresh,
                        onRetry = onRetry,
                        onItemClick = null,
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogHeader(
    title: String,
    subtitle: String?,
    onRefresh: () -> Unit,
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
                TextButton(onClick = onRefresh) {
                    Text(text = "刷新")
                }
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
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onItemClick: ((Long) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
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
                    items(
                        items = state.items,
                        key = { item -> "${state.scope.accountKey}:${state.scope.generation}:${item.id}" },
                    ) { item ->
                        CatalogRow(
                            item = item,
                            onClick = onItemClick?.let { click -> { click(item.id) } },
                        )
                        HorizontalDivider()
                    }
                    item(key = "footer:${state.scope.accountKey}:${state.scope.generation}") {
                        CatalogListFooter(footerState = state.footerState)
                    }
                }
            }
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
