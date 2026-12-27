package my.elyms.music.domain

import java.util.Collections

data class AccountScope(val accountKey: String, val generation: Long)
data class AccountSnapshot(val scope: AccountScope, val nickname: String)
data class Playlist(val id: Long, val title: String, val count: Int)
data class Track(val id: Long, val title: String)

/** 主轨字片段。startMs 含、endMs 不含，均为整曲绝对毫秒，text 保留片段原文。 */
data class TimedWord(val startMs: Long, val endMs: Long, val text: String) {
    override fun toString() = "TimedWord(redacted)"
}

/** 主轨行。startMs 为整曲绝对毫秒，text 为完整行。words 为空时只做行级高亮，否则按原序拼成 text。 */
data class LyricLine(val startMs: Long, val text: String, val words: Snapshot<TimedWord>) {
    override fun toString() = "LyricLine(redacted)"
}

class Snapshot<T>(items: Collection<T>) : List<T> by Collections.unmodifiableList(ArrayList(items)) {
    override fun equals(other: Any?) = other is List<*> && size == other.size &&
        indices.all { get(it) == other[it] }
    override fun hashCode() = fold(1) { hash, item -> 31 * hash + item.hashCode() }
}

data class Library<T>(val scope: AccountScope, val capturedAtMs: Long, val items: Snapshot<T>)

interface AccountPort {
    suspend fun current(): AccountSnapshot?
    suspend fun logout(expected: AccountScope)
    /** 当最近一次会话因凭据过期或老会话降级而失效时返回脱敏提示文案，否则为 null。 */
    fun sessionExpiredNotice(): String? = null
}

interface CatalogPort {
    suspend fun playlists(scope: AccountScope): Library<Playlist>
    suspend fun liked(scope: AccountScope): Library<Track>
    suspend fun tracks(scope: AccountScope, playlistId: Long): Library<Track>
}

fun interface LyricsPort {
    /**
     * 按当前账号代次 [scope] 与数值歌曲 ID [trackId] 取整曲歌词。切代后丢弃旧结果，取消向上传播。
     * 主轨损坏返回 Failed，缺失则保留可用附轨。翻译与罗马音独立降级，三轨皆空返回 NoLyrics。
     */
    suspend fun lyrics(scope: AccountScope, trackId: Long): LyricsResult
}
