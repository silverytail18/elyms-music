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
import kotlinx.serialization.json.intOrNull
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
internal fun extractBusinessExpiredCode(body: String): Int? {
    val root = try {
        wire.parseToJsonElement(body) as? JsonObject
    } catch (_: Exception) {
        null
    } ?: return null
    val envCode = (root["code"] as? JsonPrimitive)?.intOrNull
    if (envCode in BUSINESS_EXPIRED_CODES) return envCode
    val req0 = root["req_0"] as? JsonObject ?: return null
    val callCode = (req0["code"] as? JsonPrimitive)?.intOrNull
    if (callCode in BUSINESS_EXPIRED_CODES) return callCode
    val data = req0["data"] as? JsonObject ?: return null
    val dataCode = (data["code"] as? JsonPrimitive)?.intOrNull
    return if (dataCode in BUSINESS_EXPIRED_CODES) dataCode else null
}

private val BUSINESS_EXPIRED_CODES = setOf(1000, 104401, 104400)

internal class AuthorizedPost(
    private val vaultProvider: () -> AccountVault,
    private val scope: AccountScope,
    private val sender: AccountHttpSender = OkHttpAccountSender(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val sessionCoordinator: SessionRefreshCoordinator? = null
) : Post {
    constructor(
        vault: AccountVault,
        scope: AccountScope,
        sender: AccountHttpSender = OkHttpAccountSender(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        sessionCoordinator: SessionRefreshCoordinator? = null
    ) : this({ vault }, scope, sender, ioDispatcher, sessionCoordinator)

    private fun Active.matchesScope(): Boolean =
        state == State.ACTIVE && accountKey == scope.accountKey && generation == scope.generation

    private fun rejectIfDegradedOrStale(active: Active) {
        if (sessionCoordinator?.isGenerationDegraded(scope.generation) == true) {
            throw CatalogFailure(ResultKind.Expired)
        }
        if (!active.matchesScope()) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }
    }

    private fun borrowAndSend(vault: AccountVault, body: String): Pair<Active, HttpResponse> {
        var usedActive: Active? = null
        var authorizedBody: String? = null
        var cookie: String? = null

        repeat(MAX_BORROW_ATTEMPTS) {
            val active = try {
                vault.pointer()
            } catch (_: Exception) {
                throw CatalogFailure(ResultKind.NeedsReview)
            }
            rejectIfDegradedOrStale(active)

            var candidateBody: String? = null
            var candidateCookie: String? = null
            val borrowed = try {
                vault.withSession(active) { bytes ->
                    val stored = decodeStoredSession(bytes)
                    val session = stored.session
                    if (session.musicid <= 0L || session.musicid.toString() != scope.accountKey) {
                        throw CatalogFailure(ResultKind.NeedsReview)
                    }
                    candidateBody = injectSessionIntoBody(body, session)
                    candidateCookie = buildSessionCookie(session)
                }
            } catch (failure: CatalogFailure) {
                throw failure
            } catch (_: Exception) {
                throw CatalogFailure(ResultKind.NeedsReview)
            }

            if (borrowed && candidateBody != null && !candidateCookie.isNullOrBlank()) {
                usedActive = active
                authorizedBody = candidateBody
                cookie = candidateCookie
                return@repeat
            }
            // 同代刷新推进 revision 导致单次借用失配时，重读最新指针再借用一次。
        }

        val active = usedActive
        val payload = authorizedBody
        val header = cookie
        if (active == null || payload == null || header.isNullOrBlank()) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }

        val response = sender.post(Gateway.STANDARD.url, payload, header)
        val after = try {
            vault.pointer()
        } catch (_: Exception) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }
        rejectIfDegradedOrStale(after)
        when (response.code) {
            429 -> throw CatalogFailure(ResultKind.ChallengeStopped)
            451 -> throw CatalogFailure(ResultKind.RegionDenied)
            200 -> return active to response
            else -> throw IOException("Unexpected HTTP status ${response.code}")
        }
    }

    override suspend fun send(body: String): String = withContext(ioDispatcher) {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            throw CatalogFailure(ResultKind.NeedsReview)
        }
        if (sessionCoordinator?.isGenerationDegraded(scope.generation) == true) {
            throw CatalogFailure(ResultKind.Expired)
        }

        // 触发点 2（到期前主动刷新）：剩余寿命进入 <300s 窗口时在消费会话前触发单飞刷新。
        if (sessionCoordinator != null) {
            when (sessionCoordinator.refreshIfExpiringSoon(scope)) {
                is SessionRefreshResult.ExpiredDowngraded -> throw CatalogFailure(ResultKind.Expired)
                SessionRefreshResult.StaleOrInactive -> throw CatalogFailure(ResultKind.NeedsReview)
                is SessionRefreshResult.Rotated,
                is SessionRefreshResult.NotDue,
                is SessionRefreshResult.TransientFailed -> Unit
            }
        }

        val (usedActive, firstResponse) = borrowAndSend(vault, body)

        // 触发点 3（业务报错被动刷新）：1000/104401/104400 触发一次刷新并仅重试原调用一次；
        // 重试再失败按原错误口径回传，绝不无限重试。
        if (sessionCoordinator != null && extractBusinessExpiredCode(firstResponse.body) != null) {
            return@withContext when (sessionCoordinator.refreshOnBusinessExpired(scope, usedActive.revision)) {
                is SessionRefreshResult.Rotated -> {
                    val (_, retryResponse) = borrowAndSend(vault, body)
                    retryResponse.body
                }
                is SessionRefreshResult.ExpiredDowngraded -> throw CatalogFailure(ResultKind.Expired)
                SessionRefreshResult.StaleOrInactive -> throw CatalogFailure(ResultKind.NeedsReview)
                is SessionRefreshResult.TransientFailed,
                is SessionRefreshResult.NotDue -> firstResponse.body
            }
        }
        firstResponse.body
    }

    private companion object {
        const val MAX_BORROW_ATTEMPTS = 4
    }
}
