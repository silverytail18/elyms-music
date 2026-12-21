package my.elyms.music.data.catalog

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Test

class MusicuCatalogTest {
    private fun answer(data: String) = """{"code":0,"req_0":{"code":0,"data":$data}}"""
    private fun param(body: String) = wire.parseToJsonElement(body).jsonObject
        .getValue("req_0").jsonObject.getValue("param").jsonObject

    @Test fun feedContinuesByCountAndAcceptsOtherCreators() = runTest {
        val browse = MusicuBrowse(Post {
            assertTrue(it.contains(""""ct":24"""))
            if ("GetRecommendFeed" in it) answer("""{"FromLimit":400,"HasMore":true,
                "List":[{"Playlist":{"basic":{"tid":7,"title":"mix"}}}]}""")
            else {
                assertEquals("7", param(it)["disstid"].toString())
                answer("""{"dirinfo":{"id":7,"dirid":2,"title":"mix","creator":{"musicid":3}},
                    "songlist":[{"id":5,"mid":"a","title":"x"}],"songlist_size":1,"total_song_num":1,"hasmore":0}""")
            }
        })
        val result = browse.recommendations()
        assertEquals(1, result.next)
        assertEquals(5L, browse.songs(result.items.single()).items.single().id)
    }

    @Test fun anonymousSearchUsesMobileProfileAndMapsRealRowShapes() = runTest {
        // S2 §5: first row projections with replacement IDs and labels, no account or URL fields.
        data class Sample(val item: CatalogItem, val type: Int, val total: Int, val row: String)
        val cases = listOf(
            Sample(CatalogItem(Category.SONG, "101", "track"), 7, 999,
                """"item_song":[{"id":101,"mid":"s","name":"short","title":"track"}]"""),
            Sample(CatalogItem(Category.SINGER, "artist-mid", "artist"), 1, 200,
                """"singer":[{"singerMID":"artist-mid","singerName":"artist"}]"""),
            Sample(CatalogItem(Category.ALBUM, "album-mid", "album"), 2, 849,
                """"item_album":[{"id":102,"albummid":"album-mid","name":"album","singer":"artist"}]"""),
            Sample(CatalogItem(Category.PLAYLIST, "303", "mix"), 3, 300,
                """"item_songlist":[{"dissid":"303","dissname":"mix"}]""")
        )
        for ((expected, type, total, row) in cases) {
            val browse = MusicuBrowse(Post { body ->
                val root = wire.parseToJsonElement(body).jsonObject
                assertEquals(wire.parseToJsonElement("""{"ct":11,"cv":0,"format":"json"}"""), root["comm"])
                val call = root.getValue("req_0").jsonObject
                assertEquals("music.search.SearchCgiService", call.getValue("module").jsonPrimitive.content)
                assertEquals("DoSearchForQQMusicMobile", call.getValue("method").jsonPrimitive.content)
                val args = param(body)
                assertEquals(JsonPrimitive(type), args["search_type"])
                assertEquals(JsonPrimitive("Taylor"), args["query"])
                assertEquals(JsonPrimitive(1), args["page_num"])
                assertEquals(JsonPrimitive(10), args["num_per_page"])
                answer("""{"code":0,"meta":{"curpage":1,"nextpage":2,"sum":$total,"is_filter":0},
                    "body":{$row}}""")
            })
            val result = browse.search("Taylor", expected.category)
            assertEquals(expected, result.items.single())
            assertEquals(2, result.next)
            assertEquals(total, result.total)
        }
    }

    @Test fun singerSearchStopsOnObservedLastPage() = runTest {
        val browse = MusicuBrowse(Post {
            assertEquals(JsonPrimitive(2), param(it)["page_num"])
            answer("""{"code":0,"meta":{"curpage":2,"nextpage":-1,"sum":13,"is_filter":0},
                "body":{"singer":[{"singerMID":"a","singerName":"one"},
                    {"singerMID":"b","singerName":"two"},{"singerMID":"c","singerName":"three"}]}}""")
        })
        val result = browse.search("周杰伦", Category.SINGER, 2)
        assertNull(result.next)
        assertEquals(3, result.items.size)
        assertEquals(13, result.total)
    }

    @Test fun searchStopsOnCallOrDataRejection() = runTest {
        for (reply in listOf(
            """{"code":0,"req_0":{"code":2001,"data":{"code":0}}}""",
            answer("""{"code":2001}""")
        )) {
            val error = runCatching {
                MusicuBrowse(Post { reply }).search("test", Category.SONG)
            }.exceptionOrNull()
            assertEquals(ResultKind.ObservedUnknown, (error as CatalogFailure).kind)
        }
    }

    @Test fun filteredEmptySearchIsNotReportedAsNoMatches() = runTest {
        fun reply(filter: Int) = answer("""{"code":0,"meta":{"curpage":1,"nextpage":-1,"sum":0,
            "is_filter":$filter},"body":{"item_song":[]}}""")
        for (filter in listOf(-2, -9)) {
            val error = runCatching {
                MusicuBrowse(Post { reply(filter) }).search("test", Category.SONG)
            }.exceptionOrNull()
            assertEquals(ResultKind.ObservedUnknown, (error as CatalogFailure).kind)
        }
        val empty = MusicuBrowse(Post { reply(0) }).search("test", Category.SONG)
        assertTrue(empty.items.isEmpty())
        assertNull(empty.next)
        assertEquals(0, empty.total)
    }

    @Test fun singerAndAlbumUseActualRows() = runTest {
        for (category in listOf(Category.SINGER, Category.ALBUM)) {
            val field = if (category == Category.SINGER) "singerMid" else "albumMid"
            val browse = MusicuBrowse(Post {
                assertEquals("30", param(it)["begin"].toString())
                answer("""{"$field":"abc","totalNum":35,
                    "songList":[{"songInfo":{"id":8,"mid":"x","title":"test"}}]}""")
            })
            assertEquals(31, browse.songs(CatalogItem(category, "abc", "test"), 30).next)
        }
    }

    @Test fun privateCallsRequireScopedCapability() = runTest {
        val scope = AccountScope("test", 1)
        val account = CatalogOwner(scope, "7", "fake")
        val catalog = AccountCatalog(PersonalGateway({ account }) { expected ->
            assertEquals(scope, expected)
            Post {
                if ("GetPlaylistByUin" in it) {
                    assertEquals("7", param(it).getValue("uin").jsonPrimitive.content)
                    answer("""{"total":1,"bFinish":true,"v_playlist":[{"tid":1,"dirid":2,"title":"a","song_cnt":3}]}""")
                } else {
                    assertEquals("fake", param(it).getValue("enc_host_uin").jsonPrimitive.content)
                    answer("""{"dirinfo":{"id":2,"dirid":201,"title":"liked","creator":{"musicid":7}},
                        "songlist":[],"songlist_size":0,"total_song_num":0,"hasmore":0}""")
                }
            }
        })
        assertEquals(3, catalog.playlists(scope).items.single().count)
        assertTrue(catalog.liked(scope).items.isEmpty())
    }
}
