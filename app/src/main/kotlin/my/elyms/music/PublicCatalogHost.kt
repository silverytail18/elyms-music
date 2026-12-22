package my.elyms.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import my.elyms.music.domain.*
import my.elyms.music.ui.catalog.CatalogListPane
import my.elyms.music.ui.catalog.CatalogListUiState
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.ListFooterState

/** 复用目录现成的列表与三态，仅在推荐槽内切换公开歌单和曲目。 */
@Composable
internal fun PublicCatalogHost(
    browse: BrowsePort,
    scope: AccountScope,
    select: ((CatalogRowItem) -> Unit)?
) {
    var playlist by remember { mutableStateOf<CatalogItem?>(null) }
    val selected = playlist
    BackHandler(enabled = selected != null) { playlist = null }
    Column {
        if (selected != null) TextButton(onClick = { playlist = null }) { Text("返回推荐") }
        key(browse, scope, selected) {
            var offset by remember { mutableIntStateOf(0) }
            var retry by remember { mutableIntStateOf(0) }
            var next by remember { mutableStateOf<Int?>(null) }
            var state by remember {
                mutableStateOf<CatalogListUiState<CatalogRowItem>>(CatalogListUiState.Loading(scope))
            }
            LaunchedEffect(offset, retry) {
                val previous = (state as? CatalogListUiState.Content<CatalogRowItem>)?.items.orEmpty()
                state = if (previous.isEmpty()) CatalogListUiState.Loading(scope)
                    else CatalogListUiState.Content(scope, System.currentTimeMillis(), previous,
                        ListFooterState.LoadingMore)
                next = null
                try {
                    val page = if (selected == null) {
                        val result = browse.recommendations(offset)
                        BrowsePage(Snapshot(result.items.map {
                            check(it.category == Category.PLAYLIST)
                            CatalogRowItem(it.key.toLong(), it.title, "歌单")
                        }), result.next)
                    } else {
                        val result = browse.songs(selected, offset)
                        BrowsePage(Snapshot(result.items.map {
                            CatalogRowItem(it.id, it.title, "播放")
                        }), result.next)
                    }
                    next = page.next
                    val rows = previous + page.items
                    state = if (rows.isEmpty()) CatalogListUiState.Empty(scope, "暂无内容")
                        else CatalogListUiState.Content(scope, System.currentTimeMillis(), rows,
                            ListFooterState.AllLoaded)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    state = CatalogListUiState.Error(scope, "加载失败，请重试")
                }
            }
            CatalogListPane(
                state = state,
                isRefreshing = false,
                onRefresh = null,
                onRetry = { offset = 0; retry++ },
                onItemClick = null,
                onRowClick = if (selected != null) select else { row ->
                    playlist = CatalogItem(Category.PLAYLIST, row.id.toString(), row.title)
                },
                footer = next?.let { cursor ->
                    { TextButton(onClick = { offset = cursor }) { Text("加载更多") } }
                }
            )
        }
    }
}
