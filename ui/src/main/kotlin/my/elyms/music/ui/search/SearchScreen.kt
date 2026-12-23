package my.elyms.music.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.BrowsePort
import my.elyms.music.domain.Category
import my.elyms.music.ui.catalog.CatalogListPane
import my.elyms.music.ui.catalog.CatalogRowItem

/**
 * 搜索页入口：接入 [BrowsePort] 四类搜索与二级曲目明细，单曲点击通过 [onTrackClick] 走同代起播链。
 */
@Composable
fun SearchScreen(
    browsePort: BrowsePort,
    scope: AccountScope,
    onTrackClick: ((CatalogRowItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // 按 (scope, browsePort) 严格隔离控制器、状态与协程，避免切号/换代残留旧搜索结果。
    key(scope, browsePort) {
        val currentOnTrackClick by rememberUpdatedState(onTrackClick)
        val coroutineScope = rememberCoroutineScope()
        val controller = remember(scope, browsePort) {
            SearchUiController(
                browsePort = browsePort,
                initialScope = scope,
                coroutineScope = coroutineScope,
                onTrackClick = { row -> currentOnTrackClick?.invoke(row) },
            )
        }
        val rawState by controller.state.collectAsState()
        val uiState = resolveScopedSearchUiState(expectedScope = scope, state = rawState)

        DisposableEffect(controller) {
            onDispose { controller.close() }
        }

        SearchContent(
            uiState = uiState,
            onQueryChange = { controller.onQueryChange(it) },
            onClearQuery = { controller.clearQuery() },
            onSubmitSearch = { controller.submitSearch() },
            onSelectCategory = { controller.selectCategory(it) },
            onRetrySearch = { controller.retrySearch() },
            onLoadMoreSearch = { controller.loadMore() },
            onResultRowClick = { controller.onResultRowClick(it) },
            onCloseDetail = { controller.closeDetail() },
            onRetryDetail = { controller.retryDetail() },
            onLoadMoreDetail = { controller.loadMoreDetail() },
            onDetailTrackClick = { controller.onDetailTrackClick(it) },
            modifier = modifier,
        )
    }
}

@Composable
fun SearchContent(
    uiState: SearchUiState,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmitSearch: () -> Unit,
    onSelectCategory: (Category) -> Unit,
    onRetrySearch: () -> Unit,
    onLoadMoreSearch: () -> Unit,
    onResultRowClick: (CatalogRowItem) -> Unit,
    onCloseDetail: () -> Unit,
    onRetryDetail: () -> Unit,
    onLoadMoreDetail: () -> Unit,
    onDetailTrackClick: (CatalogRowItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val detail = uiState.detail
    if (detail != null) {
        SearchCollectionDetailPane(
            detail = detail,
            onClose = onCloseDetail,
            onRetry = onRetryDetail,
            onLoadMore = onLoadMoreDetail,
            onTrackClick = onDetailTrackClick,
            modifier = modifier,
        )
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = uiState.query,
                onValueChange = onQueryChange,
                placeholder = { Text("搜索单曲、歌手、专辑或歌单") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
                trailingIcon = if (uiState.query.isNotEmpty()) {
                    {
                        TextButton(onClick = onClearQuery) {
                            Text("清空")
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onSubmitSearch,
                enabled = uiState.query.isNotBlank(),
            ) {
                Text("搜索")
            }
        }

        val tabs = SearchTab.entries
        val selectedIndex = tabs.indexOf(uiState.selectedTab).coerceAtLeast(0)
        TabRow(selectedTabIndex = selectedIndex) {
            tabs.forEach { tab ->
                Tab(
                    selected = uiState.selectedCategory == tab.category,
                    onClick = { onSelectCategory(tab.category) },
                    text = { Text(text = tab.title) },
                )
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            CatalogListPane(
                state = uiState.listState,
                isRefreshing = false,
                onRefresh = null,
                onRetry = onRetrySearch,
                onItemClick = null,
                onRowClick = onResultRowClick,
                footer = {
                    SearchPaginationFooter(
                        hasMore = uiState.nextPage != null,
                        isLoadingMore = uiState.isLoadingMore,
                        errorMessage = uiState.loadMoreErrorMessage,
                        onLoadMore = onLoadMoreSearch,
                    )
                },
            )
        }
    }
}

@Composable
private fun SearchCollectionDetailPane(
    detail: SearchCollectionDetailUiState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onTrackClick: (CatalogRowItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) {
                Text("返回搜索")
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = detail.collection.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val categoryLabel = collectionCategoryLabel(detail.collection.category)
                val subtitle = detail.total?.let { "$categoryLabel · $it 首曲目" } ?: categoryLabel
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
        Box(modifier = Modifier.weight(1f)) {
            CatalogListPane(
                state = detail.listState,
                isRefreshing = false,
                onRefresh = null,
                onRetry = onRetry,
                onItemClick = null,
                onRowClick = onTrackClick,
                footer = {
                    SearchPaginationFooter(
                        hasMore = detail.nextOffset != null,
                        isLoadingMore = detail.isLoadingMore,
                        errorMessage = detail.loadMoreErrorMessage,
                        onLoadMore = onLoadMore,
                    )
                },
            )
        }
    }
}

@Composable
private fun SearchPaginationFooter(
    hasMore: Boolean,
    isLoadingMore: Boolean,
    errorMessage: String?,
    onLoadMore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp, horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            isLoadingMore -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "加载中…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            !errorMessage.isNullOrBlank() && hasMore -> {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = onLoadMore) {
                    Text("重试")
                }
            }

            hasMore -> {
                TextButton(onClick = onLoadMore) {
                    Text("加载更多")
                }
            }

            else -> {
                Text(
                    text = "已加载全部",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
