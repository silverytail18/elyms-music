@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.ui.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.BrowsePage
import my.elyms.music.domain.CatalogItem
import my.elyms.music.domain.Category
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.Track
import my.elyms.music.ui.catalog.CatalogListUiState
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.ListFooterState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUiControllerTest {

    private val scopeA1 = AccountScope("account-a", 1L)
    private val scopeA2 = AccountScope("account-a", 2L)

    @Test
    fun searchAcrossAllFourCategoriesMapsItemsAndTriggersTrackClickOnlyForSong() = runTest {
        val port = FakeBrowsePort.sample()
        val clickedTracks = mutableListOf<CatalogRowItem>()
        val controller = SearchUiController(
            browsePort = port,
            initialScope = scopeA1,
            coroutineScope = this,
            onTrackClick = { clickedTracks.add(it) },
            nowMsProvider = { 10_000L },
        )

        // 仅输入不提交（主动提交模式），不触发网络请求。
        controller.onQueryChange("  夜曲  ")
        advanceUntilIdle()
        assertTrue(port.searchCalls.isEmpty())
        assertTrue(controller.state.value.listState is CatalogListUiState.Empty)

        // 1. 单曲搜索与单曲点击回调
        controller.submitSearch()
        advanceUntilIdle()
        assertEquals("夜曲", controller.state.value.submittedQuery)
        assertEquals(Category.SONG, controller.state.value.selectedCategory)
        val songContent = controller.state.value.listState as CatalogListUiState.Content
        assertEquals(listOf(1001L, 1002L), songContent.items.map { it.id })
        assertEquals(listOf("夜曲", "夜的第七章"), songContent.items.map { it.title })
        assertEquals(listOf("播放", "播放"), songContent.items.map { it.countLabel })
        assertEquals(2, controller.state.value.total)

        controller.onResultRowClick(songContent.items.first())
        assertEquals(listOf(songContent.items.first()), clickedTracks)
        assertNull(controller.state.value.detail)

        // 2. 切到歌手：自动以已提交关键词检索
        controller.selectCategory(Category.SINGER)
        advanceUntilIdle()
        assertEquals(Category.SINGER, controller.state.value.selectedCategory)
        val singerContent = controller.state.value.listState as CatalogListUiState.Content
        assertEquals(1, singerContent.items.size)
        assertEquals("示例歌手", singerContent.items.single().title)
        assertEquals("歌手 ›", singerContent.items.single().countLabel)
        assertEquals(0L, singerContent.items.single().id)

        // 3. 切到专辑
        controller.selectCategory(Category.ALBUM)
        advanceUntilIdle()
        val albumContent = controller.state.value.listState as CatalogListUiState.Content
        assertEquals("示例专辑", albumContent.items.single().title)
        assertEquals("专辑 ›", albumContent.items.single().countLabel)
        assertEquals(0L, albumContent.items.single().id)

        // 4. 切到歌单
        controller.selectCategory(Category.PLAYLIST)
        advanceUntilIdle()
        val playlistContent = controller.state.value.listState as CatalogListUiState.Content
        assertEquals("示例歌单", playlistContent.items.single().title)
        assertEquals("歌单 ›", playlistContent.items.single().countLabel)
        assertEquals(5001L, playlistContent.items.single().id)

        assertEquals(
            listOf(
                FakeBrowsePort.SearchCall("夜曲", Category.SONG, 1),
                FakeBrowsePort.SearchCall("夜曲", Category.SINGER, 1),
                FakeBrowsePort.SearchCall("夜曲", Category.ALBUM, 1),
                FakeBrowsePort.SearchCall("夜曲", Category.PLAYLIST, 1),
            ),
            port.searchCalls,
        )
        // 非单曲切换过程中未误触单曲起播回调。
        assertEquals(1, clickedTracks.size)
    }

    @Test
    fun paginationAdvancesCursorAppendsItemsAndStopsAtEnd() = runTest {
        val port = FakeBrowsePort().apply {
            setSearchPage(
                query = "周杰伦",
                category = Category.SONG,
                page = 1,
                result = BrowsePage(
                    items = Snapshot(
                        listOf(
                            CatalogItem(Category.SONG, "101", "晴天"),
                            CatalogItem(Category.SONG, "102", "七里香"),
                        ),
                    ),
                    next = 2,
                    total = 3,
                ),
            )
            setSearchPage(
                query = "周杰伦",
                category = Category.SONG,
                page = 2,
                result = BrowsePage(
                    items = Snapshot(
                        listOf(
                            CatalogItem(Category.SONG, "103", "稻香"),
                        ),
                    ),
                    next = null,
                    total = 3,
                ),
            )
        }
        val controller = SearchUiController(
            browsePort = port,
            initialScope = scopeA1,
            coroutineScope = this,
            nowMsProvider = { 20_000L },
        )

        controller.submitSearch("周杰伦")
        advanceUntilIdle()
        val page1 = controller.state.value
        assertEquals(2, page1.nextPage)
        assertEquals(3, page1.total)
        assertTrue(page1.canLoadMore)
        assertEquals(
            listOf(101L, 102L),
            (page1.listState as CatalogListUiState.Content).items.map { it.id },
        )

        controller.loadMore()
        advanceUntilIdle()
        val page2 = controller.state.value
        assertNull(page2.nextPage)
        assertFalse(page2.canLoadMore)
        assertFalse(page2.isLoadingMore)
        assertNull(page2.loadMoreErrorMessage)
        assertEquals(
            listOf(101L, 102L, 103L),
            (page2.listState as CatalogListUiState.Content).items.map { it.id },
        )

        // 已到达末页，再次调用 loadMore 不应发起新请求。
        assertNull(controller.loadMore())
        assertEquals(2, port.searchCalls.size)
        assertEquals(
            listOf(
                FakeBrowsePort.SearchCall("周杰伦", Category.SONG, 1),
                FakeBrowsePort.SearchCall("周杰伦", Category.SONG, 2),
            ),
            port.searchCalls,
        )
    }

    @Test
    fun emptyAndErrorStatesUseSafeCopyAndRecoverOnRetry() = runTest {
        val port = FakeBrowsePort().apply {
            setSearchError(
                query = "失败词",
                category = Category.SONG,
                page = 1,
                error = IllegalStateException("internal_token=secret /etc/passwd"),
            )
        }
        val controller = SearchUiController(
            browsePort = port,
            initialScope = scopeA1,
            coroutineScope = this,
        )

        // 空白查询不发起请求
        assertNull(controller.submitSearch("   "))
        assertTrue(port.searchCalls.isEmpty())
        assertEquals(
            SearchUiState.DEFAULT_IDLE_MESSAGE,
            (controller.state.value.listState as CatalogListUiState.Empty).message,
        )

        // 空结果态
        controller.submitSearch("无结果词")
        advanceUntilIdle()
        val empty = controller.state.value.listState as CatalogListUiState.Empty
        assertEquals(emptySearchMessage(Category.SONG), empty.message)
        assertNull(controller.state.value.nextPage)

        // 首屏失败：呈现固定安全文案，不回显原始异常
        controller.submitSearch("失败词")
        advanceUntilIdle()
        val error = controller.state.value.listState as CatalogListUiState.Error
        assertEquals(SearchUiController.SAFE_SEARCH_ERROR_MESSAGE, error.message)
        assertFalse(error.message.contains("internal_token"))
        assertFalse(error.message.contains("/etc/passwd"))

        // 清除错误后重试成功
        port.setSearchPage(
            query = "失败词",
            category = Category.SONG,
            page = 1,
            result = BrowsePage(
                items = Snapshot(listOf(CatalogItem(Category.SONG, "888", "恢复成功单曲"))),
                next = null,
                total = 1,
            ),
        )
        controller.retrySearch()
        advanceUntilIdle()
        val recovered = controller.state.value.listState as CatalogListUiState.Content
        assertEquals(listOf(888L), recovered.items.map { it.id })
        assertEquals(listOf("恢复成功单曲"), recovered.items.map { it.title })
    }

    @Test
    fun loadMoreFailurePreservesExistingContentAndRetriesSameCursor() = runTest {
        val port = FakeBrowsePort().apply {
            setSearchPage(
                query = "翻页",
                category = Category.SONG,
                page = 1,
                result = BrowsePage(
                    items = Snapshot(listOf(CatalogItem(Category.SONG, "1", "第一页单曲"))),
                    next = 2,
                    total = 2,
                ),
            )
            setSearchError(
                query = "翻页",
                category = Category.SONG,
                page = 2,
                error = RuntimeException("raw_network_timeout_secret"),
            )
        }
        val controller = SearchUiController(
            browsePort = port,
            initialScope = scopeA1,
            coroutineScope = this,
        )

        controller.submitSearch("翻页")
        advanceUntilIdle()

        // 第 2 页加载失败：保留第 1 页内容与 nextPage=2 游标，给出安全错误提示
        controller.loadMore()
        advanceUntilIdle()
        val failedState = controller.state.value
        val preserved = failedState.listState as CatalogListUiState.Content
        assertEquals(listOf(1L), preserved.items.map { it.id })
        assertEquals(ListFooterState.AllLoaded, preserved.footerState)
        assertEquals(2, failedState.nextPage)
        assertFalse(failedState.isLoadingMore)
        assertEquals(SearchUiController.SAFE_LOAD_MORE_ERROR_MESSAGE, failedState.loadMoreErrorMessage)
        assertFalse(failedState.loadMoreErrorMessage!!.contains("raw_network_timeout_secret"))

        // 修复第 2 页后通过 retrySearch() 重试同一游标
        port.setSearchPage(
            query = "翻页",
            category = Category.SONG,
            page = 2,
            result = BrowsePage(
                items = Snapshot(listOf(CatalogItem(Category.SONG, "2", "第二页单曲"))),
                next = null,
                total = 2,
            ),
        )
        controller.retrySearch()
        advanceUntilIdle()
        val recoveredState = controller.state.value
        assertNull(recoveredState.nextPage)
        assertNull(recoveredState.loadMoreErrorMessage)
        assertFalse(recoveredState.isLoadingMore)
        assertEquals(
            listOf(1L, 2L),
            (recoveredState.listState as CatalogListUiState.Content).items.map { it.id },
        )
        assertEquals(
            listOf(
                FakeBrowsePort.SearchCall("翻页", Category.SONG, 1),
                FakeBrowsePort.SearchCall("翻页", Category.SONG, 2),
                FakeBrowsePort.SearchCall("翻页", Category.SONG, 2),
            ),
            port.searchCalls,
        )
    }

    @Test
    fun switchingCategoryCancelsInFlightRequestAndNeverWritesStaleResult() = runTest {
        val songDeferred = CompletableDeferred<BrowsePage<CatalogItem>>()
        val albumDeferred = CompletableDeferred<BrowsePage<CatalogItem>>()
        val port = FakeBrowsePort().apply {
            searchHandler = { call ->
                when (call.category) {
                    Category.SONG -> songDeferred.await()
                    Category.ALBUM -> albumDeferred.await()
                    else -> BrowsePage(Snapshot(emptyList()), next = null, total = 0)
                }
            }
        }
        val controller = SearchUiController(
            browsePort = port,
            initialScope = scopeA1,
            coroutineScope = this,
        )

        val songJob = controller.submitSearch("竞态")
        runCurrent()
        assertNotNull(songJob)
        assertTrue(songJob!!.isActive)
        assertTrue(controller.state.value.listState is CatalogListUiState.Loading)

        // 在单曲请求挂起期间切换到专辑，旧请求必须被真实取消
        val albumJob = controller.selectCategory(Category.ALBUM)
        runCurrent()
        assertTrue(songJob.isCancelled)
        assertEquals(
            listOf(FakeBrowsePort.SearchCall("竞态", Category.SONG, 1)),
            port.cancelledSearchCalls,
        )
        assertNotNull(albumJob)
        assertTrue(albumJob!!.isActive)

        // 即使旧 Deferred 事后被完成，也不得污染专辑结果
        songDeferred.complete(
            BrowsePage(
                items = Snapshot(listOf(CatalogItem(Category.SONG, "999", "过期的单曲"))),
                next = 2,
                total = 99,
            ),
        )
        albumDeferred.complete(
            BrowsePage(
                items = Snapshot(listOf(CatalogItem(Category.ALBUM, "alb_mid_1", "目标专辑"))),
                next = null,
                total = 1,
            ),
        )
        advanceUntilIdle()

        assertEquals(Category.ALBUM, controller.state.value.selectedCategory)
        val content = controller.state.value.listState as CatalogListUiState.Content
        assertEquals(listOf("目标专辑"), content.items.map { it.title })
        assertNull(controller.state.value.nextPage)
        assertEquals(1, controller.state.value.total)
    }

    @Test
    fun collectionDetailLoadsTracksPaginatesRetriesAndSupportsTrackClick() = runTest {
        val singer = CatalogItem(Category.SINGER, "0025NhlN2yWrP4", "目标歌手")
        val port = FakeBrowsePort().apply {
            setSearchPage(
                query = "歌手名",
                category = Category.SINGER,
                page = 1,
                result = BrowsePage(Snapshot(listOf(singer)), next = null, total = 1),
            )
            // 首屏先注入错误，验证重试恢复
            setSongsError(
                collection = singer,
                offset = 0,
                error = IllegalStateException("detail_secret_error"),
            )
        }
        val clickedTracks = mutableListOf<CatalogRowItem>()
        val controller = SearchUiController(
            browsePort = port,
            initialScope = scopeA1,
            coroutineScope = this,
            onTrackClick = { clickedTracks.add(it) },
        )

        controller.selectCategory(Category.SINGER)
        controller.submitSearch("歌手名")
        advanceUntilIdle()
        val singerRow = (controller.state.value.listState as CatalogListUiState.Content).items.single()

        // 点击歌手进入二级曲目明细，验证首屏失败使用安全文案
        controller.onResultRowClick(singerRow)
        advanceUntilIdle()
        val failedDetail = controller.state.value.detail!!
        assertEquals(singer, failedDetail.collection)
        val detailError = failedDetail.listState as CatalogListUiState.Error
        assertEquals(SearchUiController.SAFE_DETAIL_ERROR_MESSAGE, detailError.message)
        assertFalse(detailError.message.contains("detail_secret_error"))

        // 恢复第 1 页并设第 2 页先失败，验证明细重试 + 分页游标推进 + 翻页失败重试
        port.setSongsPage(
            collection = singer,
            offset = 0,
            result = BrowsePage(
                items = Snapshot(listOf(Track(501L, "热门曲 1"), Track(502L, "热门曲 2"))),
                next = 2,
                total = 3,
            ),
        )
        port.setSongsError(
            collection = singer,
            offset = 2,
            error = RuntimeException("offset_2_failed"),
        )

        controller.retryDetail()
        advanceUntilIdle()
        val loadedDetail = controller.state.value.detail!!
        assertEquals(2, loadedDetail.nextOffset)
        assertEquals(3, loadedDetail.total)
        assertTrue(loadedDetail.canLoadMore)
        val page1Rows = (loadedDetail.listState as CatalogListUiState.Content).items
        assertEquals(listOf(501L, 502L), page1Rows.map { it.id })

        // 翻页失败保留前两首与 nextOffset=2
        controller.loadMoreDetail()
        advanceUntilIdle()
        val loadMoreFailed = controller.state.value.detail!!
        assertEquals(2, loadMoreFailed.nextOffset)
        assertEquals(SearchUiController.SAFE_LOAD_MORE_ERROR_MESSAGE, loadMoreFailed.loadMoreErrorMessage)
        assertEquals(
            listOf(501L, 502L),
            (loadMoreFailed.listState as CatalogListUiState.Content).items.map { it.id },
        )

        // 修复 offset=2 后重试加载更多
        port.setSongsPage(
            collection = singer,
            offset = 2,
            result = BrowsePage(
                items = Snapshot(listOf(Track(503L, "热门曲 3"))),
                next = null,
                total = 3,
            ),
        )
        controller.retryDetail()
        advanceUntilIdle()
        val fullDetail = controller.state.value.detail!!
        assertNull(fullDetail.nextOffset)
        assertFalse(fullDetail.canLoadMore)
        assertNull(fullDetail.loadMoreErrorMessage)
        val allTracks = (fullDetail.listState as CatalogListUiState.Content).items
        assertEquals(listOf(501L, 502L, 503L), allTracks.map { it.id })
        assertEquals(listOf("第 1 首", "第 2 首", "第 3 首"), allTracks.map { it.countLabel })

        // 点击二级明细中的单曲触发同代起播回调
        controller.onDetailTrackClick(allTracks[2])
        assertEquals(listOf(allTracks[2]), clickedTracks)

        // 退出二级明细后保留原搜索结果
        controller.closeDetail()
        assertNull(controller.state.value.detail)
        val preservedSearch = controller.state.value.listState as CatalogListUiState.Content
        assertEquals(listOf("目标歌手"), preservedSearch.items.map { it.title })
        assertEquals(
            listOf(
                FakeBrowsePort.SongsCall(singer, 0),
                FakeBrowsePort.SongsCall(singer, 0),
                FakeBrowsePort.SongsCall(singer, 2),
                FakeBrowsePort.SongsCall(singer, 2),
            ),
            port.songsCalls,
        )
    }

    @Test
    fun scopeChangeAndCloseCancelInFlightRequestsAndIsolateGenerations() = runTest {
        val pending = CompletableDeferred<BrowsePage<CatalogItem>>()
        val port = FakeBrowsePort().apply {
            searchHandler = { pending.await() }
        }
        val controller = SearchUiController(
            browsePort = port,
            initialScope = scopeA1,
            coroutineScope = this,
        )

        val inFlight = controller.submitSearch("切代")
        runCurrent()
        assertTrue(inFlight!!.isActive)

        // 切代立即取消旧任务并重置状态到新代次
        controller.onScopeChanged(scopeA2)
        runCurrent()
        assertTrue(inFlight.isCancelled)
        assertEquals(scopeA2, controller.state.value.activeScope)
        assertEquals("", controller.state.value.submittedQuery)
        assertTrue(controller.state.value.listState is CatalogListUiState.Empty)
        assertEquals(scopeA2, controller.state.value.listState.scope)

        // resolveScopedSearchUiState 同步屏蔽错代状态
        val shielded = resolveScopedSearchUiState(
            expectedScope = scopeA1,
            state = controller.state.value,
        )
        assertEquals(scopeA1, shielded.activeScope)
        assertEquals(scopeA1, shielded.listState.scope)
        assertNull(shielded.detail)

        // close() 同样取消在途请求
        val job2 = controller.submitSearch("关闭取消")
        runCurrent()
        assertTrue(job2!!.isActive)
        controller.close()
        runCurrent()
        assertTrue(job2.isCancelled)
    }
}
