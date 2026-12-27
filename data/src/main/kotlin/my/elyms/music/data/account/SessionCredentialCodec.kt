package my.elyms.music.data.account

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import my.elyms.music.data.protocol.Session
import my.elyms.music.data.protocol.wire

/**
 * `Session`（11 字段，[my.elyms.music.data.protocol.Session]）与上游 `qqmusic_api::Credential`
 * serde wire JSON 的纯互转层（对齐 RB-PHASE0-DESIGN §6 映射表）。
 *
 * - `nickname` 属于 [StoredSession] 外层字段，绝不进入互转；
 * - `expired_at` 按秒级重算：`musickeyCreateTime + keyExpiresIn`（任一缺失或非正时置 0）；
 * - 解码兼容库 canonical wire 名（snake_case）及库内 serde alias（camelCase）。
 */
internal object SessionCredentialCodec {
    private const val MILLIS_PER_SECOND = 1_000L

    fun computeExpiredAtSeconds(createTimeSeconds: Long?, expiresInSeconds: Long?): Long {
        if (createTimeSeconds == null || createTimeSeconds <= 0L) return 0L
        if (expiresInSeconds == null || expiresInSeconds <= 0L) return 0L
        return if (createTimeSeconds > Long.MAX_VALUE - expiresInSeconds) {
            Long.MAX_VALUE
        } else {
            createTimeSeconds + expiresInSeconds
        }
    }

    /**
     * 计算会话距离到期剩余毫秒数；若寿命字段缺失或非正，返回 `null`（寿命未知）。
     */
    fun remainingMs(session: Session, nowEpochMs: Long): Long? {
        val expiredAtSeconds = computeExpiredAtSeconds(
            session.musickeyCreateTime,
            session.keyExpiresIn,
        )
        if (expiredAtSeconds <= 0L) return null
        val expiredAtMs = if (expiredAtSeconds > Long.MAX_VALUE / MILLIS_PER_SECOND) {
            Long.MAX_VALUE
        } else {
            expiredAtSeconds * MILLIS_PER_SECOND
        }
        return expiredAtMs - nowEpochMs
    }

    /** 刷新所需的三个关键字段（openid / refresh_token / refresh_key）是否齐全。 */
    fun hasRequiredRefreshFields(session: Session): Boolean =
        !session.openid.isNullOrBlank() &&
            !session.refresh_token.isNullOrBlank() &&
            !session.refresh_key.isNullOrBlank()

    /**
     * 将 [Session] 11 字段编码为 `qqmusic_api::Credential` canonical serde wire JSON。
     */
    fun toCredentialJson(session: Session): String {
        val expiredAt = computeExpiredAtSeconds(session.musickeyCreateTime, session.keyExpiresIn)
        val strMusicId = session.str_musicid?.takeIf { it.isNotBlank() }
            ?: session.musicid.takeIf { it > 0L }?.toString()
        val obj = buildJsonObject {
            put("musicid", session.musicid)
            if (session.musickey.isNotEmpty()) put("musickey", session.musickey)
            if (!strMusicId.isNullOrEmpty()) put("str_musicid", strMusicId)
            session.encryptUin?.takeIf { it.isNotEmpty() }?.let { put("encrypt_uin", it) }
            session.refresh_key?.takeIf { it.isNotEmpty() }?.let { put("refresh_key", it) }
            session.refresh_token?.takeIf { it.isNotEmpty() }?.let { put("refresh_token", it) }
            session.access_token?.takeIf { it.isNotEmpty() }?.let { put("access_token", it) }
            session.openid?.takeIf { it.isNotEmpty() }?.let { put("openid", it) }
            put("musickey_create_time", session.musickeyCreateTime ?: 0L)
            put("key_expires_in", session.keyExpiresIn ?: 0L)
            put("expired_at", expiredAt)
            put("login_type", session.loginType ?: 0)
        }
        return wire.encodeToString(obj)
    }

