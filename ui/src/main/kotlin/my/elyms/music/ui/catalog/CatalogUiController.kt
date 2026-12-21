package my.elyms.music.ui.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CatalogPort
import my.elyms.music.domain.Playlist

/**
 * Pure Kotlin presentation controller for the three-tab catalog shell.
 * Strictly enforces [AccountScope] generation isolation: scope changes immediately discard
 * previous generation data, and stale snapshots from an outdated scope are rejected.
 */
class CatalogUiController(
    private val catalogPort: CatalogPort,
    initialScope: AccountScope,
) {
    private val _state = MutableStateFlow(CatalogShellUiState(activeScope = initialScope))
    val state: StateFlow<CatalogShellUiState> = _state.asStateFlow()

    private val cachedPlaylistsById = mutableMapOf<Long, Playlist>()

    fun onScopeChanged(newScope: AccountScope) {
        if (_state.value.activeScope == newScope) return
        cachedPlaylistsById.clear()
        _state.value = CatalogShellUiState(
            activeScope = newScope,
            selectedTab = _state.value.selectedTab,
            selectedPlaylist = null,
            playlistsState = CatalogListUiState.Loading(newScope),
            likedState = CatalogListUiState.Loading(newScope),
            playlistDetailState = CatalogListUiState.Empty(
                scope = newScope,
                message = "请先在「歌单」中选择一个歌单",
            ),
            isRefreshing = false,
        )
    }

    fun selectTab(tab: CatalogTab) {
        _state.update { it.copy(selectedTab = tab) }
    }

    fun findPlaylist(playlistId: Long): Playlist? = cachedPlaylistsById[playlistId]

    suspend fun loadPlaylists(
        footerState: ListFooterState = ListFooterState.AllLoaded,
    ) {
        val targetScope = _state.value.activeScope
        _state.update {
            if (it.activeScope != targetScope) it
            else it.copy(playlistsState = CatalogListUiState.Loading(targetScope))
        }
        try {
            val library = catalogPort.playlists(targetScope)
            if (_state.value.activeScope != targetScope || library.scope != targetScope) {
                return
            }
            cachedPlaylistsById.clear()
            library.items.forEach { cachedPlaylistsById[it.id] = it }
            val mapped = mapPlaylistLibraryState(
                expectedScope = targetScope,
                library = library,
                footerState = footerState,
            )
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(playlistsState = mapped)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (_state.value.activeScope != targetScope) return
            val message = t.message?.takeIf { it.isNotBlank() } ?: "歌单加载失败，请重试"
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(playlistsState = CatalogListUiState.Error(targetScope, message))
            }
        }
    }

    suspend fun loadLiked(
        footerState: ListFooterState = ListFooterState.AllLoaded,
    ) {
        val targetScope = _state.value.activeScope
        _state.update {
            if (it.activeScope != targetScope) it
            else it.copy(likedState = CatalogListUiState.Loading(targetScope))
        }
        try {
            val library = catalogPort.liked(targetScope)
            if (_state.value.activeScope != targetScope || library.scope != targetScope) {
                return
            }
            val mapped = mapTrackLibraryState(
                expectedScope = targetScope,
                library = library,
                emptyMessage = "「我喜欢」暂无曲目",
                footerState = footerState,
            )
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(likedState = mapped)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (_state.value.activeScope != targetScope) return
            val message = t.message?.takeIf { it.isNotBlank() } ?: "我喜欢列表加载失败，请重试"
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(likedState = CatalogListUiState.Error(targetScope, message))
            }
        }
    }

    suspend fun openPlaylistDetail(
        playlist: Playlist,
        footerState: ListFooterState = ListFooterState.AllLoaded,
    ) {
        val targetScope = _state.value.activeScope
        _state.update {
            if (it.activeScope != targetScope) it
            else it.copy(
                selectedTab = CatalogTab.PlaylistDetail,
                selectedPlaylist = playlist,
                playlistDetailState = CatalogListUiState.Loading(targetScope),
            )
        }
        loadSelectedPlaylistTracks(targetScope, playlist.id, footerState)
    }

    suspend fun retryCurrentTab(
        footerState: ListFooterState = ListFooterState.AllLoaded,
    ) {
        val snapshot = _state.value
        when (snapshot.selectedTab) {
            CatalogTab.Playlists -> loadPlaylists(footerState)
            CatalogTab.Liked -> loadLiked(footerState)
            CatalogTab.PlaylistDetail -> {
                val selected = snapshot.selectedPlaylist ?: return
                loadSelectedPlaylistTracks(snapshot.activeScope, selected.id, footerState)
            }
        }
    }

    private suspend fun loadSelectedPlaylistTracks(
        targetScope: AccountScope,
        playlistId: Long,
        footerState: ListFooterState,
    ) {
        _state.update {
            if (it.activeScope != targetScope) it
            else it.copy(playlistDetailState = CatalogListUiState.Loading(targetScope))
        }
        try {
            val library = catalogPort.tracks(targetScope, playlistId)
            if (_state.value.activeScope != targetScope || library.scope != targetScope) {
                return
            }
            val mapped = mapTrackLibraryState(
                expectedScope = targetScope,
                library = library,
                emptyMessage = "该歌单暂无曲目",
                footerState = footerState,
            )
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(playlistDetailState = mapped)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (_state.value.activeScope != targetScope) return
            val message = t.message?.takeIf { it.isNotBlank() } ?: "歌单曲目加载失败，请重试"
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(playlistDetailState = CatalogListUiState.Error(targetScope, message))
            }
        }
    }
}
