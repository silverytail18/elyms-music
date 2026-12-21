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
 * Pure Kotlin presentation controller for the catalog shell.
 *
 * Isolation guarantees:
 * - [AccountScope] changes immediately discard previous generation data and invalidate in-flight requests.
 * - Playlist detail writes bind both current selection (`selectedPlaylist.id`) and a monotonic request sequence,
 *   preventing out-of-order responses or late errors from overwriting a newer playlist selection.
 * - Exceptions are mapped to fixed safe user-facing copy and never echo raw exception messages to UI.
 */
class CatalogUiController(
    private val catalogPort: CatalogPort,
    initialScope: AccountScope,
    initialTab: AppTab = AppTab.Mine,
) {
    private val _state = MutableStateFlow(
        CatalogShellUiState(
            activeScope = initialScope,
            selectedTab = initialTab,
        ),
    )
    val state: StateFlow<CatalogShellUiState> = _state.asStateFlow()

    private val cachedPlaylistsById = mutableMapOf<Long, Playlist>()
    private var detailRequestSeq: Long = 0L
    private var activeDetailRequestSeq: Long = 0L

    fun onScopeChanged(newScope: AccountScope) {
        if (_state.value.activeScope == newScope) return
        cachedPlaylistsById.clear()
        activeDetailRequestSeq = ++detailRequestSeq
        _state.value = CatalogShellUiState(
            activeScope = newScope,
            selectedTab = _state.value.selectedTab,
            mineSection = if (_state.value.mineSection == MineSection.PlaylistDetail) {
                MineSection.Playlists
            } else {
                _state.value.mineSection
            },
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

    fun selectTab(tab: AppTab) {
        _state.update { it.copy(selectedTab = tab) }
    }

    fun selectMineSection(section: MineSection) {
        _state.update {
            it.copy(
                selectedTab = AppTab.Mine,
                mineSection = section,
            )
        }
    }

    fun closePlaylistDetail() {
        activeDetailRequestSeq = ++detailRequestSeq
        _state.update {
            it.copy(
                selectedTab = AppTab.Mine,
                mineSection = MineSection.Playlists,
                selectedPlaylist = null,
                playlistDetailState = CatalogListUiState.Empty(
                    scope = it.activeScope,
                    message = "请先在「歌单」中选择一个歌单",
                ),
            )
        }
    }

    fun findPlaylist(playlistId: Long): Playlist? =
        findPlaylist(_state.value.activeScope, playlistId)

    fun findPlaylist(expectedScope: AccountScope, playlistId: Long): Playlist? {
        if (_state.value.activeScope != expectedScope) return null
        return cachedPlaylistsById[playlistId]
    }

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
        } catch (_: Throwable) {
            if (_state.value.activeScope != targetScope) return
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(
                    playlistsState = CatalogListUiState.Error(targetScope, SAFE_PLAYLISTS_ERROR_MESSAGE),
                )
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
        } catch (_: Throwable) {
            if (_state.value.activeScope != targetScope) return
            _state.update {
                if (it.activeScope != targetScope) it
                else it.copy(
                    likedState = CatalogListUiState.Error(targetScope, SAFE_LIKED_ERROR_MESSAGE),
                )
            }
        }
    }

    suspend fun openPlaylistDetail(
        playlist: Playlist,
        expectedScope: AccountScope = _state.value.activeScope,
        footerState: ListFooterState = ListFooterState.AllLoaded,
    ) {
        if (_state.value.activeScope != expectedScope) return
        val requestSeq = ++detailRequestSeq
        activeDetailRequestSeq = requestSeq
        _state.update {
            if (it.activeScope != expectedScope) it
            else it.copy(
                selectedTab = AppTab.Mine,
                mineSection = MineSection.PlaylistDetail,
                selectedPlaylist = playlist,
                playlistDetailState = CatalogListUiState.Loading(expectedScope),
            )
        }
        loadSelectedPlaylistTracks(expectedScope, playlist.id, requestSeq, footerState)
    }

    suspend fun retryCurrentTab(
        footerState: ListFooterState = ListFooterState.AllLoaded,
    ) {
        val snapshot = _state.value
        if (snapshot.selectedTab != AppTab.Mine) return
        when (snapshot.mineSection) {
            MineSection.Playlists -> loadPlaylists(footerState)
            MineSection.Liked -> loadLiked(footerState)
            MineSection.PlaylistDetail -> {
                val selected = snapshot.selectedPlaylist ?: return
                val requestSeq = ++detailRequestSeq
                activeDetailRequestSeq = requestSeq
                loadSelectedPlaylistTracks(snapshot.activeScope, selected.id, requestSeq, footerState)
            }
        }
    }

    private fun isCurrentDetailRequest(
        state: CatalogShellUiState,
        targetScope: AccountScope,
        playlistId: Long,
        requestSeq: Long,
    ): Boolean {
        return state.activeScope == targetScope &&
            state.selectedPlaylist?.id == playlistId &&
            activeDetailRequestSeq == requestSeq
    }

    private suspend fun loadSelectedPlaylistTracks(
        targetScope: AccountScope,
        playlistId: Long,
        requestSeq: Long,
        footerState: ListFooterState,
    ) {
        if (!isCurrentDetailRequest(_state.value, targetScope, playlistId, requestSeq)) return
        _state.update {
            if (!isCurrentDetailRequest(it, targetScope, playlistId, requestSeq)) it
            else it.copy(playlistDetailState = CatalogListUiState.Loading(targetScope))
        }
        try {
            val library = catalogPort.tracks(targetScope, playlistId)
            if (library.scope != targetScope ||
                !isCurrentDetailRequest(_state.value, targetScope, playlistId, requestSeq)
            ) {
                return
            }
            val mapped = mapTrackLibraryState(
                expectedScope = targetScope,
                library = library,
                emptyMessage = "该歌单暂无曲目",
                footerState = footerState,
            )
            _state.update {
                if (!isCurrentDetailRequest(it, targetScope, playlistId, requestSeq)) it
                else it.copy(playlistDetailState = mapped)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (!isCurrentDetailRequest(_state.value, targetScope, playlistId, requestSeq)) return
            _state.update {
                if (!isCurrentDetailRequest(it, targetScope, playlistId, requestSeq)) it
                else it.copy(
                    playlistDetailState = CatalogListUiState.Error(targetScope, SAFE_DETAIL_ERROR_MESSAGE),
                )
            }
        }
    }

    companion object {
        const val SAFE_PLAYLISTS_ERROR_MESSAGE = "歌单加载失败，请重试"
        const val SAFE_LIKED_ERROR_MESSAGE = "我喜欢列表加载失败，请重试"
        const val SAFE_DETAIL_ERROR_MESSAGE = "歌单曲目加载失败，请重试"
    }
}
