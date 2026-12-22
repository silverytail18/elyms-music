package my.elyms.music.data.lyrics

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import my.elyms.music.data.catalog.CatalogFailure
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic text only. Exercises the actual request, response checks, decoder and domain mapping. */
class MusicuLyricsTest {
    private val scope = AccountScope("demo", 1L)
    private val schema = LyricsResult.Failed(LyricsError.SCHEMA_CHANGED)

    private fun hex(text: String): String {
        val buffer = ByteArrayOutputStream()
        DeflaterOutputStream(buffer).use { it.write(text.toByteArray()) }
        val block = QrcTripleDes.BLOCK_SIZE
        val padded = buffer.toByteArray().copyOf((buffer.size() + block - 1) / block * block)
        return QrcTripleDes.encryptBlocks(padded).joinToString("") { "%02x".format(it) }
    }

    private fun qrc(body: String) = hex("""<QrcInfos><Lyric_1 LyricContent="$body"/></QrcInfos>""")
    private fun base64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())
    private fun reply(data: String) = """{"code":0,"req_0":{"code":0,"data":$data}}"""
    private fun response(lyric: String, trans: String? = null, roma: String? = null, id: Long = 7L) =
        reply(wire.encodeToString(LyricPayload(id, lyric, trans, roma)))

    private fun port(post: Post): LyricsPort = MusicuLyrics({ scope }) { requested ->
        assertEquals(scope, requested)
        post
    }

    private suspend fun fetch(json: String) = port { json }.lyrics(scope, 7L)
    private fun LyricsResult.document() = (this as LyricsResult.Available).document

    @Test fun requestAndThreeIndependentTracks() = runTest {
        val result = port { body ->
            val request = wire.parseToJsonElement(body).jsonObject
            assertEquals(wire.parseToJsonElement("""{"ct":19,"cv":2111}"""), request["comm"])
            val call = request.getValue("req_0").jsonObject
            assertEquals(JsonPrimitive("music.musichallSong.PlayLyricInfo"), call["module"])
            assertEquals(JsonPrimitive("GetPlayLyricInfo"), call["method"])
            val params = call.getValue("param").jsonObject
            assertEquals(JsonPrimitive(7), params["songId"])
            assertFalse("songMid" in params)
            for (key in listOf("qrc", "trans", "roma", "type", "crypt")) {
                assertEquals(JsonPrimitive(1), params[key])
            }
            response(
                qrc("[2000,300]测试行二(2000,300)\n[100,200]测试(100,100)行一(200,100)"),
                hex("[00:00.12]测试译文"),
                qrc("[170,200]ce(170,80) shi(250,120)")
            )
        }.lyrics(scope, 7L)
        val doc = result.document()
        assertEquals(scope, doc.scope)
        assertEquals(7L, doc.trackId)
        assertEquals(listOf(100L, 2000L), doc.original.map { it.startMs })
        assertEquals("测试行一", doc.original.first().text)
        assertEquals(listOf(TimedWord(100, 200, "测试"), TimedWord(200, 300, "行一")), doc.original.first().words)
        assertEquals(TimedLine(120, "测试译文"), doc.translation.single())
        assertEquals(TimedLine(170, "ce shi"), doc.romanization.single())
        assertFalse(result.toString().contains("测试"))
    }

    @Test fun detectsBase64IndependentlyOfOtherFieldsAndResponseFlags() = runTest {
        val main = base64("\uFEFF[00:00.100]测试行")
        assertFalse(QrcDecoder.decodeBase64(main).toString().contains("测试行"))
        assertFalse(QrcLyricsMapper.decodePayload(LyricPayload(7L, main)).toString().contains("测试行"))
        val trans = hex("[00:00.20]测试翻译")
        val roma = base64("[00:00.30]ce shi")
        val data = """{"songID":7,"crypt":1,"qrc":1,"lyric":"$main","trans":"$trans","roma":"$roma"}"""
        val doc = fetch(reply(data)).document()
        assertTrue(doc.original.single().words.isEmpty())
        assertEquals("测试行", doc.original.single().text)
        assertEquals(200L, doc.translation.single().startMs)
        assertEquals(300L, doc.romanization.single().startMs)
        val mixed = fetch(response(qrc("[0,90]测试(0,90)"), base64("[00:00]测试译文"))).document()
        assertEquals("测试译文", mixed.translation.single().text)
        assertTrue(mixed.original.single().words.isNotEmpty())
    }

    @Test fun malformedAuxiliaryFieldOnlyDropsThatTrack() = runTest {
        val main = base64("[00:02]测试行")
        val roma = base64("[00:03]ce shi")
        for (bad in listOf("{}", "123", "\"!\"", "\"0000000000000000\"")) {
            val doc = fetch(reply("""{"songID":7,"lyric":"$main","trans":$bad,"roma":"$roma"}""")).document()
            assertEquals("测试行", doc.original.single().text)
            assertTrue(doc.translation.isEmpty())
            assertEquals("ce shi", doc.romanization.single().text)
        }
        assertTrue(fetch(response(main, roma = "!")).document().romanization.isEmpty())
    }

    @Test fun absentMainRetainsValidAuxiliaryButBrokenMainFails() = runTest {
        val trans = base64("[00:02]测试译文")
        val doc = fetch(reply("""{"songID":7,"trans":"$trans"}""")).document()
        assertTrue(doc.original.isEmpty())
        assertEquals("测试译文", doc.translation.single().text)
        assertEquals("测试译文", fetch(response("", roma = trans)).document().romanization.single().text)
        assertEquals(schema, fetch(response("not-valid", trans)))
    }

    @Test fun emptyTracksAreNoLyricsAndEmptyDocumentsAreImpossible() = runTest {
        assertEquals(LyricsResult.NoLyrics, fetch(response("", "", "")))
        assertEquals(LyricsResult.NoLyrics, fetch(response("  ")))
        assertEquals(LyricsResult.NoLyrics, fetch(reply("""{"songID":7,"lyric":null}""")))
        assertThrows(IllegalArgumentException::class.java) { LyricsDocument(scope, 7L) }
        assertThrows(IllegalArgumentException::class.java) {
            LyricsDocument(scope, 7L, translation = Snapshot(listOf(TimedLine(0, " "))))
        }
    }

    @Test fun instrumentalRequiresOnlyAnExactUntimedMarker() = runTest {
        val marker = "纯音乐，请欣赏"
        val single = base64("[00:00]$marker")
        assertEquals(LyricsResult.Instrumental, fetch(response(single)))
        assertEquals(LyricsResult.Instrumental, fetch(response(qrc("[0,10]纯音乐,请欣赏"))))
        for (other in listOf(
            response(qrc("[0,10]${marker}(0,10)")),
            response(base64("[00:00]$marker\n[00:01]测试行")),
            response(base64("[00:00]测试$marker")),
            response(single, base64("[00:00]测试译文"))
        )) assertTrue(fetch(other) is LyricsResult.Available)
    }

    @Test fun transportClassificationAndCancellation() = runTest {
        val network = port { throw IOException() }.lyrics(scope, 7L) as LyricsResult.Failed
        assertEquals(LyricsError.NETWORK, network.error)
        assertTrue(network.error.retryable)
        assertFalse(schema.error.retryable)
        for ((kind, error) in listOf(
            ResultKind.ChallengeStopped to LyricsError.CHALLENGE_STOPPED,
            ResultKind.RegionDenied to LyricsError.REGION_DENIED,
            ResultKind.Expired to LyricsError.EXPIRED
        )) {
            val result = port { throw CatalogFailure(kind) }.lyrics(scope, 7L)
            assertEquals(LyricsResult.Failed(error), result)
        }
        val thrown = runCatching { port { throw CancellationException() }.lyrics(scope, 7L) }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
    }

    @Test fun rejectsAllThreeLevelsBeforeReadingLyrics() = runTest {
        for (bad in listOf(
            """{"code":1}""",
            """{"code":0,"req_0":{"code":1}}""",
            reply("""{"code":1,"songID":7,"lyric":""}""")
        )) assertEquals(LyricsResult.Failed(LyricsError.UNKNOWN), fetch(bad))
    }

    @Test fun malformedAndMismatchedResponsesFailClosed() = runTest {
        for (bad in listOf(
            "{", """{"code":0}""", reply("[]"), reply("""{"songID":7}"""),
            reply("""{"songID":7,"lyric":false}"""), reply("""{"lyric":""}"""),
            response("", id = 8L), response("0000000000000000"), response("!!!!"),
            response(base64("测试无时间戳")), response(base64("[00:00]测试\u0001")),
            response(base64("[00:00]测试") + "!!!!"),
            response(Base64.getEncoder().encodeToString("[00:00]".toByteArray() + 0xff.toByte()))
        )) assertEquals(schema, fetch(bad))
    }

    @Test fun base64PathLimitsInputBytesAndCharsSeparately() {
        fun failure(encoded: String) = (QrcDecoder.decodeBase64(encoded) as QrcDecodeResult.Failed).reason
        assertEquals(QrcFailureReason.INPUT_TOO_LARGE, failure("A".repeat(QrcDecoder.DEFAULT_MAX_HEX_CHARS + 1)))
        assertEquals(QrcFailureReason.OUTPUT_TOO_LARGE, failure(base64("甲".repeat(700_000))))
        assertEquals(QrcFailureReason.OUTPUT_TOO_LARGE, failure(base64("x".repeat(2_000_001))))
    }

    @Test fun staleScopeCannotStartOrPublishAndInvalidIdNeverSends() = runTest {
        var active = scope
        var calls = 0
        val api = MusicuLyrics({ active }) { owner ->
            assertEquals(scope, owner)
            Post {
                calls++
                active = scope.copy(generation = 2L)
                response(base64("[00:00]测试行"))
            }
        }
        assertEquals(LyricsResult.Failed(LyricsError.NEEDS_REVIEW), api.lyrics(scope, 0))
        val stale = LyricsResult.Failed(LyricsError.STALE_SCOPE)
        assertEquals(stale, api.lyrics(scope, 7))
        assertEquals(stale, api.lyrics(scope, 7))
        assertEquals(1, calls)
    }

    @Test fun schemaGuardCountsDistinctSongsResetsOnSuccessAndIsolatesGenerations() = runTest {
        var active = scope
        var calls = 0
        val api = MusicuLyrics({ active }) {
            Post { body ->
                calls++
                val id = wire.decodeFromString<Request<Lyrics>>(body).req_0.param.songId!!
                response(if (id == 9L) "" else "!", id = id)
            }
        }
        for (id in listOf(1L, 1L, 2L)) assertEquals(schema, api.lyrics(scope, id))
        assertEquals(LyricsResult.NoLyrics, api.lyrics(scope, 9))
        for (id in 3L..5L) assertEquals(schema, api.lyrics(scope, id))
        assertEquals(schema, api.lyrics(scope, 9))
        assertEquals(7, calls)
        active = scope.copy(generation = 2)
        assertEquals(LyricsResult.NoLyrics, api.lyrics(active, 9))
        assertEquals(8, calls)
    }
}
