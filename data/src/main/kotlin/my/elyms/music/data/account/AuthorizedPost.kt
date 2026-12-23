package my.elyms.music.data.account

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import my.elyms.music.data.catalog.CatalogFailure
import my.elyms.music.data.protocol.Gateway
import my.elyms.music.data.protocol.Post
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.Session
import my.elyms.music.data.protocol.wire
import my.elyms.music.domain.AccountScope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

internal class HttpResponse(val code: Int, val body: String)

internal fun interface AccountHttpSender {
    fun post(url: String, body: String, cookie: String?): HttpResponse
}

internal fun defaultAccountHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .retryOnConnectionFailure(false)
    .callTimeout(15, TimeUnit.SECONDS)
    .build()

internal class OkHttpAccountSender(
    private val client: OkHttpClient = defaultAccountHttpClient()
) : AccountHttpSender {
    override fun post(url: String, body: String, cookie: String?): HttpResponse {
        val builder = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .header("Referer", "https://y.qq.com/")
            .header("Origin", "https://y.qq.com")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (!cookie.isNullOrBlank()) {
            builder.header("Cookie", cookie)
        }
        return client.newCall(builder.build()).execute().use { response ->
            val source = response.body?.source() ?: throw IOException("Empty response body")
            if (source.request(MAX_RESPONSE_BYTES + 1)) throw CatalogFailure(ResultKind.SchemaChanged)
            HttpResponse(response.code, source.readUtf8())
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024
    }
}

/** 封存入 AccountVault 的会话载体；显式遮蔽 toString，防止日志外泄凭据。 */
@Serializable
internal class StoredSession(
    val session: Session,
    val nickname: String? = null
) {
    override fun toString() = "StoredSession(redacted)"
}

internal fun encodeStoredSession(session: Session, nickname: String? = null): ByteArray {
    val cleanNick = nickname?.trim()?.takeIf { it.isNotEmpty() }
    return wire.encodeToString(StoredSession(session, cleanNick)).encodeToByteArray()
}

internal fun decodeStoredSession(bytes: ByteArray): StoredSession {
    val element = wire.parseToJsonElement(bytes.decodeToString()).jsonObject
    return if ("session" in element) {
        wire.decodeFromJsonElement<StoredSession>(element)
    } else {
        val session = wire.decodeFromJsonElement<Session>(element)
        val nick = (element["nick"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        StoredSession(session, nick)
    }
}

private fun String.isSafeHeaderValue(): Boolean =
    isNotBlank() && none { it == '\r' || it == '\n' || it == ';' || it.code < 0x20 }

internal fun buildSessionCookie(session: Session): String {
    require(session.musicid > 0L && session.musickey.isSafeHeaderValue())
    val euin = session.encryptUin?.takeIf { it.isSafeHeaderValue() }
    return buildString {
        append("uin=").append(session.musicid)
        append("; qm_keyst=").append(session.musickey)
        append("; qqmusic_key=").append(session.musickey)
        append("; qqmusic_uin=").append(session.musicid)
        session.loginType?.let { append("; tmeLoginType=").append(it) }
        euin?.let { append("; euin=").append(it) }
    }
}

internal fun injectSessionIntoBody(body: String, session: Session): String {
    require(session.musicid > 0L && session.musickey.isNotBlank())
    val root = wire.parseToJsonElement(body).jsonObject
    val existingComm = (root["comm"] as? JsonObject) ?: JsonObject(emptyMap())
    val uin = session.str_musicid?.takeIf { it.isNotBlank() } ?: session.musicid.toString()
    val loginType = session.loginType ?: if (session.musickey.startsWith("W_X")) 1 else 2
    val mergedComm = buildJsonObject {
        for ((key, value) in existingComm) put(key, value)
        put("uin", uin)
        put("authst", session.musickey)
        put("tmeAppID", "qqmusic")
        if ("tmeLoginType" !in existingComm) put("tmeLoginType", loginType)
        session.encryptUin?.takeIf { it.isNotBlank() }?.let { put("euin", it) }
        session.openid?.takeIf { it.isNotBlank() }?.let { put("openId", it) }
    }
    val mergedRoot = buildJsonObject {
        for ((key, value) in root) {
            if (key != "comm") put(key, value)
        }
        put("comm", mergedComm)
    }
    return wire.encodeToString(mergedRoot)
}

/**
 * 绑定单一代次 [scope] 的授权 POST 传输。
 * 每次发送前均借用 [AccountVault.withSession] 核验活动代次并注入鉴权材料；
 * 代次失配、已注销或会话不可读时立即拒绝，严禁回退 AnonymousPost。
 */
internal class AuthorizedPost(
    private val vaultProvider: () -> AccountVault,
    private val scope: AccountScope,
    private val sender: AccountHttpSender = OkHttpAccountSender(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : Post {
    constructor(
        vault: AccountVault,
        scope: AccountScope,
        sender: AccountHttpSender = OkHttpAccountSender(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this({ vault }, scope, sender, ioDispatcher)

    private fun Active.matchesScope(): Boolean =
        state == State.ACTIVE && accountKey == scope.accountKey && generation == scope.generation

    override suspend fun send(body: String): String = withContext(ioDispatcher) {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }
        val active = try {
            vault.pointer()
        } catch (_: Exception) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }
        if (!active.matchesScope()) throw CatalogFailure(ResultKind.NeedsReview)

        var authorizedBody: String? = null
        var cookie: String? = null
        val borrowed = try {
            vault.withSession(active) { bytes ->
                val stored = decodeStoredSession(bytes)
                val session = stored.session
                if (session.musicid <= 0L || session.musicid.toString() != scope.accountKey) {
                    throw CatalogFailure(ResultKind.NeedsReview)
                }
                authorizedBody = injectSessionIntoBody(body, session)
                cookie = buildSessionCookie(session)
            }
        } catch (failure: CatalogFailure) {
            throw failure
        } catch (_: Exception) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }

        val payload = authorizedBody
        val header = cookie
        if (!borrowed || payload == null || header.isNullOrBlank()) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }

        val response = sender.post(Gateway.STANDARD.url, payload, header)
        if (!vault.pointer().matchesScope()) throw CatalogFailure(ResultKind.NeedsReview)
        when (response.code) {
            429 -> throw CatalogFailure(ResultKind.ChallengeStopped)
            451 -> throw CatalogFailure(ResultKind.RegionDenied)
            200 -> response.body
            else -> throw IOException("Unexpected HTTP status ${response.code}")
        }
    }
}
