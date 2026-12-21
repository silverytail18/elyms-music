package my.elyms.music.data.catalog

import kotlinx.serialization.json.*
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.*

private fun JsonObject.value(vararg names: String) = names.firstNotNullOfOrNull {
    (get(it) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
} ?: invalid()

private fun JsonObject.number(name: String) = value(name).toIntOrNull() ?: invalid()
private fun JsonObject.child(key: String) = get(key) as? JsonObject ?: invalid()
private fun JsonObject.rows(key: String) = (get(key) as? JsonArray)?.map { it.jsonObject } ?: invalid()

private fun JsonObject.item(type: Category): CatalogItem {
    val key = when (type) {
        Category.SINGER -> value("mid", "singerMID", "singerMid", "singer_mid")
        Category.ALBUM -> value("mid", "albumMID", "albumMid", "albummid")
        Category.SONG -> value("id")
        Category.PLAYLIST -> value("tid", "dissid", "id")
    }
    return CatalogItem(type, key, value("title", "name", "dissname", "singerName", "albumName"))
}

fun publicCatalog(): BrowsePort = MusicuBrowse(AnonymousPost)

internal class MusicuBrowse(private val post: Post) : BrowsePort {
    override suspend fun recommendations(offset: Int) = checked {
        require(offset >= 0)
        val result = post.data(Call("music.playlist.PlaylistSquare", "GetRecommendFeed",
            mapOf("From" to offset, "Size" to 20)).body(), Operation.DETAIL)
        val items = result.rows("List").map { it.child("Playlist").child("basic").item(Category.PLAYLIST) }
        val more = result["HasMore"]?.jsonPrimitive?.booleanOrNull ?: invalid()
        BrowsePage(Snapshot(items), if (more) advance(offset, items.size) else null)
    }

    override suspend fun search(query: String, category: Category, page: Int) = checked {
        require(page > 0 && query.isNotBlank())
        val (type, key) = when (category) {
            // Anonymous type 7 returns song rows and can also match lyrics (S2 §5).
            Category.SONG -> 7 to "item_song"
            Category.SINGER -> 1 to "singer"
            Category.ALBUM -> 2 to "item_album"
            Category.PLAYLIST -> 3 to "item_songlist"
        }
        val args = buildJsonObject {
            put("query", query)
            put("search_type", type)
            put("page_num", page)
            put("num_per_page", 10)
            put("highlight", false)
            put("grp", true)
            put("searchid", java.security.SecureRandom().nextLong().ushr(4).toString())
        }
        val call = Call("music.search.SearchCgiService", "DoSearchForQQMusicMobile", args)
        val result = post.data(call.body(ct = 11), Operation.SEARCH)
        val meta = result.child("meta")
        val next = meta.number("nextpage").takeUnless { it == -1 }
        val total = meta.number("sum")
        val items = result.child("body").rows(key).map { it.item(category) }
        // Negative is_filter accompanied silent empty pages even with all three codes zero.
        if (items.isEmpty() && "is_filter" in meta && meta.number("is_filter") < 0)
            throw CatalogFailure(ResultKind.ObservedUnknown)
        if (meta.number("curpage") != page || total < 0 ||
            next != null && (next <= page || items.isEmpty())) invalid()
        BrowsePage(Snapshot(items), next, total)
    }

    override suspend fun songs(collection: CatalogItem, offset: Int) = checked {
        require(offset >= 0 && collection.key.isNotBlank())
        val key = collection.key
        if (collection.category == Category.PLAYLIST) {
            val id = key.toLongOrNull()?.takeIf { it > 0 } ?: invalid()
            val data = post.data(Requests.detail(id, offset, 50).req_0.body(), Operation.DETAIL)
            val page = wire.decodeFromJsonElement<Tracks>(data)
            checkCode(Operation.DETAIL, Layer.DATA, page.subcode)
            if (page.dirinfo.id != id || !page.validPage(offset)) invalid()
            tracks(page.songlist, offset, page.total_song_num)
        } else {
            val singer = collection.category == Category.SINGER
            require(singer || collection.category == Category.ALBUM)
            val field = if (singer) "singerMid" else "albumMid"
            val args = buildJsonObject {
                put(field, key)
                put("begin", offset)
                put(if (singer) "number" else "num", 30)
                if (singer) put("order", 1)
            }
            val call = if (singer) Call("musichall.song_list_server", "GetSingerSongList", args)
                else Call("music.musichallAlbum.AlbumSongList", "GetAlbumSongList", args)
            val data = post.data(call.body(), Operation.DETAIL)
            if (data.value(field) != key) invalid()
            tracks(data.rows("songList").map { wire.decodeFromJsonElement<Song>(it.child("songInfo")) },
                offset, data.number("totalNum"))
        }
    }

    private fun advance(offset: Int, size: Int): Int {
        if (size == 0 || offset > Int.MAX_VALUE - size) invalid()
        return offset + size
    }

    private fun tracks(songs: List<Song>, offset: Int, total: Int): BrowsePage<Track> {
        if (offset.toLong() + songs.size > total) invalid()
        val next = if (offset + songs.size < total) advance(offset, songs.size) else null
        return BrowsePage(Snapshot(songs.map { Track(it.id, it.title) }), next, total)
    }
}

// Only account supplies the generation-bound transport. Never send personal requests anonymously.
internal class PersonalGateway(
    private val owner: () -> CatalogOwner?,
    private val authorized: (AccountScope) -> Post
) : CatalogGateway {
    override fun current() = owner()

    override suspend fun playlists(scope: AccountScope, request: Request<Owner>) =
        ScopedReply(scope, wire.decodeFromString<Response<Playlists>>(authorized(scope).send(request.req_0.body())))

    override suspend fun tracks(scope: AccountScope, request: Request<Page>) =
        ScopedReply(scope, wire.decodeFromString<Response<Tracks>>(authorized(scope).send(request.req_0.body())),
            offset = request.req_0.param.song_begin)
}

fun musicCatalog(personal: CatalogPort): MusicCatalog =
    object : MusicCatalog, CatalogPort by personal, BrowsePort by publicCatalog() {}

internal fun musicCatalog(owner: () -> CatalogOwner?, authorized: (AccountScope) -> Post): MusicCatalog =
    musicCatalog(AccountCatalog(PersonalGateway(owner, authorized)))
