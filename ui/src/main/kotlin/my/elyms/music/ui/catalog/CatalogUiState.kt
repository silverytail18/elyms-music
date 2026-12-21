package my.elyms.music.ui.catalog

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Library
import my.elyms.music.domain.Playlist
import my.elyms.music.domain.Track

enum class CatalogTab(val title: String) {
    Playlists("歌单"),
    Liked("我喜欢"),
    PlaylistDetail("歌单详情"),
}

/**
 * Footer presentation state for catalog lists.
 * Pagination cursors remain internal to :data; UI only renders snapshot + footer state.
 */
enum class ListFooterState(val label: String) {
    AllLoaded("已加载全部"),
    LoadingMore("加载中…"),
}

data class CatalogRowItem(
    val id: Long,
    val title: String,
    val countLabel: String,
)

sealed interface CatalogListUiState<out T> {
    val scope: AccountScope

    data class Loading(
        override val scope: AccountScope,
    ) : CatalogListUiState<Nothing>

    data class Empty(
        override val scope: AccountScope,
        val message: String,
    ) : CatalogListUiState<Nothing>

    data class Error(
        override val scope: AccountScope,
        val message: String,
    ) : CatalogListUiState<Nothing>

    data class Content<T>(
        override val scope: AccountScope,
        val capturedAtMs: Long,
        val items: List<T>,
        val footerState: ListFooterState = ListFooterState.AllLoaded,
    ) : CatalogListUiState<T>
}

data class CatalogShellUiState(
    val activeScope: AccountScope,
    val selectedTab: CatalogTab = CatalogTab.Playlists,
    val selectedPlaylist: Playlist? = null,
    val playlistsState: CatalogListUiState<CatalogRowItem> = CatalogListUiState.Loading(activeScope),
    val likedState: CatalogListUiState<CatalogRowItem> = CatalogListUiState.Loading(activeScope),
    val playlistDetailState: CatalogListUiState<CatalogRowItem> = CatalogListUiState.Empty(
        scope = activeScope,
        message = "请先在「歌单」中选择一个歌单",
    ),
    val isRefreshing: Boolean = false,
)

/**
 * Pure mapper for [Library]<[Playlist]> enforcing [expectedScope] isolation.
 * Snapshots from any other [AccountScope] are discarded so generations never mix.
 */
fun mapPlaylistLibraryState(
    expectedScope: AccountScope,
    library: Library<Playlist>?,
    isLoading: Boolean = false,
    errorMessage: String? = null,
    footerState: ListFooterState = ListFooterState.AllLoaded,
): CatalogListUiState<CatalogRowItem> {
    if (isLoading) return CatalogListUiState.Loading(expectedScope)
    if (!errorMessage.isNullOrBlank()) {
        return CatalogListUiState.Error(expectedScope, errorMessage)
    }
    if (library == null || library.scope != expectedScope) {
        return CatalogListUiState.Empty(expectedScope, "暂无歌单")
    }
    if (library.items.isEmpty()) {
        return CatalogListUiState.Empty(expectedScope, "暂无歌单")
    }
    return CatalogListUiState.Content(
        scope = library.scope,
        capturedAtMs = library.capturedAtMs,
        items = library.items.map { playlist ->
            CatalogRowItem(
                id = playlist.id,
                title = playlist.title,
                countLabel = "${playlist.count} 首",
            )
        },
        footerState = footerState,
    )
}

/**
 * Pure mapper for [Library]<[Track]> enforcing [expectedScope] isolation.
 * Snapshots from any other [AccountScope] are discarded so generations never mix.
 */
fun mapTrackLibraryState(
    expectedScope: AccountScope,
    library: Library<Track>?,
    emptyMessage: String = "暂无曲目",
    isLoading: Boolean = false,
    errorMessage: String? = null,
    footerState: ListFooterState = ListFooterState.AllLoaded,
): CatalogListUiState<CatalogRowItem> {
    if (isLoading) return CatalogListUiState.Loading(expectedScope)
    if (!errorMessage.isNullOrBlank()) {
        return CatalogListUiState.Error(expectedScope, errorMessage)
    }
    if (library == null || library.scope != expectedScope) {
        return CatalogListUiState.Empty(expectedScope, emptyMessage)
    }
    if (library.items.isEmpty()) {
        return CatalogListUiState.Empty(expectedScope, emptyMessage)
    }
    return CatalogListUiState.Content(
        scope = library.scope,
        capturedAtMs = library.capturedAtMs,
        items = library.items.mapIndexed { index, track ->
            CatalogRowItem(
                id = track.id,
                title = track.title,
                countLabel = "第 ${index + 1} 首",
            )
        },
        footerState = footerState,
    )
}
