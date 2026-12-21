package my.elyms.music.ui.catalog

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Library
import my.elyms.music.domain.Playlist
import my.elyms.music.domain.Track

/**
 * Top-level bottom navigation tabs per DECISION.md: 推荐 / 搜索 / 我的.
 */
enum class AppTab(val title: String) {
    Recommend("推荐"),
    Search("搜索"),
    Mine("我的"),
}

/**
 * Private library sub-sections hosted under [AppTab.Mine].
 */
enum class MineSection(val title: String) {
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

/**
 * Builds a per-occurrence unique list key scoped by account, generation, position, and item ID
 * so duplicate tracks (e.g. [3, 4, 3]) preserve original order without LazyColumn key collisions.
 */
fun catalogRowKey(scope: AccountScope, index: Int, id: Long): String =
    "${scope.accountKey}:${scope.generation}:$index:$id"

data class CatalogRowItem(
    val id: Long,
    val title: String,
    val countLabel: String,
    val itemKey: String = "",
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
    val selectedTab: AppTab = AppTab.Mine,
    val mineSection: MineSection = MineSection.Playlists,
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
 * Synchronously shields the rendered UI state on the first frame of a scope/generation switch
 * so stale titles, rows, or refresh parameters from a previous [AccountScope] are never rendered.
 */
fun resolveScopedCatalogUiState(
    expectedScope: AccountScope,
    state: CatalogShellUiState,
): CatalogShellUiState {
    val allMatch = state.activeScope == expectedScope &&
        state.playlistsState.scope == expectedScope &&
        state.likedState.scope == expectedScope &&
        state.playlistDetailState.scope == expectedScope
    if (allMatch) return state
    return CatalogShellUiState(
        activeScope = expectedScope,
        selectedTab = state.selectedTab,
        mineSection = if (state.mineSection == MineSection.PlaylistDetail) {
            MineSection.Playlists
        } else {
            state.mineSection
        },
        selectedPlaylist = null,
        playlistsState = CatalogListUiState.Loading(expectedScope),
        likedState = CatalogListUiState.Loading(expectedScope),
        playlistDetailState = CatalogListUiState.Empty(
            scope = expectedScope,
            message = "请先在「歌单」中选择一个歌单",
        ),
        isRefreshing = false,
    )
}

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
        items = library.items.mapIndexed { index, playlist ->
            CatalogRowItem(
                id = playlist.id,
                title = playlist.title,
                countLabel = "${playlist.count} 首",
                itemKey = catalogRowKey(library.scope, index, playlist.id),
            )
        },
        footerState = footerState,
    )
}

/**
 * Pure mapper for [Library]<[Track]> enforcing [expectedScope] isolation.
 * Preserves original track order and duplicate entries, assigning a unique per-occurrence key.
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
                itemKey = catalogRowKey(library.scope, index, track.id),
            )
        },
        footerState = footerState,
    )
}
