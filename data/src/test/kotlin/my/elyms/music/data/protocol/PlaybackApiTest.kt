package my.elyms.music.data.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import my.elyms.music.domain.Refusal
import org.junit.Assert.*
import org.junit.Test

class PlaybackApiTest {
    @Test fun guestEnvelopeAndMethods() = runTest {
        val methods = mutableListOf<String>()
        val api = PlaybackApi(Post {
            val call = wire.parseToJsonElement(it).jsonObject.getValue("req_0").jsonObject
            methods.add(call.getValue("method").jsonPrimitive.content)
            val param = call.getValue("param").jsonObject
            if ("filename" in param) {
                assertEquals("0", param.getValue("uin").jsonPrimitive.content)
                assertEquals(1, param.getValue("songmid").jsonArray.size)
            }
            """{"code":0,"req_0":{"code":0,"data":{"track_info":{}}}}"""
        })
        api.detail(1)
        api.locate("demo", 0, "C400demo.m4a")
        api.locate("demo", 0, "F0M0demo.mflac")
        assertEquals(listOf("get_song_detail_yqq", "UrlGetVkey", "CgiGetEVkey"), methods)
    }

    @Test fun callFailureIsNotAPaymentDecision() = runTest {
        val api = PlaybackApi(Post { """{"code":0,"req_0":{"code":104003}}""" })
        val failure = runCatching { api.locate("demo", 0, "C400demo.m4a") }.exceptionOrNull()
        assertEquals(Refusal.UNKNOWN, (failure as PlaybackFailure).reason)
    }
}
