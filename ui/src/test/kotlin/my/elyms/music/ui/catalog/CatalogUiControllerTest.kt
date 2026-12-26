@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.ui.catalog

import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CatalogPort
import my.elyms.music.domain.Library
import my.elyms.music.domain.Playlist
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogUiControllerTest {

    private val scopeA1 = AccountScope("account-a", 1L)
    private val scopeA2 = AccountScope("account-a", 2L)
    private val scopeB1 = AccountScope("account-b", 1L)

    @Test
    fun floatingIndicatorFollowsTabAndListClearanceCountsNavigationOnce() {
        val controller = CatalogUiController(FakeCatalogPort(), scopeA1)
        assertEquals(2, controller.state.value.selectedTab.indicatorIndex)
        controller.selectTab(AppTab.Recommend)
        assertEquals(0, controller.state.value.selectedTab.indicatorIndex)
        controller.selectTab(AppTab.Search)
        assertEquals(1, controller.state.value.selectedTab.indicatorIndex)
        controller.selectMineSection(MineSection.Liked)
        assertEquals(2, controller.state.value.selectedTab.indicatorIndex)
        assertEquals(164.dp, primaryListBottom(0.dp))
        assertEquals(164.dp, primaryListBottom(20.dp))
        assertEquals(192.dp, primaryListBottom(48.dp))
    }

    @Test
    fun bottomBarTabSwitchingAndMinePrivateLibraryHierarchyWork() = runTest {
        val port = FakeCatalogPort.sample(scopeA1)
        val controller = CatalogUiController(port, scopeA1, initialTab = AppTab.Recommend)

        assertEquals(AppTab.Recommend, controller.state.value.selectedTab)

        controller.selectTab(AppTab.Search)
        assertEquals(AppTab.Search, controller.state.value.selectedTab)

        controller.selectTab(AppTab.Mine)
        assertEquals(AppTab.Mine, controller.state.value.selectedTab)
        assertEquals(MineSection.Playlists, controller.state.value.mineSection)

        controller.loadPlaylists()
        controller.loadLiked()
        controller.selectMineSection(MineSection.Liked)
        assertEquals(AppTab.Mine, controller.state.value.selectedTab)
        assertEquals(MineSection.Liked, controller.state.value.mineSection)

        val playlist = controller.findPlaylist(scopeA1, 101L)!!
        controller.openPlaylistDetail(playlist, expectedScope = scopeA1)
        assertEquals(AppTab.Mine, controller.state.value.selectedTab)
        assertEquals(MineSection.PlaylistDetail, controller.state.value.mineSection)
        assertEquals(101L, controller.state.value.selectedPlaylist?.id)

        controller.closePlaylistDetail()
        assertEquals(AppTab.Mine, controller.state.value.selectedTab)
        assertEquals(MineSection.Playlists, controller.state.value.mineSection)
        assertNull(controller.state.value.selectedPlaylist)
    }

    @Test
    fun emptyLibraryMapsToEmptyStateAcrossMineSections() = runTest {
        val port = FakeCatalogPort()
        val controller = CatalogUiController(port, scopeA1)

        controller.loadPlaylists()
        controller.loadLiked()
        assertTrue(controller.state.value.playlistsState is CatalogListUiState.Empty)
        assertTrue(controller.state.value.likedState is CatalogListUiState.Empty)

        controller.openPlaylistDetail(Playlist(1L, "空歌单", 0), expectedScope = scopeA1)
        assertEquals(AppTab.Mine, controller.state.value.selectedTab)
        assertEquals(MineSection.PlaylistDetail, controller.state.value.mineSection)
        assertTrue(controller.state.value.playlistDetailState is CatalogListUiState.Empty)
    }

    @Test
    fun duplicateTracksInLikedAndPlaylistDetailPreserveOrderWithDistinctKeys() = runTest {
        val demoScope = AccountScope("demo", 3L)
        val duplicateTracks = listOf(
            Track(3L, "曲目 3"),
            Track(4L, "曲目 4"),
            Track(3L, "曲目 3"),
        )
        val port = FakeCatalogPort().apply {
            setPlaylists(demoScope, listOf(Playlist(50L, "重复曲目歌单", 3)))
            setLiked(demoScope, duplicateTracks)
            setTracks(demoScope, 50L, duplicateTracks)
        }
        val controller = CatalogUiController(port, demoScope)

        controller.loadLiked()
        val liked = controller.state.value.likedState as CatalogListUiState.Content
        assertEquals(3, liked.items.size)
        assertEquals(listOf(3L, 4L, 3L), liked.items.map { it.id })
        assertEquals(3, liked.items.map { it.itemKey }.distinct().size)

        controller.loadPlaylists()
        val playlist = controller.findPlaylist(demoScope, 50L)!!
        controller.openPlaylistDetail(playlist, expectedScope = demoScope)
        val detail = controller.state.value.playlistDetailState as CatalogListUiState.Content
        assertEquals(3, detail.items.size)
        assertEquals(listOf(3L, 4L, 3L), detail.items.map { it.id })
        assertEquals(3, detail.items.map { it.itemKey }.distinct().size)
    }

    @Test
    fun errorStateMapsToSafeCopyWithoutEchoingInternalExceptionAndRecoversOnRetry() = runTest {
        val rawInternalError =
            IllegalStateException("internal_token=secret-xyz uid=99999 sql_table=auth_vault")
        val port = FakeCatalogPort().apply {
            playlistsError = rawInternalError
            likedError = rawInternalError
            tracksError = rawInternalError
        }
        val controller = CatalogUiController(port, scopeA1)

        controller.loadPlaylists()
        val playlistsError = controller.state.value.playlistsState as CatalogListUiState.Error
        assertEquals(CatalogUiController.SAFE_PLAYLISTS_ERROR_MESSAGE, playlistsError.message)
        assertFalse(playlistsError.message.contains("internal_token"))
        assertFalse(playlistsError.message.contains("secret-xyz"))
        assertFalse(playlistsError.message.contains("99999"))
        assertFalse(playlistsError.message.contains("auth_vault"))

        controller.loadLiked()
        val likedError = controller.state.value.likedState as CatalogListUiState.Error
        assertEquals(CatalogUiController.SAFE_LIKED_ERROR_MESSAGE, likedError.message)
        assertFalse(likedError.message.contains("internal_token"))
        assertFalse(likedError.message.contains("secret-xyz"))

        controller.openPlaylistDetail(Playlist(7L, "测试歌单", 1), expectedScope = scopeA1)
        val detailError = controller.state.value.playlistDetailState as CatalogListUiState.Error
        assertEquals(CatalogUiController.SAFE_DETAIL_ERROR_MESSAGE, detailError.message)
        assertFalse(detailError.message.contains("internal_token"))
        assertFalse(detailError.message.contains("auth_vault"))

        // Clear error and invoke retry on Playlists section.
        controller.closePlaylistDetail()
        port.playlistsError = null
        port.setPlaylists(scopeA1, listOf(Playlist(7L, "恢复后的歌单", 4)))
        controller.retryCurrentTab()

        val recovered = controller.state.value.playlistsState as CatalogListUiState.Content
        assertEquals(scopeA1, recovered.scope)
        assertEquals(
            listOf(CatalogRowItem(7L, "恢复后的歌单", "4 首", catalogRowKey(scopeA1, 0, 7L))),
            recovered.items,
        )
    }

    @Test
    fun scopeGenerationChangeResetsStateAndDelayedOldClickDoesNotTriggerNewScopeDetailRequest() = runTest {
        val recordedTrackRequests = mutableListOf<Pair<AccountScope, Long>>()
        val port = object : CatalogPort {
            private val delegate = FakeCatalogPort().apply {
                setPlaylists(scopeA1, listOf(Playlist(1L, "一代歌单", 2)))
                setLiked(scopeA1, listOf(Track(11L, "一代我喜欢")))
                setTracks(scopeA1, 1L, listOf(Track(101L, "一代歌单曲目")))

                setPlaylists(scopeA2, listOf(Playlist(2L, "二代歌单", 5)))
                setLiked(scopeA2, listOf(Track(22L, "二代我喜欢")))
            }

            override suspend fun playlists(scope: AccountScope): Library<Playlist> =
                delegate.playlists(scope)

            override suspend fun liked(scope: AccountScope): Library<Track> =
                delegate.liked(scope)

            override suspend fun tracks(scope: AccountScope, playlistId: Long): Library<Track> {
                recordedTrackRequests += scope to playlistId
                return delegate.tracks(scope, playlistId)
            }
        }
        val controller = CatalogUiController(port, scopeA1)
        controller.loadPlaylists()
        controller.loadLiked()

        // Capture old click payload from scopeA1 before switching generation/account.
        val oldPlaylist = controller.findPlaylist(scopeA1, 1L)!!
        controller.openPlaylistDetail(oldPlaylist, expectedScope = scopeA1)
        assertEquals(1, recordedTrackRequests.size)
        assertEquals(scopeA1 to 1L, recordedTrackRequests.single())

        // Switch generation on same account -> immediate wipe, no gen-1 items or title remain.
        controller.onScopeChanged(scopeA2)
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertNull(controller.state.value.selectedPlaylist)
        assertEquals(MineSection.Playlists, controller.state.value.mineSection)
        assertTrue(controller.state.value.playlistsState is CatalogListUiState.Loading)
        assertTrue(controller.state.value.likedState is CatalogListUiState.Loading)
        assertTrue(controller.state.value.playlistDetailState is CatalogListUiState.Empty)
        assertNull(controller.findPlaylist(scopeA1, 1L))
        assertNull(controller.findPlaylist(scopeA2, 1L))

        // Delayed old click captured from scopeA1 must NOT write into scopeA2 or call tracks().
        controller.openPlaylistDetail(oldPlaylist, expectedScope = scopeA1)
        assertEquals(1, recordedTrackRequests.size)
        assertNull(controller.state.value.selectedPlaylist)
        assertEquals(MineSection.Playlists, controller.state.value.mineSection)
        assertTrue(controller.state.value.playlistDetailState is CatalogListUiState.Empty)

        // Switch to another account -> delayed old click also ignored.
        controller.onScopeChanged(scopeB1)
        controller.openPlaylistDetail(oldPlaylist, expectedScope = scopeA1)
        assertEquals(1, recordedTrackRequests.size)
        assertNull(controller.state.value.selectedPlaylist)

        // Switch back to scopeA2 and load gen-2 snapshots -> only gen-2 items present.
        controller.onScopeChanged(scopeA2)
        controller.loadPlaylists()
        controller.loadLiked()
        val gen2Playlists = controller.state.value.playlistsState as CatalogListUiState.Content
        val gen2Liked = controller.state.value.likedState as CatalogListUiState.Content
        assertEquals(scopeA2, gen2Playlists.scope)
        assertEquals(
            listOf(CatalogRowItem(2L, "二代歌单", "5 首", catalogRowKey(scopeA2, 0, 2L))),
            gen2Playlists.items,
        )
        assertEquals(scopeA2, gen2Liked.scope)
        assertEquals(
            listOf(CatalogRowItem(22L, "二代我喜欢", "第 1 首", catalogRowKey(scopeA2, 0, 22L))),
            gen2Liked.items,
        )
    }

    @Test
    fun outOfOrderDetailResponsesDoNotOverwriteNewerPlaylistSelectionOnSuccessOrFailure() = runTest {
        val playlistA = Playlist(10L, "歌单甲", 2)
        val playlistB = Playlist(20L, "歌单乙", 1)

        // Case 1: 甲 completes late with success after 乙 has already completed.
        run {
            val deferredA = CompletableDeferred<Library<Track>>()
            val deferredB = CompletableDeferred<Library<Track>>()
            val port = SuspendableDetailCatalogPort(
                mapOf(10L to deferredA, 20L to deferredB),
            )
            val controller = CatalogUiController(port, scopeA1)

            val jobA = launch { controller.openPlaylistDetail(playlistA, expectedScope = scopeA1) }
            runCurrent()
            controller.selectMineSection(MineSection.Playlists)

            val jobB = launch { controller.openPlaylistDetail(playlistB, expectedScope = scopeA1) }
            runCurrent()

            // Complete 乙 first.
            deferredB.complete(
                Library(scopeA1, 200L, Snapshot(listOf(Track(201L, "乙曲目")))),
            )
            jobB.join()

            assertEquals(playlistB, controller.state.value.selectedPlaylist)
            val contentAfterB = controller.state.value.playlistDetailState as CatalogListUiState.Content
            assertEquals(listOf(201L), contentAfterB.items.map { it.id })

            // Now complete 甲 late with success -> must NOT overwrite 乙.
            deferredA.complete(
                Library(scopeA1, 100L, Snapshot(listOf(Track(101L, "甲曲目")))),
            )
            jobA.join()

            assertEquals(playlistB, controller.state.value.selectedPlaylist)
            val contentAfterLateA =
                controller.state.value.playlistDetailState as CatalogListUiState.Content
            assertEquals(listOf(201L), contentAfterLateA.items.map { it.id })
            assertEquals("乙曲目", contentAfterLateA.items.single().title)
        }

        // Case 2: 甲 fails late with an exception after 乙 has already succeeded.
        run {
            val deferredA = CompletableDeferred<Library<Track>>()
            val deferredB = CompletableDeferred<Library<Track>>()
            val port = SuspendableDetailCatalogPort(
                mapOf(10L to deferredA, 20L to deferredB),
            )
            val controller = CatalogUiController(port, scopeA1)

            val jobA = launch { controller.openPlaylistDetail(playlistA, expectedScope = scopeA1) }
            runCurrent()
            controller.selectMineSection(MineSection.Playlists)

            val jobB = launch { controller.openPlaylistDetail(playlistB, expectedScope = scopeA1) }
            runCurrent()

            deferredB.complete(
                Library(scopeA1, 200L, Snapshot(listOf(Track(202L, "乙曲目二")))),
            )
            jobB.join()

            deferredA.completeExceptionally(IllegalStateException("late failure for playlist A"))
            jobA.join()

            assertEquals(playlistB, controller.state.value.selectedPlaylist)
            val contentAfterLateError =
                controller.state.value.playlistDetailState as CatalogListUiState.Content
            assertEquals(listOf(202L), contentAfterLateError.items.map { it.id })
            assertEquals("乙曲目二", contentAfterLateError.items.single().title)
        }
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

    private class SuspendableDetailCatalogPort(
        private val deferredByPlaylistId: Map<Long, CompletableDeferred<Library<Track>>>,
    ) : CatalogPort {
        override suspend fun playlists(scope: AccountScope): Library<Playlist> =
            Library(scope, 100L, Snapshot(emptyList()))

        override suspend fun liked(scope: AccountScope): Library<Track> =
            Library(scope, 100L, Snapshot(emptyList()))

        override suspend fun tracks(scope: AccountScope, playlistId: Long): Library<Track> =
            deferredByPlaylistId.getValue(playlistId).await()
    }
}
