package my.elyms.music.ui.catalog

import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Playlist
import my.elyms.music.domain.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogUiControllerTest {

    private val scopeA1 = AccountScope("account-a", 1L)
    private val scopeA2 = AccountScope("account-a", 2L)
    private val scopeB1 = AccountScope("account-b", 1L)

    @Test
    fun emptyLibraryMapsToEmptyStateAcrossAllThreeTabs() = runTest {
        val port = FakeCatalogPort()
        val controller = CatalogUiController(port, scopeA1)

        controller.loadPlaylists()
        controller.loadLiked()
        assertTrue(controller.state.value.playlistsState is CatalogListUiState.Empty)
        assertTrue(controller.state.value.likedState is CatalogListUiState.Empty)

        controller.openPlaylistDetail(Playlist(1L, "空歌单", 0))
        assertEquals(CatalogTab.PlaylistDetail, controller.state.value.selectedTab)
        assertTrue(controller.state.value.playlistDetailState is CatalogListUiState.Empty)
    }

    @Test
    fun errorStateRecoversWhenRetryCallbackSucceeds() = runTest {
        val port = FakeCatalogPort().apply {
            playlistsError = IllegalStateException("临时网络错误")
        }
        val controller = CatalogUiController(port, scopeA1)

        controller.loadPlaylists()
        val errorState = controller.state.value.playlistsState
        assertTrue(errorState is CatalogListUiState.Error)
        assertEquals("临时网络错误", (errorState as CatalogListUiState.Error).message)

        // Clear error and invoke retry on current tab (Playlists)
        port.playlistsError = null
        port.setPlaylists(scopeA1, listOf(Playlist(7L, "恢复后的歌单", 4)))
        controller.retryCurrentTab()

        val recovered = controller.state.value.playlistsState as CatalogListUiState.Content
        assertEquals(scopeA1, recovered.scope)
        assertEquals(listOf(CatalogRowItem(7L, "恢复后的歌单", "4 首")), recovered.items)
    }

    @Test
    fun scopeGenerationChangeResetsStateAndPreventsCrossGenerationMixing() = runTest {
        val port = FakeCatalogPort().apply {
            setPlaylists(scopeA1, listOf(Playlist(1L, "一代歌单", 2)))
            setLiked(scopeA1, listOf(Track(11L, "一代我喜欢")))
            setTracks(scopeA1, 1L, listOf(Track(101L, "一代歌单曲目")))

            setPlaylists(scopeA2, listOf(Playlist(2L, "二代歌单", 5)))
            setLiked(scopeA2, listOf(Track(22L, "二代我喜欢")))
        }
        val controller = CatalogUiController(port, scopeA1)
        controller.loadPlaylists()
        controller.loadLiked()
        controller.openPlaylistDetail(Playlist(1L, "一代歌单", 2))

        assertEquals(scopeA1, controller.state.value.playlistsState.scope)
        assertEquals(1L, controller.state.value.selectedPlaylist?.id)

        // Switch generation on same account -> immediate wipe, no gen-1 items remain
        controller.onScopeChanged(scopeA2)
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertNull(controller.state.value.selectedPlaylist)
        assertTrue(controller.state.value.playlistsState is CatalogListUiState.Loading)
        assertTrue(controller.state.value.likedState is CatalogListUiState.Loading)
        assertTrue(controller.state.value.playlistDetailState is CatalogListUiState.Empty)
        assertNull(controller.findPlaylist(1L))

        // Load gen-2 snapshots -> only gen-2 items present
        controller.loadPlaylists()
        controller.loadLiked()
        val gen2Playlists = controller.state.value.playlistsState as CatalogListUiState.Content
        val gen2Liked = controller.state.value.likedState as CatalogListUiState.Content
        assertEquals(scopeA2, gen2Playlists.scope)
        assertEquals(listOf(CatalogRowItem(2L, "二代歌单", "5 首")), gen2Playlists.items)
        assertEquals(scopeA2, gen2Liked.scope)
        assertEquals(listOf(CatalogRowItem(22L, "二代我喜欢", "第 1 首")), gen2Liked.items)
    }

    @Test
    fun staleWrongScopeResponseIsDiscarded() = runTest {
        val port = FakeCatalogPort().apply {
            setPlaylists(scopeB1, listOf(Playlist(99L, "新账号歌单", 1)))
            overrideResponseScope = scopeA1 // simulate stale generation leaking from backend
        }
        val controller = CatalogUiController(port, scopeB1)
        controller.loadPlaylists()

        // Must stay Loading (stale response ignored) and never render scopeA1 items under scopeB1
        assertTrue(controller.state.value.playlistsState is CatalogListUiState.Loading)
        assertEquals(scopeB1, controller.state.value.playlistsState.scope)
    }
}
