package my.elyms.music.data.account

import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import my.elyms.music.data.protocol.Gateway
import my.elyms.music.data.protocol.Layer
import my.elyms.music.data.protocol.Operation
import my.elyms.music.data.protocol.Playlists
import my.elyms.music.data.protocol.Requests
import my.elyms.music.data.protocol.Response
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.Session
import my.elyms.music.data.protocol.Tracks
import my.elyms.music.data.protocol.body
import my.elyms.music.data.protocol.classify
import my.elyms.music.data.protocol.wire

/**
 * 候选账号验真探针：仅借用候选 [Candidate] 的临时凭据查询「我喜欢」与本人歌单列表，
 * 绝不读取或回退到 AccountVault 当前活动会话，也不回退匿名传输。
 */
internal class MusicuCandidateProbe(
    private val sender: AccountHttpSender = OkHttpAccountSender(),
    private val onVerifiedNickname: (account: String, nickname: String) -> Unit = { _, _ -> }
) : CandidateProbe {
    override fun read(candidate: Candidate): IdentityEvidence? {
        if (candidate.account.isBlank() || candidate.bytes.isEmpty()) return null
        val stored = try {
            decodeStoredSession(candidate.bytes)
        } catch (_: Exception) {
            return null
        }
        val session = stored.session
        val uin = session.musicid.toString()
        if (session.musicid <= 0L || uin != candidate.account || session.musickey.isBlank()) return null

        val cookie = try {
            buildSessionCookie(session)
        } catch (_: Exception) {
            return null
        }
        val encryptedUin = session.encryptUin?.takeIf { it.isNotBlank() } ?: uin

        val liked = fetchLiked(session, encryptedUin, cookie) ?: return null
        val privateLists = fetchPlaylists(session, uin, cookie) ?: return null

        val creator = liked.dirinfo.creator
        val verifiedNick = creator?.takeIf { it.musicid.toString() == uin }?.nick?.trim()?.takeIf { it.isNotEmpty() }
        if (verifiedNick != null) {
            onVerifiedNickname(uin, verifiedNick)
        }

        return IdentityEvidence(
            account = uin,
            liked = liked,
            privateLists = privateLists,
            userConfirmed = true
        )
    }

    private fun fetchLiked(session: Session, encryptedUin: String, cookie: String): Tracks? {
        val rawBody = Requests.liked(encryptedUin, 0, PROBE_PAGE_SIZE).req_0.body()
        val responseBody = executePost(rawBody, session, cookie) ?: return null
        val envelope = try {
            wire.decodeFromString<Response<Tracks>>(responseBody)
        } catch (_: SerializationException) {
            return null
        }
        if (!acceptCode(Operation.DETAIL, Layer.ENVELOPE, envelope.code)) return null
        val call = envelope.req_0 ?: return null
        if (!acceptCode(Operation.DETAIL, Layer.CALL, call.code)) return null
        val data = call.data ?: return null
        if (!acceptCode(Operation.DETAIL, Layer.DATA, data.code)) return null
        if (!acceptCode(Operation.DETAIL, Layer.DATA, data.subcode)) return null
        return data
    }

    private fun fetchPlaylists(session: Session, uin: String, cookie: String): Playlists? {
        val rawBody = Requests.playlists(uin).req_0.body()
        val responseBody = executePost(rawBody, session, cookie) ?: return null
        val envelope = try {
            wire.decodeFromString<Response<Playlists>>(responseBody)
        } catch (_: SerializationException) {
            return null
        }
        if (!acceptCode(Operation.PLAYLISTS, Layer.ENVELOPE, envelope.code)) return null
        val call = envelope.req_0 ?: return null
        if (!acceptCode(Operation.PLAYLISTS, Layer.CALL, call.code)) return null
        return call.data
    }

    private fun executePost(rawBody: String, session: Session, cookie: String): String? {
        val payload = try {
            injectSessionIntoBody(rawBody, session)
        } catch (_: Exception) {
            return null
        }
        val response = try {
            sender.post(Gateway.STANDARD.url, payload, cookie)
        } catch (stopped: AuthStopped) {
            throw stopped
        } catch (_: IOException) {
            return null
        } catch (_: Exception) {
            return null
        }
        return when (response.code) {
            451 -> throw AuthStopped(StopReason.REGION)
            429 -> throw AuthStopped(StopReason.RATE_LIMIT)
            200 -> response.body
            else -> null
        }
    }

    private fun acceptCode(operation: Operation, layer: Layer, code: Int?): Boolean =
        when (classify(operation, layer, code)) {
            ResultKind.Success -> true
            ResultKind.RegionDenied -> throw AuthStopped(StopReason.REGION)
            ResultKind.ChallengeStopped -> throw AuthStopped(StopReason.CHALLENGE)
            else -> false
        }

    private companion object {
        const val PROBE_PAGE_SIZE = 50
    }
}
