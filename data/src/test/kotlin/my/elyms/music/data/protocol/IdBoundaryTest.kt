package my.elyms.music.data.protocol

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.*
import org.junit.Test

class IdBoundaryTest {
    private inline fun <reified T> roundTrip(value: T): T =
        wire.decodeFromString<T>(wire.encodeToString(value))

    @Test fun maxIdSurvivesRequestsAndResponses() {
        val max = Long.MAX_VALUE
        val qr = QrRequests.exchange("demo", QrCookies(QrValue(max.toString()), QrValue("fake")))
        assertEquals(max, roundTrip(qr).req_0.param.musicid)
        assertEquals(max, roundTrip(Session(max, "fake")).musicid)
        assertEquals(max, roundTrip(Creator(max)).musicid)
        assertEquals(max, roundTrip(Lyrics(songId = max)).songId)
        assertEquals(max, roundTrip(LyricPayload(max, "demo")).songID)
        assertEquals(max, roundTrip(Requests.detail(max, 0, 1)).req_0.param.disstid)
        assertEquals(max, roundTrip(Song(max, "m", "demo")).id)
    }

    @Test fun rawLongFieldsPreserveSignedValues() {
        for (id in listOf(-1L, 0L, Long.MAX_VALUE)) {
            for (token in listOf("$id", "\"$id\"")) {
                val json = """{"musicid":$token}"""
                assertEquals(id, wire.decodeFromString<Creator>(json).musicid)
                assertEquals(id, wire.decodeFromJsonElement<Creator>(wire.parseToJsonElement(json)).musicid)
            }
        }
    }

    @Test fun invalidTokensFailInsteadOfWrapping() {
        for (token in listOf("9223372036854775808", "\"9223372036854775808\"", "\"\"", "null")) {
            val json = """{"musicid":$token}"""
            assertThrows(SerializationException::class.java) { wire.decodeFromString<Creator>(json) }
            assertThrows(SerializationException::class.java) {
                wire.decodeFromJsonElement<Creator>(wire.parseToJsonElement(json))
            }
            assertThrows(SerializationException::class.java) {
                wire.decodeFromString<Session>("""{"musicid":$token,"musickey":"fake"}""")
            }
            assertThrows(SerializationException::class.java) {
                wire.decodeFromString<LyricPayload>("""{"songID":$token,"lyric":"demo"}""")
            }
        }
    }

    @Test fun missingIdIsOnlyOptionalWithSongMid() {
        assertThrows(SerializationException::class.java) { wire.decodeFromString<Creator>("{}") }
        assertThrows(SerializationException::class.java) {
            wire.decodeFromString<Session>("""{"str_musicid":"7","musickey":"fake"}""")
        }
        assertThrows(SerializationException::class.java) {
            wire.decodeFromString<LyricPayload>("""{"lyric":"demo"}""")
        }
        assertThrows(IllegalArgumentException::class.java) { Lyrics() }
        assertNull(wire.decodeFromString<Lyrics>("""{"songMid":"m"}""").songId)
    }
}
