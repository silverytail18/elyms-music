package my.elyms.music.data.protocol

import java.security.SecureRandom
import kotlinx.serialization.json.*
import my.elyms.music.data.catalog.CatalogFailure
import my.elyms.music.domain.Refusal
import my.elyms.music.sourceapi.PlaybackSourcePort

class PlaybackFailure(val reason: Refusal) : Exception()

/**
 * 仅限 `:source` 模块经 ServiceLoader 注册的受控取源装配 SPI。
 * 宿主不直接持有实名 [PlaybackApi]，也不注入材料回调。
 */
interface PlaybackSourceProvider {
    fun create(api: PlaybackApi, allowDisk: Boolean = false): PlaybackSourcePort
}

// Narrow transport capability for :source. No address construction or persistence here.
class PlaybackApi internal constructor(
    private val post: Post,
    private val uin: String = "0"
) {
    constructor() : this(AnonymousPost, "0")

    private suspend fun request(body: String): JsonObject = try {
        checked { post.data(body, Operation.PLAYBACK) }
    } catch (error: CatalogFailure) {
        throw PlaybackFailure(error.kind.refusal())
    }

    suspend fun detail(id: Long): JsonObject {
        val data = request(Call("music.pf_song_detail_svr", "get_song_detail_yqq", mapOf("song_id" to id)).body())
        return data["track_info"] as? JsonObject ?: throw PlaybackFailure(Refusal.UNCONFIRMED)
    }

    suspend fun locate(mid: String, type: Int, filename: String): JsonObject {
        val guid = (1_000_000_000L + SecureRandom().nextLong().ushr(1) % 9_000_000_000L).toString()
        val params = Files(uin, guid, listOf(filename), listOf(mid), listOf(type))
        return request(Requests.playback(params, filename.startsWith("F0M0")).req_0.body())
    }
}

private fun ResultKind.refusal() = when (this) {
    ResultKind.RegionDenied -> Refusal.REGION
    ResultKind.ChallengeStopped -> Refusal.CHALLENGE
    ResultKind.Network -> Refusal.NETWORK
    ResultKind.ObservedUnknown, ResultKind.Unknown -> Refusal.UNKNOWN
    else -> Refusal.UNCONFIRMED
}

fun playbackError(code: Int?, item: Boolean, region: Boolean = false, empty: Boolean = false): Refusal? {
    val signals = buildSet {
        if (region) add(Signal.REGION)
        if (empty) add(Signal.EMPTY_ADDRESS)
    }
    val kind = classify(Operation.PLAYBACK, if (item) Layer.ITEM else Layer.DATA, code, signals)
    return if (kind.stopAutomatic) kind.refusal() else null
}