    /**
     * 将 `qqmusic_api::Credential` wire JSON 解码回 [Session]（11 字段）。
     * 若提供 [fallback]（例如刷新前的旧会话），强制校验账号 `musicid` 一致性，
     * 并在刷新响应省略未变更辅助字段时回填旧值，但 `musicid` 与 `musickey` 必须由新凭据显式提供。
     */
    fun fromCredentialJson(credentialJson: String, fallback: Session? = null): Session {
        val root = wire.parseToJsonElement(credentialJson).jsonObject
        val musicid = root.longField("musicid") ?: 0L
        require(musicid > 0L) { "Credential missing valid musicid" }
        if (fallback != null) {
            require(musicid == fallback.musicid) { "Refreshed credential musicid mismatch" }
        }
        val musickey = root.stringField("musickey")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Credential missing musickey")

        val strMusicId = root.stringField("str_musicid")?.takeIf { it.isNotBlank() }
            ?: fallback?.str_musicid?.takeIf { it.isNotBlank() }
            ?: musicid.toString()
        val encryptUin = root.stringField("encrypt_uin", "encryptUin")?.takeIf { it.isNotBlank() }
            ?: fallback?.encryptUin?.takeIf { it.isNotBlank() }
        val refreshKey = root.stringField("refresh_key")?.takeIf { it.isNotBlank() }
            ?: fallback?.refresh_key?.takeIf { it.isNotBlank() }
        val refreshToken = root.stringField("refresh_token")?.takeIf { it.isNotBlank() }
            ?: fallback?.refresh_token?.takeIf { it.isNotBlank() }
        val accessToken = root.stringField("access_token")?.takeIf { it.isNotBlank() }
            ?: fallback?.access_token?.takeIf { it.isNotBlank() }
        val openid = root.stringField("openid")?.takeIf { it.isNotBlank() }
            ?: fallback?.openid?.takeIf { it.isNotBlank() }

        val rawCreateTime = root.longField("musickey_create_time", "musickeyCreateTime")
        val rawExpiresIn = root.longField("key_expires_in", "keyExpiresIn")
        val rawExpiredAt = root.longField("expired_at")

        // 与库换票门面一致，兼容毫秒级创建时间。Session 与刷新计算统一使用秒。
        val createTime = rawCreateTime?.takeIf { it > 0L }
            ?.let { if (it >= 1_000_000_000_000L) it / MILLIS_PER_SECOND else it }
            ?: fallback?.musickeyCreateTime?.takeIf { it > 0L }
        val expiresIn = rawExpiresIn?.takeIf { it > 0L }
            ?: run {
                if (createTime != null && rawExpiredAt != null && rawExpiredAt > createTime) {
                    rawExpiredAt - createTime
                } else {
                    fallback?.keyExpiresIn?.takeIf { it > 0L }
                }
            }
        val loginType = root.intField("login_type", "loginType")?.takeIf { it != 0 }
            ?: fallback?.loginType

        return Session(
            musicid = musicid,
            musickey = musickey,
            str_musicid = strMusicId,
            encryptUin = encryptUin,
            refresh_key = refreshKey,
            refresh_token = refreshToken,
            access_token = accessToken,
            openid = openid,
            musickeyCreateTime = createTime,
            keyExpiresIn = expiresIn,
            loginType = loginType,
        )
    }

    private fun JsonObject.stringField(vararg names: String): String? {
        for (name in names) {
            val primitive = get(name) as? JsonPrimitive ?: continue
            val content = primitive.contentOrNull ?: continue
            if (content.isNotEmpty()) return content
        }
        return null
    }

    private fun JsonObject.longField(vararg names: String): Long? {
        for (name in names) {
            val primitive = get(name) as? JsonPrimitive ?: continue
            primitive.longOrNull?.let { return it }
            primitive.contentOrNull?.toLongOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.intField(vararg names: String): Int? {
        for (name in names) {
            val primitive = get(name) as? JsonPrimitive ?: continue
            primitive.intOrNull?.let { return it }
            primitive.contentOrNull?.toIntOrNull()?.let { return it }
        }
        return null
    }
}
