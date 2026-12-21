package my.elyms.music.ui.catalog

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Library
import my.elyms.music.domain.Playlist
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogUiStateMapperTest {

    private val scopeGen1 = AccountScope("acc-1", 1L)
    private val scopeGen2 = AccountScope("acc-1", 2L)

    @Test
    fun playlistMapperCoversLoadingEmptyErrorAndContent() {
        val loading = mapPlaylistLibraryState(
            expectedScope = scopeGen1,
            library = null,
            isLoading = true,
        )
        assertTrue(loading is CatalogListUiState.Loading)
        assertEquals(scopeGen1, loading.scope)

        val error = mapPlaylistLibraryState(
            expectedScope = scopeGen1,
            library = null,
            errorMessage = "网络异常",
        )
        assertEquals(CatalogListUiState.Error(scopeGen1, "网络异常"), error)

        val empty = mapPlaylistLibraryState(
            expectedScope = scopeGen1,
            library = Library(scopeGen1, 100L, Snapshot(emptyList())),
        )
        assertTrue(empty is CatalogListUiState.Empty)
        assertEquals(scopeGen1, empty.scope)

        val content = mapPlaylistLibraryState(
            expectedScope = scopeGen1,
            library = Library(
                scope = scopeGen1,
                capturedAtMs = 200L,
                items = Snapshot(listOf(Playlist(10L, "夜间歌单", 18))),
            ),
            footerState = ListFooterState.LoadingMore,
        ) as CatalogListUiState.Content
        assertEquals(scopeGen1, content.scope)
        assertEquals(200L, content.capturedAtMs)
        assertEquals(ListFooterState.LoadingMore, content.footerState)
        assertEquals("加载中…", content.footerState.label)
        assertEquals(listOf(CatalogRowItem(10L, "夜间歌单", "18 首")), content.items)
    }

    @Test
    fun trackMapperCoversEmptyErrorAndContentWithFooterAllLoaded() {
        val empty = mapTrackLibraryState(
            expectedScope = scopeGen1,
            library = Library(scopeGen1, 100L, Snapshot(emptyList())),
            emptyMessage = "「我喜欢」暂无曲目",
        )
        assertEquals(CatalogListUiState.Empty(scopeGen1, "「我喜欢」暂无曲目"), empty)

        val error = mapTrackLibraryState(
            expectedScope = scopeGen1,
            library = null,
            errorMessage = "拉取失败",
        )
        assertEquals(CatalogListUiState.Error(scopeGen1, "拉取失败"), error)

        val content = mapTrackLibraryState(
            expectedScope = scopeGen1,
            library = Library(
                scope = scopeGen1,
                capturedAtMs = 300L,
                items = Snapshot(listOf(Track(1L, "曲目甲"), Track(2L, "曲目乙"))),
            ),
            footerState = ListFooterState.AllLoaded,
        ) as CatalogListUiState.Content
        assertEquals(ListFooterState.AllLoaded, content.footerState)
        assertEquals("已加载全部", content.footerState.label)
        assertEquals(
            listOf(
                CatalogRowItem(1L, "曲目甲", "第 1 首"),
                CatalogRowItem(2L, "曲目乙", "第 2 首"),
            ),
            content.items,
        )
    }

    @Test
    fun mismatchedScopeSnapshotIsRejectedByMappers() {
        val stalePlaylists = Library(
            scope = scopeGen1,
            capturedAtMs = 100L,
            items = Snapshot(listOf(Playlist(1L, "旧代次歌单", 3))),
        )
        val mappedPlaylists = mapPlaylistLibraryState(
            expectedScope = scopeGen2,
            library = stalePlaylists,
        )
        assertTrue(mappedPlaylists is CatalogListUiState.Empty)
        assertEquals(scopeGen2, mappedPlaylists.scope)

        val staleTracks = Library(
            scope = scopeGen1,
            capturedAtMs = 100L,
            items = Snapshot(listOf(Track(9L, "旧代次曲目"))),
        )
        val mappedTracks = mapTrackLibraryState(
            expectedScope = scopeGen2,
            library = staleTracks,
        )
        assertTrue(mappedTracks is CatalogListUiState.Empty)
        assertEquals(scopeGen2, mappedTracks.scope)
    }
}
