package my.elyms.music

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import my.elyms.music.domain.*
import my.elyms.music.ui.catalog.CollectionPane
import my.elyms.music.ui.catalog.RecommendationPane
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
    var playlist by remember(browse, scope) { mutableStateOf<CatalogItem?>(null) }
    val selected = playlist
    BackHandler(enabled = selected != null) { playlist = null }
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
        val more: (() -> Unit)? = next?.let { cursor -> { offset = cursor } }
        val reload: () -> Unit = {
            offset = 0
            retry++
        }
        if (selected != null) {
            val content = state as? CatalogListUiState.Content<CatalogRowItem>
            CollectionPane("返回推荐", selected.title, "歌单", state, { playlist = null },
                reload, select, more, content?.footerState == ListFooterState.LoadingMore)
        } else {
            val first = (state as? CatalogListUiState.Content<CatalogRowItem>)?.items?.firstOrNull()
            key(first) {
                var refresh by remember { mutableIntStateOf(0) }
                val songs by produceState<CatalogListUiState<CatalogRowItem>>(
                    CatalogListUiState.Loading(scope), first, refresh
                ) {
                    if (first == null) return@produceState
                    value = CatalogListUiState.Loading(scope)
                    value = try {
                        val tracks = browse.songs(first.playlistItem()).items.map {
                            CatalogRowItem(it.id, it.title, first.title)
                        }
                        if (tracks.isEmpty()) CatalogListUiState.Empty(scope, "该歌单暂无曲目")
                        else CatalogListUiState.Content(scope, System.currentTimeMillis(), tracks)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        CatalogListUiState.Error(scope, "曲目加载失败，请重试")
                    }
                }
                RecommendationPane(state, songs, { playlist = it.playlistItem() }, select,
                    reload, { refresh++ }, more)
            }
        }
    }
}

private fun CatalogRowItem.playlistItem() = CatalogItem(Category.PLAYLIST, id.toString(), title)
