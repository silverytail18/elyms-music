@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package my.elyms.music.data.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames

internal val wire = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

internal enum class Gateway(val url: String) {
    STANDARD("https://u.y.qq.com/cgi-bin/musicu.fcg"),
    SIGNED("https://u.y.qq.com/cgi-bin/musics.fcg")
}

@Serializable internal class Request<T>(val comm: Common, val req_0: Call<T>)
@Serializable internal class Common(val tmeLoginType: Int? = null, val ct: Int? = null, val cv: Int? = null, val format: String? = null)
@Serializable internal class Call<T>(val module: String, val method: String, val param: T)
@Serializable internal class Response<T>(val code: Int, val req_0: Reply<T>? = null)
@Serializable internal class Reply<T>(val code: Int, val data: T? = null)

// POST bodies only. Session injection and signing belong to transport.
internal object Requests {
    fun login(code: String) = Request(Common(2), Call("QQConnectLogin.LoginServer", "QQLogin", Exchange(code)))
    fun playlists(owner: String) = Request(Common(), Call(
        "music.musicasset.PlaylistBaseRead", "GetPlaylistByUin", Owner(owner)
    ))
    fun liked(owner: String, offset: Int, size: Int) =
        page(Page(0, 201, offset, size, enc_host_uin = owner))
    fun detail(id: Long, offset: Int, size: Int, directory: Int = 0) =
        page(Page(id, directory, offset, size, onlysonglist = false))
    private fun page(p: Page) = Request(Common(), Call("music.srfDissInfo.DissInfo", "CgiGetDiss", p))
    fun playback(p: Files, encrypted: Boolean) = Request(Common(), if (encrypted)
        Call("music.vkey.GetEVkey", "CgiGetEVkey", p)
    else Call("music.vkey.GetVkey", "UrlGetVkey", p))
    fun lyrics(p: Lyrics) = Request(Common(), Call("music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", p))
}

// Ordinary classes avoid generated toString methods containing session material.
@Serializable internal class Exchange(val code: String)
@Serializable internal class Session(
    val musicid: Long, val musickey: String, val str_musicid: String? = null,
    val encryptUin: String? = null, val refresh_key: String? = null,
    val refresh_token: String? = null, val access_token: String? = null,
    val openid: String? = null, val musickeyCreateTime: Long? = null,
    val keyExpiresIn: Long? = null, val loginType: Int? = null
)

@Serializable internal class Owner(val uin: String)
@Serializable internal class Playlists(val total: Int, val bFinish: Boolean, val v_playlist: List<Directory>)
@Serializable internal class Directory(
    @JsonNames("tid", "dissid") val id: Long,
    @JsonNames("dirId") val dirid: Int,
    @JsonNames("dirName", "dissname", "name") val title: String,
    @JsonNames("songNum", "song_cnt") val songnum: Int? = null,
    val uin: String? = null, val creator: Creator? = null
)
@Serializable internal class Creator(val musicid: Long, val nick: String? = null)
@Serializable internal class Page(
    val disstid: Long, val dirid: Int, val song_begin: Int, val song_num: Int,
    val enc_host_uin: String? = null, val onlysonglist: Boolean? = null,
    val userinfo: Boolean = true, val orderlist: Boolean = true, val tag: Boolean = true
) {
    init { require(song_begin >= 0 && song_num > 0) }
}
@Serializable internal class Tracks(
    val dirinfo: Directory, val songlist: List<Song>, val songlist_size: Int,
    val total_song_num: Int, val hasmore: Int, val code: Int = 0, val subcode: Int = 0
)
@Serializable internal class Song(val id: Long, val mid: String, val title: String)

@Serializable internal class Files(
    val uin: String, val guid: String, val filename: List<String>,
    val songmid: List<String>, val songtype: List<Int>, val ctx: Int = 0
) {
    init { require(filename.isNotEmpty() && filename.size == songmid.size && songmid.size == songtype.size) }
}
// Wire fields only. No URL or key construction in this module.
@Serializable internal class Locations(val midurlinfo: List<Location>, val expiration: Long? = null)
@Serializable internal class Location(
    val songmid: String, val filename: String, val result: Int,
    val purl: String? = null, val vkey: String? = null, val ekey: String? = null
)
@Serializable internal class Lyrics(
    val songId: Long? = null, val songMid: String? = null, val qrc: Int = 0,
    val trans: Int = 0, val roma: Int = 0, val type: Int = 1,
    val lrc_t: Long = 0, val qrc_t: Long = 0, val trans_t: Long = 0, val roma_t: Long = 0,
    val needSingingAnnotations: Boolean = false, val crypt: Int? = null
) {
    init { require((songId == null) != (songMid == null)) }
}
@Serializable internal class LyricPayload(
    val songID: Long, val lyric: String, val trans: String? = null, val roma: String? = null,
    val lrc_t: Long? = null, val qrc_t: Long? = null,
    val trans_t: Long? = null, val roma_t: Long? = null
)
