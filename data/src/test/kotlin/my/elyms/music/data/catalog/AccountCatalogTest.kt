package my.elyms.music.data.catalog

import java.io.IOException
import kotlinx.coroutines.test.runTest
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Test

private val account = AccountScope("demo", 3)
private val other = account.copy(generation = 4)

private fun page(ids: List<Int>, total: Int, more: Int, owner: Int = 7, code: Int = 0): String {
    val songs = ids.joinToString(",") { """{"id":$it,"mid":"m$it","title":"t$it"}""" }
    return """{"code":0,"req_0":{"code":0,"data":{
        "dirinfo":{"id":1,"dirid":201,"title":"x","creator":{"musicid":$owner}},
        "songlist":[$songs],"songlist_size":${ids.size},"hasmore":$more,
        "total_song_num":$total,"subcode":$code,"future":true}}}"""
}

private class FakeCatalogGateway : CatalogGateway {
    var active = CatalogOwner(account, "7", "demo-owner")
    override fun current() = active
    var lists = """{"code":0,"req_0":{"code":0,"data":{"total":1,"bFinish":true,
        "v_playlist":[{"tid":1,"dirId":2,"dirName":"x","songNum":3,"uin":"7"}]}}}"""
    val requests = mutableListOf<Page>()
    var scopeAt: (Int) -> AccountScope = { account }
    var signals = emptySet<Signal>()
    var responseAt: (Int) -> String = {
        if (it == 0) page(listOf(3, 4), 3, 1) else page(listOf(3), 3, 0)
    }

    override suspend fun playlists(scope: AccountScope, request: Request<Owner>): ScopedReply<Playlists> {
        assertEquals("7", request.req_0.param.uin)
        return ScopedReply(scopeAt(0), wire.decodeFromString<Response<Playlists>>(lists), signals)
    }

    override suspend fun tracks(scope: AccountScope, request: Request<Page>): ScopedReply<Tracks> {
        val cursor = request.req_0.param
        requests.add(cursor)
        val offset = cursor.song_begin
        return ScopedReply(scopeAt(offset), wire.decodeFromString<Response<Tracks>>(responseAt(offset)),
            signals, offset)
    }
}

class AccountCatalogTest {
    private val gateway = FakeCatalogGateway()
    private val catalog = AccountCatalog(gateway, 2) { 123L }

    private suspend fun expect(kind: ResultKind, read: suspend () -> Unit) {
        try {
            read()
            fail("expected rejection")
        } catch (e: CatalogFailure) {
            assertEquals(kind, e.kind)
        }
    }

    @Test fun exactMaxCreatorMatchesAndOverflowIsSchemaChanged() = runTest {
        val max = Long.MAX_VALUE.toString()
        gateway.active = gateway.active.copy(uin = max)
        fun response(token: String) = page(emptyList(), 0, 0)
            .replace(""""musicid":7""", """"musicid":$token""")
        gateway.responseAt = { response(max) }
        assertTrue(catalog.liked(account).items.isEmpty())
        for (bad in listOf("9223372036854775808", "\"9223372036854775808\"")) {
            gateway.responseAt = { response(bad) }
            expect(ResultKind.SchemaChanged) { catalog.liked(account) }
        }
    }

    @Test fun mapsSnapshotsAndPreservesOrderAndDuplicates() = runTest {
        val lists = catalog.playlists(account)
        assertEquals(Playlist(1, "x", 3), lists.items.single())
        val liked = catalog.liked(account)
        assertEquals(account, liked.scope)
        assertEquals(123L, liked.capturedAtMs)
        assertEquals(listOf(Track(3, "t3"), Track(4, "t4"), Track(3, "t3")), liked.items)
        assertEquals(listOf(0, 2), gateway.requests.map { it.song_begin })
        assertTrue(gateway.requests.all { it.song_num == 2 && it.enc_host_uin == "demo-owner" })
        assertEquals(liked, catalog.tracks(account, 1))
        assertEquals(1L, gateway.requests.last().disstid)
    }

    @Test fun emptyAndShortPagesUseActualCursor() = runTest {
        gateway.responseAt = { page(emptyList(), 0, 0) }
        assertTrue(catalog.liked(account).items.isEmpty())
        gateway.responseAt = { page(listOf(3), 2, if (it == 0) 1 else 0) }
        assertEquals(2, catalog.liked(account).items.size)
        assertEquals(listOf(0, 0, 1), gateway.requests.map { it.song_begin })
    }

    @Test fun rejectsEmptyContinuationAndConflictingTotals() = runTest {
        for (bad in listOf(page(emptyList(), 1, 1), page(listOf(1), 2, 0), page(listOf(1), 1, 1))) {
            gateway.responseAt = { bad }
            expect(ResultKind.NeedsReview) { catalog.liked(account) }
        }
        gateway.responseAt = { if (it == 0) page(listOf(1), 2, 1) else page(listOf(2, 3), 3, 0) }
        expect(ResultKind.NeedsReview) { catalog.liked(account) }
        gateway.lists = gateway.lists.replace("true", "false")
        expect(ResultKind.NeedsReview) { catalog.playlists(account) }
    }

    @Test fun neverPublishesMixedScopesOrOwners() = runTest {
        gateway.scopeAt = { if (it > 0) other else account }
        expect(ResultKind.NeedsReview) { catalog.tracks(account, 1) }
        gateway.scopeAt = { other }
        expect(ResultKind.NeedsReview) { catalog.playlists(account) }
        gateway.scopeAt = { account }
        gateway.responseAt = { page(emptyList(), 0, 0, owner = 8) }
        expect(ResultKind.NeedsReview) { catalog.liked(account) }
        gateway.responseAt = {
            gateway.active = gateway.active.copy(scope = other)
            page(emptyList(), 0, 0)
        }
        expect(ResultKind.NeedsReview) { catalog.liked(account) }
    }

    @Test fun classifiesFailuresWithoutRetry() = runTest {
        gateway.signals = setOf(Signal.REGION, Signal.RATE_LIMIT)
        expect(ResultKind.RegionDenied) { catalog.playlists(account) }
        gateway.signals = setOf(Signal.DEVICE_LIMIT)
        expect(ResultKind.ChallengeStopped) { catalog.playlists(account) }
        gateway.signals = emptySet()
        gateway.responseAt = { page(emptyList(), 0, 0, code = 104003) }
        expect(ResultKind.Unknown) { catalog.liked(account) }
        gateway.responseAt = { "{}" }
        expect(ResultKind.SchemaChanged) { catalog.liked(account) }
        gateway.responseAt = { throw IOException() }
        expect(ResultKind.Network) { catalog.liked(account) }
        assertEquals(3, gateway.requests.size)
    }
}
