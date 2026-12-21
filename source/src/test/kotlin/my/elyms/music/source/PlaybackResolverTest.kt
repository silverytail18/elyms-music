package my.elyms.music.source

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackResolverTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private fun song(paid: Int = 0, size: Int = 9, switches: Int = 0) = json("""
        {"id":1,"mid":"song","type":0,"pay":{"pay_play":$paid},"action":{"switch":$switches},
        "file":{"media_mid":"media","size_96aac":8,"size_try":$size,"try_begin":30,"try_end":90}}
    """)

    private fun reply(file: String, result: Int = 0, path: String = file, flags: String = "") = json("""
        {"retcode":0,"sip":[],"midurlinfo":[{"songmid":"song","filename":"$file",
        "result":$result,"purl":"$path","vkey":"synthetic"$flags}]}
    """)

    @Test fun guestAndPreviewWithEmptySip() = runTest {
        for (paid in 0..1) {
            val resolver = PlaybackResolver({ song(paid) }) { _, _, file ->
                assertEquals(if (paid == 0) "C400media.m4a" else "RS02media.mp3", file)
                reply(file)
            }
            val resolved = resolver.resolve(1, Quality.SQ)
            assertEquals("isure.stream.qqmusic.qq.com", resolved.ticket!!.uri.host)
            if (paid == 0) assertEquals(Availability.Full(Quality.STANDARD, Downgrade.ACCOUNT_LIMIT),
                resolved.availability)
            else assertEquals(Availability.Preview(30, 90), resolved.availability)
        }
    }

    @Test fun itemPreviewWinsOverFullRequest() = runTest {
        val resolver = PlaybackResolver({ song() }) { _, _, file -> reply(file, flags = ""","preview":1""") }
        assertEquals(Availability.Preview(30, 90), resolver.resolve(1, Quality.HQ).availability)
    }

    @Test fun blockedBeforeLookup() = runTest {
        val cases = listOf(song(1, 0) to Refusal.PAYMENT, song(switches = 0x8000000) to Refusal.REMOVED,
            json("""{"regionDenied":true}""") to Refusal.REGION)
        for ((data, reason) in cases) {
            val resolver = PlaybackResolver({ data }) { _, _, _ -> error("unexpected lookup") }
            assertEquals(Availability.Blocked(reason), resolver.resolve(1, Quality.SQ).availability)
        }
    }

    @Test fun unknownAndUnsafeResponsesStopAfterOneCall() = runTest {
        val file = "C400media.m4a"
        val cases = listOf(
            reply(file, 104003, "") to Refusal.UNKNOWN,
            reply(file, 104003, "", ""","regionDenied":true""") to Refusal.REGION,
            reply(file, path = "") to Refusal.UNCONFIRMED,
            reply("other") to Refusal.UNCONFIRMED,
            reply(file, path = "//example.invalid/x") to Refusal.UNCONFIRMED,
            JsonObject(reply(file) + ("sip" to JsonArray(listOf(JsonPrimitive("https://example.invalid/"))))) to
                Refusal.UNCONFIRMED
        )
        for ((data, reason) in cases) {
            var calls = 0
            val resolver = PlaybackResolver({ song() }) { _, _, _ -> calls++; data }
            val result = resolver.resolve(1, Quality.SQ)
            assertEquals(1, calls)
            assertNull(result.ticket)
            assertEquals(Availability.Blocked(reason), result.availability)
        }
    }

    @Test fun namesAreBoundedBySq() {
        assertEquals("F0M0a.mflac", filename(Availability.Full(Quality.SQ, null), "a"))
        assertEquals("M800a.mp3", filename(Availability.Full(Quality.HQ, null), "a"))
    }
}
