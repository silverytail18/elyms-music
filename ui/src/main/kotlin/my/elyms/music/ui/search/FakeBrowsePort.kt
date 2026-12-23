package my.elyms.music.ui.search

import kotlinx.coroutines.CancellationException
import my.elyms.music.domain.BrowsePage
import my.elyms.music.domain.BrowsePort
import my.elyms.music.domain.CatalogItem
import my.elyms.music.domain.Category
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.Track

/**
 * 内存版 [BrowsePort] 替身，供搜索页单测与预览使用。
 * 支持按 (query, category, page) 与 (collection, offset) 预设分页响应、注入失败与自定义挂起处理器。
 */
class FakeBrowsePort : BrowsePort {

    data class SearchCall(val query: String, val category: Category, val page: Int)
    data class SongsCall(val collection: CatalogItem, val offset: Int)

    private val recommendationPages = mutableMapOf<Int, BrowsePage<CatalogItem>>()
    private val searchPages = mutableMapOf<SearchCall, BrowsePage<CatalogItem>>()
    private val searchErrors = mutableMapOf<SearchCall, Throwable>()
    private val songsPages = mutableMapOf<SongsCall, BrowsePage<Track>>()
    private val songsErrors = mutableMapOf<SongsCall, Throwable>()

    private val _searchCalls = mutableListOf<SearchCall>()
    val searchCalls: List<SearchCall> get() = _searchCalls.toList()

    private val _songsCalls = mutableListOf<SongsCall>()
    val songsCalls: List<SongsCall> get() = _songsCalls.toList()

    private val _cancelledSearchCalls = mutableListOf<SearchCall>()
    val cancelledSearchCalls: List<SearchCall> get() = _cancelledSearchCalls.toList()

    private val _cancelledSongsCalls = mutableListOf<SongsCall>()
    val cancelledSongsCalls: List<SongsCall> get() = _cancelledSongsCalls.toList()

    var searchHandler: (suspend (SearchCall) -> BrowsePage<CatalogItem>)? = null
    var songsHandler: (suspend (SongsCall) -> BrowsePage<Track>)? = null

    fun setRecommendations(offset: Int, page: BrowsePage<CatalogItem>) {
        recommendationPages[offset] = page
    }

    fun setSearchPage(
        query: String,
        category: Category,
        page: Int,
        result: BrowsePage<CatalogItem>,
    ) {
        val key = SearchCall(query, category, page)
        searchErrors.remove(key)
        searchPages[key] = result
    }

    fun setSearchError(
        query: String,
        category: Category,
        page: Int,
        error: Throwable,
    ) {
        searchErrors[SearchCall(query, category, page)] = error
    }

    fun clearSearchError(query: String, category: Category, page: Int) {
        searchErrors.remove(SearchCall(query, category, page))
    }

    fun setSongsPage(
        collection: CatalogItem,
        offset: Int,
        result: BrowsePage<Track>,
    ) {
        val key = SongsCall(collection, offset)
        songsErrors.remove(key)
        songsPages[key] = result
    }

    fun setSongsError(
        collection: CatalogItem,
        offset: Int,
        error: Throwable,
    ) {
        songsErrors[SongsCall(collection, offset)] = error
    }

    fun clearSongsError(collection: CatalogItem, offset: Int) {
        songsErrors.remove(SongsCall(collection, offset))
    }

    override suspend fun recommendations(offset: Int): BrowsePage<CatalogItem> =
        recommendationPages[offset] ?: BrowsePage(Snapshot(emptyList()), next = null, total = 0)

    override suspend fun search(
        query: String,
        category: Category,
        page: Int,
    ): BrowsePage<CatalogItem> {
        val call = SearchCall(query, category, page)
        _searchCalls.add(call)
        try {
            searchHandler?.let { handler ->
                return handler(call)
            }
            searchErrors[call]?.let { throw it }
            return searchPages[call] ?: BrowsePage(Snapshot(emptyList()), next = null, total = 0)
        } catch (ce: CancellationException) {
            _cancelledSearchCalls.add(call)
            throw ce
        }
    }

    override suspend fun songs(collection: CatalogItem, offset: Int): BrowsePage<Track> {
        val call = SongsCall(collection, offset)
        _songsCalls.add(call)
        try {
            songsHandler?.let { handler ->
                return handler(call)
            }
            songsErrors[call]?.let { throw it }
            return songsPages[call] ?: BrowsePage(Snapshot(emptyList()), next = null, total = 0)
        } catch (ce: CancellationException) {
            _cancelledSongsCalls.add(call)
            throw ce
        }
    }

    companion object {
        fun sample(): FakeBrowsePort = FakeBrowsePort().apply {
            val singer = CatalogItem(Category.SINGER, "singer_mid_01", "示例歌手")
            val album = CatalogItem(Category.ALBUM, "album_mid_01", "示例专辑")
            val playlist = CatalogItem(Category.PLAYLIST, "5001", "示例歌单")
            setSearchPage(
                query = "夜曲",
                category = Category.SONG,
                page = 1,
                result = BrowsePage(
                    items = Snapshot(
                        listOf(
                            CatalogItem(Category.SONG, "1001", "夜曲"),
                            CatalogItem(Category.SONG, "1002", "夜的第七章"),
                        ),
                    ),
                    next = null,
                    total = 2,
                ),
            )
            setSearchPage(
                query = "夜曲",
                category = Category.SINGER,
                page = 1,
                result = BrowsePage(Snapshot(listOf(singer)), next = null, total = 1),
            )
            setSearchPage(
                query = "夜曲",
                category = Category.ALBUM,
                page = 1,
                result = BrowsePage(Snapshot(listOf(album)), next = null, total = 1),
            )
            setSearchPage(
                query = "夜曲",
                category = Category.PLAYLIST,
                page = 1,
                result = BrowsePage(Snapshot(listOf(playlist)), next = null, total = 1),
            )
            setSongsPage(
                collection = singer,
                offset = 0,
                result = BrowsePage(
                    items = Snapshot(listOf(Track(2001L, "歌手热门曲目 1"))),
                    next = null,
                    total = 1,
                ),
            )
            setSongsPage(
                collection = album,
                offset = 0,
                result = BrowsePage(
                    items = Snapshot(listOf(Track(3001L, "专辑曲目 1"))),
                    next = null,
                    total = 1,
                ),
            )
            setSongsPage(
                collection = playlist,
                offset = 0,
                result = BrowsePage(
                    items = Snapshot(listOf(Track(4001L, "歌单曲目 1"))),
                    next = null,
                    total = 1,
                ),
            )
        }
    }
}
