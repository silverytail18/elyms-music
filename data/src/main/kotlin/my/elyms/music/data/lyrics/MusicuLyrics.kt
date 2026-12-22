package my.elyms.music.data.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import my.elyms.music.data.catalog.CatalogFailure
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.*

/** 公开歌曲的匿名请求。由宿主提供当前代次，登录态传输只能由账号层另行注入。 */
fun publicLyrics(currentScope: () -> AccountScope?): LyricsPort =
    MusicuLyrics(currentScope) { AnonymousPost }

internal class MusicuLyrics(
    private val currentScope: () -> AccountScope?,
    private val authorized: (AccountScope) -> Post
) : LyricsPort {
    private var guardScope: AccountScope? = null
    private var guard = SchemaGuard()
    private var paused = false

    override suspend fun lyrics(scope: AccountScope, trackId: Long): LyricsResult {
        currentCoroutineContext().ensureActive()
        synchronized(this) {
            if (currentScope() != scope) return LyricsResult.Failed(LyricsError.STALE_SCOPE)
            if (trackId <= 0) return LyricsResult.Failed(LyricsError.NEEDS_REVIEW)
            if (guardScope != scope) {
                guardScope = scope
                guard = SchemaGuard()
                paused = false
            }
            if (paused) return LyricsResult.Failed(LyricsError.SCHEMA_CHANGED)
        }

        var kind = ResultKind.Success
        val result = try {
            checked {
                val post = authorized(scope)
                withContext(Dispatchers.Default) {
                    val call = Requests.lyrics(
                        Lyrics(songId = trackId, qrc = 1, trans = 1, roma = 1, type = 1, crypt = 1)
                    ).req_0
                    val body = wire.encodeToString(Request(Common(ct = 19, cv = 2111), call))
                    val data = post.data(body, Operation.LYRICS)
                    ensureActive()
                    data.lyricPayload(trackId).toResult(scope)
                }
            }
        } catch (failure: CatalogFailure) {
            kind = failure.kind
            LyricsResult.Failed(kind.toLyricsError())
        }
        currentCoroutineContext().ensureActive()
        synchronized(this) {
            if (currentScope() != scope || guardScope != scope) return LyricsResult.Failed(LyricsError.STALE_SCOPE)
            paused = guard.record(Operation.LYRICS, trackId.toString(), kind)
        }
        return result
    }
}

// Project fields separately so a wrong JSON type in an optional track cannot reject the main track.
private fun JsonObject.lyricPayload(trackId: Long): LyricPayload {
    if ((get("songID") as? JsonPrimitive)?.longOrNull != trackId) invalid()
    if ("lyric" !in this && "trans" !in this && "roma" !in this) invalid()
    fun field(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
    val lyric = when (get("lyric")) {
        null, JsonNull -> ""
        else -> field("lyric") ?: invalid()
    }
    return LyricPayload(trackId, lyric, field("trans"), field("roma"))
}

private fun LyricPayload.toResult(scope: AccountScope): LyricsResult {
    val decoded = QrcLyricsMapper.decodePayload(this)
    val primary = decoded.lyric
    // EMPTY_INPUT remains an error for the low-level decoder. Only an absent wire field means no track.
    if (primary is QrcLinesResult.Failed && lyric.isNotBlank()) throw CatalogFailure(primary.kind)
    val original = primary.linesByTime()
    if (original.isEmpty() && lyric.isNotBlank()) invalid()
    val translation = decoded.trans.lineTrack()
    val romanization = decoded.roma.lineTrack()
    if (translation.isEmpty() && romanization.isEmpty()) {
        if (original.isEmpty()) return LyricsResult.NoLyrics
        val line = original.singleOrNull()
        if (line != null && line.words.isEmpty() &&
            line.text.trim() in setOf("纯音乐，请欣赏", "纯音乐,请欣赏")) {
            return LyricsResult.Instrumental
        }
    }
    return LyricsResult.Available(
        LyricsDocument(scope, songID, Snapshot(original), translation, romanization)
    )
}

private fun QrcLinesResult?.linesByTime(): List<LyricLine> =
    (this as? QrcLinesResult.Parsed)?.lines.orEmpty()
        .filter { it.text.isNotBlank() }.sortedBy { it.startMs }

private fun QrcLinesResult?.lineTrack() =
    Snapshot(linesByTime().map { TimedLine(it.startMs, it.text) })

private fun ResultKind.toLyricsError() = when (this) {
    ResultKind.Network -> LyricsError.NETWORK
    ResultKind.RegionDenied -> LyricsError.REGION_DENIED
    ResultKind.ChallengeStopped -> LyricsError.CHALLENGE_STOPPED
    ResultKind.Expired -> LyricsError.EXPIRED
    ResultKind.SchemaChanged -> LyricsError.SCHEMA_CHANGED
    ResultKind.NeedsReview -> LyricsError.NEEDS_REVIEW
    ResultKind.ObservedUnknown, ResultKind.Unknown -> LyricsError.UNKNOWN
    ResultKind.Success -> error("Unexpected successful failure")
}
