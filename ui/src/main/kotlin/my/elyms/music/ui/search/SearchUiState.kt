package my.elyms.music.ui.search

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CatalogItem
import my.elyms.music.domain.Category
import my.elyms.music.domain.Track
import my.elyms.music.ui.catalog.CatalogListUiState
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.ListFooterState

/**
 * 搜索页四类标签，与 [Category] 一一对应：单曲 / 歌手 / 专辑 / 歌单。
 */
enum class SearchTab(val category: Category, val title: String) {
    Song(Category.SONG, "单曲"),
    Singer(Category.SINGER, "歌手"),
    Album(Category.ALBUM, "专辑"),
    Playlist(Category.PLAYLIST, "歌单");

    companion object {
        fun fromCategory(category: Category): SearchTab = when (category) {
            Category.SONG -> Song
            Category.SINGER -> Singer
            Category.ALBUM -> Album
            Category.PLAYLIST -> Playlist
        }
    }
}

/**
 * 歌手 / 专辑 / 歌单二级曲目明细态。
 */
data class SearchCollectionDetailUiState(
    val collection: CatalogItem,
    val listState: CatalogListUiState<CatalogRowItem>,
    val nextOffset: Int? = null,
    val total: Int? = null,
    val isLoadingMore: Boolean = false,
    val loadMoreErrorMessage: String? = null,
) {
    val canLoadMore: Boolean
        get() = nextOffset != null && !isLoadingMore && listState is CatalogListUiState.Content
}

/**
 * 搜索页整体状态：输入态、四类标签、分页结果态与二级曲目明细态。
 */
data class SearchUiState(
    val activeScope: AccountScope,
    val query: String = "",
    val submittedQuery: String = "",
    val selectedCategory: Category = Category.SONG,
    val listState: CatalogListUiState<CatalogRowItem> = CatalogListUiState.Empty(
        scope = activeScope,
        message = DEFAULT_IDLE_MESSAGE,
    ),
    val nextPage: Int? = null,
    val total: Int? = null,
    val isLoadingMore: Boolean = false,
    val loadMoreErrorMessage: String? = null,
    val detail: SearchCollectionDetailUiState? = null,
) {
    val selectedTab: SearchTab
        get() = SearchTab.fromCategory(selectedCategory)

    val canLoadMore: Boolean
        get() = nextPage != null && !isLoadingMore && listState is CatalogListUiState.Content

    val isInDetail: Boolean
        get() = detail != null

    companion object {
        const val DEFAULT_IDLE_MESSAGE = "输入关键词开始搜索"
    }
}

/**
 * 同步隔离不同 [AccountScope] 代次的搜索状态，确保切号/换代首帧不渲染旧代数据。
 */
fun resolveScopedSearchUiState(
    expectedScope: AccountScope,
    state: SearchUiState,
): SearchUiState {
    val detailMatches = state.detail == null || state.detail.listState.scope == expectedScope
    if (state.activeScope == expectedScope &&
        state.listState.scope == expectedScope &&
        detailMatches
    ) {
        return state
    }
    return SearchUiState(activeScope = expectedScope)
}

/**
 * 为搜索结果行生成带代次、分类、位置与原始键的稳定唯一 key，避免重复条目在 LazyColumn 冲突。
 */
fun searchRowKey(
    scope: AccountScope,
    category: Category,
    index: Int,
    rawKey: String,
): String = "search:${scope.accountKey}:${scope.generation}:${category.name}:$index:$rawKey"

/**
 * 为二级曲目明细行生成带代次、集合键、位置与歌曲 ID 的稳定唯一 key。
 */
fun searchDetailRowKey(
    scope: AccountScope,
    collection: CatalogItem,
    index: Int,
    trackId: Long,
): String = "search-detail:${scope.accountKey}:${scope.generation}:${collection.category.name}:${collection.key}:$index:$trackId"

/**
 * 将搜索结果 [CatalogItem] 映射为 [CatalogListPane] 可复用的 [CatalogRowItem]。
 * 单曲与歌单保留数值 ID（供同代起播或识别），歌手/专辑保留非数值原始键于 [CatalogRowItem.itemKey] 映射表。
 */
fun mapSearchItemToRow(
    scope: AccountScope,
    index: Int,
    item: CatalogItem,
): CatalogRowItem {
    val numericId = when (item.category) {
        Category.SONG, Category.PLAYLIST -> item.key.toLongOrNull() ?: 0L
        Category.SINGER, Category.ALBUM -> 0L
    }
    val label = when (item.category) {
        Category.SONG -> "播放"
        Category.SINGER -> "歌手 ›"
        Category.ALBUM -> "专辑 ›"
        Category.PLAYLIST -> "歌单 ›"
    }
    return CatalogRowItem(
        id = numericId,
        title = item.title,
        countLabel = label,
        itemKey = searchRowKey(scope, item.category, index, item.key),
    )
}

/**
 * 将二级曲目列表映射为 [CatalogListUiState]。
 */
fun mapSearchDetailTracks(
    scope: AccountScope,
    collection: CatalogItem,
    tracks: List<Track>,
    capturedAtMs: Long,
    footerState: ListFooterState = ListFooterState.AllLoaded,
): CatalogListUiState<CatalogRowItem> {
    if (tracks.isEmpty()) {
        return CatalogListUiState.Empty(
            scope = scope,
            message = emptyDetailMessage(collection.category),
        )
    }
    val rows = tracks.mapIndexed { index, track ->
        CatalogRowItem(
            id = track.id,
            title = track.title,
            countLabel = "第 ${index + 1} 首",
            itemKey = searchDetailRowKey(scope, collection, index, track.id),
        )
    }
    return CatalogListUiState.Content(
        scope = scope,
        capturedAtMs = capturedAtMs,
        items = rows,
        footerState = footerState,
    )
}

fun emptySearchMessage(category: Category): String = when (category) {
    Category.SONG -> "未找到相关单曲"
    Category.SINGER -> "未找到相关歌手"
    Category.ALBUM -> "未找到相关专辑"
    Category.PLAYLIST -> "未找到相关歌单"
}

fun emptyDetailMessage(category: Category): String = when (category) {
    Category.SINGER -> "该歌手暂无曲目"
    Category.ALBUM -> "该专辑暂无曲目"
    Category.PLAYLIST -> "该歌单暂无曲目"
    Category.SONG -> "暂无曲目"
}

fun collectionCategoryLabel(category: Category): String = when (category) {
    Category.SINGER -> "歌手"
    Category.ALBUM -> "专辑"
    Category.PLAYLIST -> "歌单"
    Category.SONG -> "单曲"
}
