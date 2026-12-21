package my.elyms.music.data.protocol

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class WireTest {
    private inline fun <reified T> roundTrip(value: T): T =
        wire.decodeFromString<T>(wire.encodeToString(value))

    @Test fun exchangeAndEnvelope() {
        assertEquals(2, roundTrip(Requests.login("demo")).comm.tmeLoginType)
        val response = wire.decodeFromString<Response<Session>>(
            """{"code":0,"req_0":{"code":0,"data":{"musicid":7,"musickey":"fake","new":1}}}"""
        )
        assertEquals(7L, roundTrip(response).req_0!!.data!!.musicid)
    }

    @Test fun libraryAndPaging() {
        assertEquals("demo", roundTrip(Requests.playlists("demo")).req_0.param.uin)
        val library = wire.decodeFromString<Playlists>(
            """{"total":1,"bFinish":true,"v_playlist":[{"tid":1,"dirId":2,"dirName":"x"}]}"""
        )
        assertEquals("x", roundTrip(library).v_playlist.single().title)
        assertEquals(201, roundTrip(Requests.liked("demo", 0, 5)).req_0.param.dirid)
        assertEquals(5, roundTrip(Requests.detail(1, 5, 5)).req_0.param.song_begin)
        val page = wire.decodeFromString<Tracks>(
            """{"dirinfo":{"id":1,"dirid":2,"title":"x"},"songlist":[{"id":3,"mid":"m","title":"t"}],
                "total_song_num":6,"songlist_size":1,"hasmore":0}"""
        )
        assertEquals("m", roundTrip(page).songlist.single().mid)
    }

    @Test fun filesAndLyrics() {
        val files = Files("demo", "demo", listOf("F0M0demo.mflac"), listOf("m"), listOf(0))
        assertEquals("CgiGetEVkey", roundTrip(Requests.playback(files, true)).req_0.method)
        assertEquals("UrlGetVkey", roundTrip(Requests.playback(files, false)).req_0.method)
        val locations = wire.decodeFromString<Locations>(
            """{"midurlinfo":[{"songmid":"m","filename":"F0M0demo.mflac","purl":"","result":104003}]}"""
        )
        assertEquals(104003, roundTrip(locations).midurlinfo.single().result)
        assertEquals(1, roundTrip(Requests.lyrics(Lyrics(songId = 1, qrc = 1))).req_0.param.qrc)
        assertEquals(0, roundTrip(Requests.lyrics(Lyrics(songMid = "m"))).req_0.param.qrc)
        val words = wire.decodeFromString<LyricPayload>("""{"songID":1,"lyric":"demo","qrc_t":2}""")
        assertEquals(2L, roundTrip(words).qrc_t)
    }

    @Test fun optionalLyricsCryptIsNumericAndRequestOnly() {
        val original = wire.encodeToString(Requests.lyrics(Lyrics(songId = 1)))
        assertFalse(original.contains("\"crypt\""))
        val explicit = Requests.lyrics(Lyrics(songMid = "m", crypt = 1))
        assertTrue(wire.encodeToString(explicit).contains("\"crypt\":1"))
        assertEquals(1, roundTrip(explicit).req_0.param.crypt)
        val words = wire.decodeFromString<LyricPayload>("""{"songID":1,"lyric":"demo","crypt":1}""")
        assertEquals("demo", words.lyric)
    }

    @Test fun classifications() {
        assertEquals(ResultKind.ObservedUnknown, classify(Operation.SEARCH, Layer.CALL, 2001))
        assertEquals(ResultKind.Unknown, classify(Operation.LOGIN, Layer.DATA, 2001))
        assertEquals(ResultKind.ObservedUnknown, classify(Operation.PLAYBACK, Layer.ITEM, 104003))
        assertEquals(ResultKind.RegionDenied, classify(Operation.LOGIN, Layer.DATA, 20279,
            setOf(Signal.REGION, Signal.NETWORK, Signal.CHALLENGE)))
        for (code in listOf(20279, 104604)) {
            assertEquals(ResultKind.ChallengeStopped, classify(Operation.LOGIN, Layer.DATA, code))
        }
        assertEquals(ResultKind.Expired, classify(Operation.LOGIN, Layer.DATA, 104401))
        assertEquals(ResultKind.Success, classify(Operation.LOGIN, Layer.DATA, 0))
        assertEquals(ResultKind.Network, classify(Operation.LOGIN, Layer.TRANSPORT, null, setOf(Signal.NETWORK)))
        assertEquals(ResultKind.NeedsReview, classify(Operation.PLAYBACK, Layer.ITEM, 0, setOf(Signal.EMPTY_ADDRESS)))
        val guard = SchemaGuard()
        for (id in listOf("a", "a", "b")) {
            assertFalse(guard.record(Operation.LYRICS, id, classify(Operation.LYRICS, Layer.DATA, null)))
        }
        assertTrue(guard.record(Operation.LYRICS, "c", ResultKind.SchemaChanged))
        assertFalse(guard.record(Operation.DETAIL, "c", ResultKind.SchemaChanged))
    }
}
