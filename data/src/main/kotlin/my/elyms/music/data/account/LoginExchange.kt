package my.elyms.music.data.account

import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import my.elyms.music.data.protocol.Gateway
import my.elyms.music.data.protocol.Layer
import my.elyms.music.data.protocol.Operation
import my.elyms.music.data.protocol.Response
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.Session
import my.elyms.music.data.protocol.classify
import my.elyms.music.data.protocol.wire

/** 旧版 Kotlin 换票仅供旧网关回归，生产 OAuth 与移动扫码均经桥。 */
internal fun exchangeLogin(sender: AccountHttpSender, requestBody: String): Candidate {
    val http = sender.post(Gateway.STANDARD.url, requestBody, null)
    checkLoginHttpStatus(http.code)
    val response = try {
        wire.decodeFromString<Response<JsonObject>>(http.body)
    } catch (error: SerializationException) {
        throw IOException("Invalid Login exchange response", error)
    }
    checkLoginCode(Layer.ENVELOPE, response.code)
    checkLoginCode(Layer.CALL, response.req_0?.code)
    val data = response.req_0?.data ?: throw IOException("Missing Login session data")
    if ("code" in data) {
        checkLoginCode(Layer.DATA, (data["code"] as? JsonPrimitive)?.intOrNull)
    }
    val session = try {
        wire.decodeFromJsonElement<Session>(data)
    } catch (error: SerializationException) {
        throw IOException("Invalid Session payload", error)
    }
    if (session.musicid <= 0L || session.musickey.isBlank()) {
        throw IOException("Invalid Session credentials")
    }
    val nick = (data["nick"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    return Candidate(session.musicid.toString(), encodeStoredSession(session, nick))
}

internal fun checkLoginHttpStatus(code: Int) {
    when (code) {
        200 -> Unit
        451 -> throw AuthStopped(StopReason.REGION)
        429 -> throw AuthStopped(StopReason.RATE_LIMIT)
        else -> throw IOException("HTTP error $code")
    }
}

internal fun checkLoginCode(layer: Layer, code: Int?) {
    when (classify(Operation.LOGIN, layer, code)) {
        ResultKind.Success -> Unit
        ResultKind.RegionDenied -> throw AuthStopped(StopReason.REGION)
        ResultKind.ChallengeStopped -> throw AuthStopped(StopReason.CHALLENGE)
        else -> throw IOException("Login protocol error")
    }
}

internal fun checkLoginStop(code: Long?) {
    when (code) {
        429L, 2001L -> throw AuthStopped(StopReason.RATE_LIMIT)
        451L -> throw AuthStopped(StopReason.REGION)
    }
    if (classify(Operation.LOGIN, Layer.DATA, code?.toInt()) == ResultKind.ChallengeStopped) {
        throw AuthStopped(StopReason.CHALLENGE, businessIssue(code))
    }
}
