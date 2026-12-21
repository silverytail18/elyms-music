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

    @Test fun searchCategoriesAndDataFailure() = runTest {
        val keys = listOf("item_song", "singer", "item_album", "item_songlist")
        val browse = MusicuBrowse(Post {
            val key = keys[param(it).getValue("search_type").jsonPrimitive.int]
            answer("""{"code":0,"meta":{"curpage":1,"nextpage":-1,"sum":1},
                "body":{"$key":[{"id":8,"mid":"abc","title":"$key"}]}}""")
        })
        Category.entries.forEachIndexed { index, category ->
            val result = browse.search("test", category)
            assertNull(result.next)
            assertEquals(keys[index], result.items.single().title)
        }
        val error = runCatching {
            MusicuBrowse(Post { answer("""{"code":2001}""") }).search("test", Category.SONG)
        }.exceptionOrNull()
        assertEquals(ResultKind.ObservedUnknown, (error as CatalogFailure).kind)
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
