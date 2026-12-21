package my.elyms.music.source

import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.*
import my.elyms.music.data.protocol.PlaybackApi
import my.elyms.music.data.protocol.PlaybackFailure
import my.elyms.music.data.protocol.playbackError
import my.elyms.music.domain.*

// Only the source module can inspect a ticket. Never place a ticket in a snapshot or exception.
internal class Ticket(val uri: URI, val vkey: String, val ekey: String?, val expiration: Long?)
internal class Resolution(val availability: Availability, val ticket: Ticket? = null)

private fun stop(reason: Refusal = Refusal.UNCONFIRMED): Nothing = throw PlaybackFailure(reason)
private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: stop()
private fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.number(key: String) = field(key)?.toLongOrNull()
private fun JsonObject.flag(key: String) = when (if (key in this) field(key) ?: stop() else null) {
    "true", "1" -> true
    "false", "0", null -> false
    else -> stop()
}

private fun metadata(id: Long, song: JsonObject): Metadata {
    if (song.flag("regionDenied")) stop(Refusal.REGION)
    if (song.number("id") != id) stop()
    val action = song.obj("action")
    val switches = action.number("switch") ?: stop()
    if (switches < 0) stop()
    if ((switches and 0x8000000L) != 0L) stop(Refusal.REMOVED)
    val paid = when (song.obj("pay").number("pay_play")) {
        0L -> false
        1L -> true
        else -> stop()
    }
    val file = song.obj("file")
    val begin = file.number("try_begin")
    val end = file.number("try_end")
    val clip = if ((file.number("size_try") ?: 0) > 0 && begin != null && end != null &&
        begin >= 0 && end > begin) Availability.Preview(begin, end) else null
    val sizes = mapOf(Quality.SQ to file.number("size_flac"), Quality.HQ to file.number("size_320mp3"),
        Quality.STANDARD to file.number("size_96aac"))
    if (sizes.values.any { it != null && it < 0 }) stop()
    val identifier = Regex("[A-Za-z0-9]{1,64}")
    return Metadata(song.field("mid")?.takeIf(identifier::matches) ?: stop(),
        file.field("media_mid")?.takeIf(identifier::matches) ?: stop(),
        song.field("type")?.toIntOrNull() ?: stop(), paid, false, false, sizes, clip)
}

internal fun filename(grant: Availability, media: String): String = when (grant) {
    is Availability.Preview -> "RS02$media.mp3"
    is Availability.Full -> when (grant.requested) {
        Quality.SQ -> "F0M0$media.mflac"
        Quality.HQ -> "M800$media.mp3"
        Quality.STANDARD -> "C400$media.m4a"
    }
    is Availability.Blocked -> stop(grant.reason)
}

private fun address(data: JsonObject, file: String, path: String): URI {
    if (path.substringBefore('?') != file || '#' in path || '\\' in path) stop()
    val hosts = data["sip"] as? JsonArray ?: stop()
    val base = if (hosts.isEmpty()) "https://isure.stream.qqmusic.qq.com/" else
        hosts.firstNotNullOfOrNull { entry ->
            (entry as? JsonPrimitive)?.contentOrNull?.takeIf {
                it.matches(Regex("https://[a-zA-Z0-9-]+[.]stream[.]qqmusic[.]qq[.]com/"))
            }
        } ?: stop()
    return try {
        URI(base + path)
    } catch (_: URISyntaxException) {
        stop()
    }
}

private fun resolveItem(track: Metadata, grant: Availability, file: String, data: JsonObject): Resolution {
    playbackError(data.field("retcode")?.toIntOrNull(), false, data.flag("regionDenied"))?.let { stop(it) }
    val item = (data["midurlinfo"] as? JsonArray)?.singleOrNull() as? JsonObject ?: stop()
    if (item.field("songmid") != track.song || item.field("filename") != file) stop()
    val path = item.field("purl")
    playbackError(item.field("result")?.toIntOrNull(), true, item.flag("regionDenied"),
        path.isNullOrBlank())?.let { stop(it) }
    if (path.isNullOrBlank()) stop()
    val preview = grant is Availability.Preview || data.flag("preview") || item.flag("preview")
    val confirmed = if (preview) track.preview ?: stop() else grant
    val token = item.field("vkey")?.takeIf { it.isNotBlank() } ?: stop()
    val key = item.field("ekey")?.takeIf { it.isNotBlank() }
    if (file.startsWith("F0M0") && key == null) stop()
    return Resolution(confirmed, Ticket(address(data, file, path), token, key, data.number("expiration")))
}

internal class PlaybackResolver(
    private val detail: suspend (Long) -> JsonObject,
    private val locate: suspend (String, Int, String) -> JsonObject
) {
    constructor(api: PlaybackApi = PlaybackApi()) : this(api::detail, api::locate)

    suspend fun resolve(trackId: Long, preferred: Quality): Resolution = try {
        val track = metadata(trackId, detail(trackId))
        when (val plan = select(track, preferred)) {
            is Plan.Stop -> stop(plan.reason)
            is Plan.Request -> {
                val file = filename(plan.grant, track.media)
                resolveItem(track, plan.grant, file, locate(track.song, track.type, file))
            }
        }
    } catch (failure: PlaybackFailure) {
        Resolution(Availability.Blocked(failure.reason))
    }
}
