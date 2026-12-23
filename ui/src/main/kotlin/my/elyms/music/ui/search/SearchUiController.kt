package my.elyms.music.ui.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.BrowsePort
import my.elyms.music.domain.CatalogItem
import my.elyms.music.domain.Category
import my.elyms.music.domain.Track
import my.elyms.music.ui.catalog.CatalogListUiState
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.ListFooterState

/**
 * 搜索页纯 Kotlin 状态控制器，消费 [BrowsePort.search] 与 [BrowsePort.songs]。
 *
 * 交互与并发口径：
 * - **主动提交模式**（不随每次按键自动请求）：仅在用户点击「搜索」或输入法 Search 提交时发起检索，
 *   避免高频匿名检索触发服务端过滤/限流；切类时若已有已提交关键词则自动重新检索。
 * - **切类取消旧请求**：切换 [Category]、重新提交搜索、清空或切代次时，立即取消旧协程任务并递增
 *   单调序列号，确保旧类或旧查询的延迟返回/异常绝不回写当前界面状态。
 * - **分页与失败重试**：翻页失败保留既有结果列表与下一页游标，重试沿用同一游标继续加载；
 *   首屏失败重试重新请求第 1 页 / offset 0。
 * - **安全文案**：捕获非取消异常后统一映射为固定中文提示，绝不回显原始异常信息。
 */
