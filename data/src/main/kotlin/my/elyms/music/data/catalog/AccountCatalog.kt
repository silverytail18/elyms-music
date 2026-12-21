package my.elyms.music.data.catalog

import java.io.IOException
import kotlinx.serialization.SerializationException
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.*

internal data class PageSpec(val size: Int = 50, val offset: Int = 0) {
    init { require(size > 0 && offset >= 0) }
}

// Account-side capability resolves both wire identifiers for the current generation.
internal data class CatalogOwner(val scope: AccountScope, val uin: String, val encryptedUin: String)
internal class ScopedReply<T>(
    val scope: AccountScope, val response: Response<T>?,
    val signals: Set<Signal> = emptySet(), val offset: Int = 0
)

internal interface CatalogGateway {
    fun current(): CatalogOwner?
    suspend fun playlists(scope: AccountScope, request: Request<Owner>): ScopedReply<Playlists>
    suspend fun tracks(scope: AccountScope, request: Request<Page>): ScopedReply<Tracks>
}

internal class CatalogFailure(val kind: ResultKind) : Exception()

private fun ensurePage(valid: Boolean) {
    if (!valid) throw CatalogFailure(ResultKind.NeedsReview)
}

internal class AccountCatalog(
    private val gateway: CatalogGateway,
    private val pageSize: Int = 50,
    private val now: () -> Long = System::currentTimeMillis
) : CatalogPort {
    private fun owner(scope: AccountScope): CatalogOwner =
        gateway.current()?.takeIf { it.scope == scope } ?: throw CatalogFailure(ResultKind.NeedsReview)

    private suspend fun <T : Any> read(
        owner: CatalogOwner, operation: Operation, offset: Int,
        fetch: suspend () -> ScopedReply<T>
    ): T {
        fun accept(layer: Layer, code: Int?, signals: Set<Signal> = emptySet()) {
            val result = classify(operation, layer, code, signals)
            if (result.stopAutomatic) throw CatalogFailure(result)
        }
        ensurePage(gateway.current() == owner)
        val reply = try {
            fetch()
        } catch (_: IOException) {
            throw CatalogFailure(classify(operation, Layer.TRANSPORT, null, setOf(Signal.NETWORK)))
        } catch (_: SerializationException) {
            throw CatalogFailure(classify(operation, Layer.ENVELOPE, null))
        }
        accept(Layer.ENVELOPE, reply.response?.code, reply.signals)
        ensurePage(reply.scope == owner.scope && reply.offset == offset && gateway.current() == owner)
        val call = reply.response?.req_0
        accept(Layer.CALL, call?.code)
        val data = call?.data ?: throw CatalogFailure(ResultKind.SchemaChanged)
        if (data is Tracks) {
            accept(Layer.DATA, data.code)
            accept(Layer.DATA, data.subcode)
        }
        return data
    }

    private fun <T> capture(owner: CatalogOwner, items: List<T>): Library<T> {
        val snapshot = Library(owner.scope, now(), Snapshot(items))
        ensurePage(gateway.current() == owner)
        return snapshot
    }

    override suspend fun playlists(scope: AccountScope): Library<Playlist> {
        val account = owner(scope)
        val lists = read(account, Operation.PLAYLISTS, 0) {
            gateway.playlists(scope, Requests.playlists(account.uin))
        }
        // T02 has no verified continuation parameter for this endpoint.
        ensurePage(lists.bFinish && lists.total == lists.v_playlist.size)
        return capture(account, lists.v_playlist.map {
            ensurePage(it.uin == null || it.uin == account.uin)
            ensurePage(it.creator == null || it.creator.musicid.toString() == account.uin)
            val count = it.songnum ?: throw CatalogFailure(ResultKind.SchemaChanged)
            ensurePage(count >= 0)
            Playlist(it.id, it.title, count)
        })
    }

    override suspend fun liked(scope: AccountScope) = collect(owner(scope), null)

    override suspend fun tracks(scope: AccountScope, playlistId: Long) = collect(owner(scope), playlistId)

    private suspend fun collect(account: CatalogOwner, id: Long?): Library<Track> {
        val items = mutableListOf<Track>()
        var cursor = PageSpec(pageSize)
        var total: Int? = null
        var directory: Long? = id
        while (true) {
            val request = if (id == null)
                Requests.liked(account.encryptedUin, cursor.offset, cursor.size)
            else Requests.detail(id, cursor.offset, cursor.size)
            val page = read(account, Operation.DETAIL, cursor.offset) {
                gateway.tracks(account.scope, request)
            }
            val info = page.dirinfo
            ensurePage(directory == null || directory == info.id)
            ensurePage(id != null || info.dirid == 201)
            ensurePage(info.uin == null || info.uin == account.uin)
            ensurePage(info.creator == null || info.creator.musicid.toString() == account.uin)
            ensurePage(total == null || total == page.total_song_num)
            ensurePage(page.songlist.size <= cursor.size && page.validPage(cursor.offset))
            directory = info.id
            total = page.total_song_num
            page.songlist.mapTo(items) { Track(it.id, it.title) }
            if (page.hasmore == 0) return capture(account, items)
            cursor = cursor.copy(offset = items.size)
        }
    }
}
