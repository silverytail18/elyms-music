package my.elyms.music.ui.catalog

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Library
import my.elyms.music.domain.Playlist
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogUiStateMapperTest {

    private val scopeGen1 = AccountScope("acc-1", 1L)
    private val scopeGen2 = AccountScope("acc-1", 2L)
    private val scopeOtherAccount = AccountScope("acc-2", 1L)

    @Test
    fun bottomBarTabsMatchDecisionOrder() {
        assertEquals(
            listOf(AppTab.Recommend, AppTab.Search, AppTab.Mine),
            AppTab.entries,
        )
        assertEquals(
            listOf("推荐", "搜索", "我的"),
            AppTab.entries.map { it.title },
        )
    }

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
        assertEquals(
            listOf(
                CatalogRowItem(
                    id = 10L,
                    title = "夜间歌单",
                    countLabel = "18 首",
                    itemKey = catalogRowKey(scopeGen1, 0, 10L),
                ),
            ),
            content.items,
        )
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
                CatalogRowItem(1L, "曲目甲", "第 1 首", catalogRowKey(scopeGen1, 0, 1L)),
                CatalogRowItem(2L, "曲目乙", "第 2 首", catalogRowKey(scopeGen1, 1, 2L)),
            ),
            content.items,
        )
    }

    @Test
    fun duplicateTracksPreserveOrderAndAssignUniquePerOccurrenceKeys() {
        val demoScope = AccountScope("demo", 3L)
        val duplicateTracks = listOf(
            Track(3L, "重复曲目"),
            Track(4L, "中间曲目"),
            Track(3L, "重复曲目"),
        )
        val content = mapTrackLibraryState(
            expectedScope = demoScope,
            library = Library(demoScope, 400L, Snapshot(duplicateTracks)),
        ) as CatalogListUiState.Content

        assertEquals(3, content.items.size)
        assertEquals(listOf(3L, 4L, 3L), content.items.map { it.id })
        assertEquals(3, content.items.map { it.itemKey }.distinct().size)
        assertEquals(
            listOf("demo:3:0:3", "demo:3:1:4", "demo:3:2:3"),
            content.items.map { it.itemKey },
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

    @Test
    fun resolveScopedCatalogUiStateShieldsFirstFrameOnGenerationAndAccountSwitch() {
        val populatedGen1 = CatalogShellUiState(
            activeScope = scopeGen1,
            selectedTab = AppTab.Mine,
            mineSection = MineSection.PlaylistDetail,
            selectedPlaylist = Playlist(10L, "旧歌单标题", 2),
            playlistsState = CatalogListUiState.Content(
                scope = scopeGen1,
                capturedAtMs = 100L,
                items = listOf(CatalogRowItem(10L, "旧歌单标题", "2 首", catalogRowKey(scopeGen1, 0, 10L))),
            ),
            likedState = CatalogListUiState.Content(
                scope = scopeGen1,
                capturedAtMs = 100L,
                items = listOf(CatalogRowItem(20L, "旧我喜欢", "第 1 首", catalogRowKey(scopeGen1, 0, 20L))),
            ),
            playlistDetailState = CatalogListUiState.Content(
                scope = scopeGen1,
                capturedAtMs = 100L,
                items = listOf(CatalogRowItem(30L, "旧详情曲目", "第 1 首", catalogRowKey(scopeGen1, 0, 30L))),
            ),
            isRefreshing = true,
        )

        // Same account, next generation: first frame must have no old title or rows.
        val firstFrameGen2 = resolveScopedCatalogUiState(expectedScope = scopeGen2, state = populatedGen1)
        assertEquals(scopeGen2, firstFrameGen2.activeScope)
        assertNull(firstFrameGen2.selectedPlaylist)
        assertEquals(MineSection.Playlists, firstFrameGen2.mineSection)
        assertTrue(firstFrameGen2.playlistsState is CatalogListUiState.Loading)
        assertEquals(scopeGen2, firstFrameGen2.playlistsState.scope)
        assertTrue(firstFrameGen2.likedState is CatalogListUiState.Loading)
        assertEquals(scopeGen2, firstFrameGen2.likedState.scope)
        assertTrue(firstFrameGen2.playlistDetailState is CatalogListUiState.Empty)
        assertEquals(scopeGen2, firstFrameGen2.playlistDetailState.scope)

        // Different account: first frame must have no old title or rows.
        val firstFrameOther = resolveScopedCatalogUiState(
            expectedScope = scopeOtherAccount,
            state = populatedGen1,
        )
        assertEquals(scopeOtherAccount, firstFrameOther.activeScope)
        assertNull(firstFrameOther.selectedPlaylist)
        assertEquals(MineSection.Playlists, firstFrameOther.mineSection)
        assertTrue(firstFrameOther.playlistsState is CatalogListUiState.Loading)
        assertEquals(scopeOtherAccount, firstFrameOther.playlistsState.scope)
        assertTrue(firstFrameOther.likedState is CatalogListUiState.Loading)
        assertEquals(scopeOtherAccount, firstFrameOther.likedState.scope)
        assertTrue(firstFrameOther.playlistDetailState is CatalogListUiState.Empty)
        assertEquals(scopeOtherAccount, firstFrameOther.playlistDetailState.scope)
    }
}