class SearchUiController(
    private val browsePort: BrowsePort,
    initialScope: AccountScope,
    private val coroutineScope: CoroutineScope,
    private val onTrackClick: ((CatalogRowItem) -> Unit)? = null,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
) : AutoCloseable {

    private val _state = MutableStateFlow(SearchUiState(activeScope = initialScope))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var searchRequestSeq: Long = 0L
    private var detailRequestSeq: Long = 0L

    private val loadedSearchItems = mutableListOf<CatalogItem>()
    private val resultItemsByKey = mutableMapOf<String, CatalogItem>()
    private val loadedDetailTracks = mutableListOf<Track>()

    /** 更新搜索框文本（主动提交模式，不直接发起网络请求）。 */
    fun onQueryChange(newQuery: String) {
        _state.value = _state.value.copy(query = newQuery)
    }

    /** 清空输入与当前结果，取消在途搜索与二级明细请求。 */
    fun clearQuery() {
        cancelSearch()
        cancelDetail()
        loadedSearchItems.clear()
        resultItemsByKey.clear()
        loadedDetailTracks.clear()
        val scope = _state.value.activeScope
        _state.value = _state.value.copy(
            query = "",
            submittedQuery = "",
            listState = CatalogListUiState.Empty(
                scope = scope,
                message = SearchUiState.DEFAULT_IDLE_MESSAGE,
            ),
            nextPage = null,
            total = null,
            isLoadingMore = false,
            loadMoreErrorMessage = null,
            detail = null,
        )
    }

    /**
     * 主动提交搜索。空白关键词不发起网络请求并回到初始提示态。
     */
    fun submitSearch(overrideQuery: String? = null): Job? {
        val raw = overrideQuery ?: _state.value.query
        val trimmed = raw.trim()
        cancelSearch()
        cancelDetail()
        loadedSearchItems.clear()
        resultItemsByKey.clear()
        loadedDetailTracks.clear()

        val current = _state.value
        if (trimmed.isEmpty()) {
            _state.value = current.copy(
                query = raw,
                submittedQuery = "",
                listState = CatalogListUiState.Empty(
                    scope = current.activeScope,
                    message = SearchUiState.DEFAULT_IDLE_MESSAGE,
                ),
                nextPage = null,
                total = null,
                isLoadingMore = false,
                loadMoreErrorMessage = null,
                detail = null,
            )
            return null
        }

        _state.value = current.copy(
            query = raw,
            submittedQuery = trimmed,
            detail = null,
        )
        return launchFirstSearchPage(
            targetScope = current.activeScope,
            query = trimmed,
            category = current.selectedCategory,
        )
    }

    /**
     * 切换搜索分类。立即取消旧分类在途请求与二级明细；若已有已提交关键词则自动检索新分类第 1 页。
     */
    fun selectCategory(category: Category): Job? {
        val current = _state.value
        if (current.selectedCategory == category && current.detail == null) {
            return null
        }
        cancelSearch()
        cancelDetail()
        loadedSearchItems.clear()
        resultItemsByKey.clear()
        loadedDetailTracks.clear()

        val scope = current.activeScope
        if (current.submittedQuery.isBlank()) {
            _state.value = current.copy(
                selectedCategory = category,
                listState = CatalogListUiState.Empty(
                    scope = scope,
                    message = SearchUiState.DEFAULT_IDLE_MESSAGE,
                ),
                nextPage = null,
                total = null,
                isLoadingMore = false,
                loadMoreErrorMessage = null,
                detail = null,
            )
            return null
        }

        _state.value = current.copy(
            selectedCategory = category,
            detail = null,
        )
        return launchFirstSearchPage(
            targetScope = scope,
            query = current.submittedQuery,
            category = category,
        )
    }

    /** 加载当前搜索分类的下一页结果。 */
    fun loadMore(): Job? {
        val current = _state.value
        val targetPage = current.nextPage ?: return null
        if (current.submittedQuery.isBlank() ||
            current.isLoadingMore ||
            current.listState !is CatalogListUiState.Content
        ) {
            return null
        }

        val targetScope = current.activeScope
        val targetQuery = current.submittedQuery
        val targetCategory = current.selectedCategory
        val requestSeq = ++searchRequestSeq
        searchJob?.cancel()

        _state.value = current.copy(
            listState = current.listState.copy(footerState = ListFooterState.LoadingMore),
            isLoadingMore = true,
            loadMoreErrorMessage = null,
        )

        val job = coroutineScope.launch {
            try {
                val page = browsePort.search(
                    query = targetQuery,
                    category = targetCategory,
                    page = targetPage,
                )
                if (!isCurrentSearchRequest(targetScope, targetQuery, targetCategory, requestSeq)) {
                    return@launch
                }
                loadedSearchItems.addAll(page.items)
                val rows = rebuildSearchRows(targetScope, loadedSearchItems)
                val latest = _state.value
                _state.value = latest.copy(
                    listState = CatalogListUiState.Content(
                        scope = targetScope,
                        capturedAtMs = nowMsProvider(),
                        items = rows,
                        footerState = ListFooterState.AllLoaded,
                    ),
                    nextPage = page.next,
                    total = page.total ?: latest.total,
                    isLoadingMore = false,
                    loadMoreErrorMessage = null,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (!isCurrentSearchRequest(targetScope, targetQuery, targetCategory, requestSeq)) {
                    return@launch
                }
                val latest = _state.value
                val preserved = latest.listState as? CatalogListUiState.Content<CatalogRowItem>
                    ?: return@launch
                _state.value = latest.copy(
                    listState = preserved.copy(footerState = ListFooterState.AllLoaded),
                    nextPage = targetPage,
                    isLoadingMore = false,
                    loadMoreErrorMessage = SAFE_LOAD_MORE_ERROR_MESSAGE,
                )
            }
        }
        searchJob = job
        return job
    }

    /** 搜索首屏失败或加载更多失败时的重试入口。 */
    fun retrySearch(): Job? {
        val current = _state.value
        if (current.submittedQuery.isBlank()) return null
        return when {
            current.listState is CatalogListUiState.Error -> launchFirstSearchPage(
                targetScope = current.activeScope,
                query = current.submittedQuery,
                category = current.selectedCategory,
            )

            current.loadMoreErrorMessage != null && current.nextPage != null -> loadMore()
            else -> null
        }
    }

    /**
     * 处理搜索结果行点击：
     * - 单曲直接回调 [onTrackClick] 走同代起播链；
     * - 歌手 / 专辑 / 歌单进入二级曲目明细并加载曲目。
     */
    fun onResultRowClick(row: CatalogRowItem): Job? {
        val current = _state.value
        if (current.selectedCategory == Category.SONG) {
            if (row.id > 0L) {
                onTrackClick?.invoke(row)
            }
            return null
        }
        val collection = resultItemsByKey[row.itemKey] ?: return null
        return openCollection(collection)
    }

    /** 打开歌手 / 专辑 / 歌单二级曲目明细并加载首页曲目（offset = 0）。 */
    fun openCollection(collection: CatalogItem): Job? {
        if (collection.category == Category.SONG || collection.key.isBlank()) {
            return null
        }
        cancelDetail()
        loadedDetailTracks.clear()
        val targetScope = _state.value.activeScope
        return launchFirstDetailPage(targetScope, collection)
    }

    /** 加载二级曲目明细的下一页（按 [SearchCollectionDetailUiState.nextOffset] 推进）。 */
    fun loadMoreDetail(): Job? {
        val current = _state.value
        val detail = current.detail ?: return null
        val targetOffset = detail.nextOffset ?: return null
        if (detail.isLoadingMore || detail.listState !is CatalogListUiState.Content) {
            return null
        }

        val targetScope = current.activeScope
        val collection = detail.collection
        val requestSeq = ++detailRequestSeq
        detailJob?.cancel()

        _state.value = current.copy(
            detail = detail.copy(
                listState = detail.listState.copy(footerState = ListFooterState.LoadingMore),
                isLoadingMore = true,
                loadMoreErrorMessage = null,
            ),
        )

        val job = coroutineScope.launch {
            try {
                val page = browsePort.songs(collection = collection, offset = targetOffset)
                if (!isCurrentDetailRequest(targetScope, collection, requestSeq)) {
                    return@launch
                }
                loadedDetailTracks.addAll(page.items)
                val latest = _state.value
                val latestDetail = latest.detail ?: return@launch
                val mapped = mapSearchDetailTracks(
                    scope = targetScope,
                    collection = collection,
                    tracks = loadedDetailTracks,
                    capturedAtMs = nowMsProvider(),
                    footerState = ListFooterState.AllLoaded,
                )
                _state.value = latest.copy(
                    detail = latestDetail.copy(
                        listState = mapped,
                        nextOffset = page.next,
                        total = page.total ?: latestDetail.total,
                        isLoadingMore = false,
                        loadMoreErrorMessage = null,
                    ),
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (!isCurrentDetailRequest(targetScope, collection, requestSeq)) {
                    return@launch
                }
                val latest = _state.value
                val latestDetail = latest.detail ?: return@launch
                val preserved = latestDetail.listState as? CatalogListUiState.Content<CatalogRowItem>
                    ?: return@launch
                _state.value = latest.copy(
                    detail = latestDetail.copy(
                        listState = preserved.copy(footerState = ListFooterState.AllLoaded),
                        nextOffset = targetOffset,
                        isLoadingMore = false,
                        loadMoreErrorMessage = SAFE_LOAD_MORE_ERROR_MESSAGE,
                    ),
                )
            }
        }
        detailJob = job
        return job
    }

    /** 二级曲目首屏失败或加载更多失败时的重试入口。 */
    fun retryDetail(): Job? {
        val current = _state.value
        val detail = current.detail ?: return null
        return when {
            detail.listState is CatalogListUiState.Error ->
                launchFirstDetailPage(current.activeScope, detail.collection)

            detail.loadMoreErrorMessage != null && detail.nextOffset != null -> loadMoreDetail()
            else -> null
        }
    }

    /** 处理二级曲目明细中的单曲点击，走同代 [onTrackClick] 起播链。 */
    fun onDetailTrackClick(row: CatalogRowItem) {
        if (row.id > 0L) {
            onTrackClick?.invoke(row)
        }
    }

    /** 退出二级曲目明细，取消在途明细请求并保留原搜索结果。 */
    fun closeDetail() {
        cancelDetail()
        loadedDetailTracks.clear()
        _state.value = _state.value.copy(detail = null)
    }

    /** 切号/换代时立即取消旧请求并重置状态。 */
    fun onScopeChanged(newScope: AccountScope) {
        if (_state.value.activeScope == newScope) return
        cancelSearch()
        cancelDetail()
        loadedSearchItems.clear()
        resultItemsByKey.clear()
        loadedDetailTracks.clear()
        _state.value = SearchUiState(activeScope = newScope)
    }

    override fun close() {
        cancelSearch()
        cancelDetail()
    }

    private fun launchFirstSearchPage(
        targetScope: AccountScope,
        query: String,
        category: Category,
    ): Job {
        val requestSeq = ++searchRequestSeq
        searchJob?.cancel()
        loadedSearchItems.clear()
        resultItemsByKey.clear()

        _state.value = _state.value.copy(
            activeScope = targetScope,
            submittedQuery = query,
            selectedCategory = category,
            listState = CatalogListUiState.Loading(targetScope),
            nextPage = null,
            total = null,
            isLoadingMore = false,
            loadMoreErrorMessage = null,
            detail = null,
        )

        val job = coroutineScope.launch {
            try {
                val page = browsePort.search(query = query, category = category, page = 1)
                if (!isCurrentSearchRequest(targetScope, query, category, requestSeq)) {
                    return@launch
                }
                loadedSearchItems.clear()
                loadedSearchItems.addAll(page.items)
                val nextListState = if (loadedSearchItems.isEmpty()) {
                    resultItemsByKey.clear()
                    CatalogListUiState.Empty(
                        scope = targetScope,
                        message = emptySearchMessage(category),
                    )
                } else {
                    val rows = rebuildSearchRows(targetScope, loadedSearchItems)
                    CatalogListUiState.Content(
                        scope = targetScope,
                        capturedAtMs = nowMsProvider(),
                        items = rows,
                        footerState = ListFooterState.AllLoaded,
                    )
                }
                _state.value = _state.value.copy(
                    listState = nextListState,
                    nextPage = if (loadedSearchItems.isEmpty()) null else page.next,
                    total = page.total,
                    isLoadingMore = false,
                    loadMoreErrorMessage = null,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (!isCurrentSearchRequest(targetScope, query, category, requestSeq)) {
                    return@launch
                }
                _state.value = _state.value.copy(
                    listState = CatalogListUiState.Error(
                        scope = targetScope,
                        message = SAFE_SEARCH_ERROR_MESSAGE,
                    ),
                    nextPage = null,
                    isLoadingMore = false,
                    loadMoreErrorMessage = null,
                )
            }
        }
        searchJob = job
        return job
    }

    private fun launchFirstDetailPage(
        targetScope: AccountScope,
        collection: CatalogItem,
    ): Job {
        val requestSeq = ++detailRequestSeq
        detailJob?.cancel()
        loadedDetailTracks.clear()

        _state.value = _state.value.copy(
            detail = SearchCollectionDetailUiState(
                collection = collection,
                listState = CatalogListUiState.Loading(targetScope),
            ),
        )

        val job = coroutineScope.launch {
            try {
                val page = browsePort.songs(collection = collection, offset = 0)
                if (!isCurrentDetailRequest(targetScope, collection, requestSeq)) {
                    return@launch
                }
                loadedDetailTracks.clear()
                loadedDetailTracks.addAll(page.items)
                val mapped = mapSearchDetailTracks(
                    scope = targetScope,
                    collection = collection,
                    tracks = loadedDetailTracks,
                    capturedAtMs = nowMsProvider(),
                    footerState = ListFooterState.AllLoaded,
                )
                val latest = _state.value
                val latestDetail = latest.detail ?: return@launch
                _state.value = latest.copy(
                    detail = latestDetail.copy(
                        listState = mapped,
                        nextOffset = if (loadedDetailTracks.isEmpty()) null else page.next,
                        total = page.total,
                        isLoadingMore = false,
                        loadMoreErrorMessage = null,
                    ),
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (!isCurrentDetailRequest(targetScope, collection, requestSeq)) {
                    return@launch
                }
                val latest = _state.value
                val latestDetail = latest.detail ?: return@launch
                _state.value = latest.copy(
                    detail = latestDetail.copy(
                        listState = CatalogListUiState.Error(
                            scope = targetScope,
                            message = SAFE_DETAIL_ERROR_MESSAGE,
                        ),
                        nextOffset = null,
                        isLoadingMore = false,
                        loadMoreErrorMessage = null,
                    ),
                )
            }
        }
        detailJob = job
        return job
    }

    private fun rebuildSearchRows(
        scope: AccountScope,
        items: List<CatalogItem>,
    ): List<CatalogRowItem> {
        resultItemsByKey.clear()
        return items.mapIndexed { index, item ->
            val row = mapSearchItemToRow(scope = scope, index = index, item = item)
            resultItemsByKey[row.itemKey] = item
            row
        }
    }

    private fun isCurrentSearchRequest(
        targetScope: AccountScope,
        query: String,
        category: Category,
        requestSeq: Long,
    ): Boolean {
        val current = _state.value
        return searchRequestSeq == requestSeq &&
            current.activeScope == targetScope &&
            current.submittedQuery == query &&
            current.selectedCategory == category
    }

    private fun isCurrentDetailRequest(
        targetScope: AccountScope,
        collection: CatalogItem,
        requestSeq: Long,
    ): Boolean {
        val current = _state.value
        return detailRequestSeq == requestSeq &&
            current.activeScope == targetScope &&
            current.detail?.collection == collection
    }

    private fun cancelSearch() {
        searchRequestSeq++
        searchJob?.cancel()
        searchJob = null
    }

    private fun cancelDetail() {
        detailRequestSeq++
        detailJob?.cancel()
        detailJob = null
    }

    companion object {
        const val SAFE_SEARCH_ERROR_MESSAGE = "搜索失败，请重试"
        const val SAFE_LOAD_MORE_ERROR_MESSAGE = "加载更多失败，请重试"
        const val SAFE_DETAIL_ERROR_MESSAGE = "曲目列表加载失败，请重试"
    }
}
