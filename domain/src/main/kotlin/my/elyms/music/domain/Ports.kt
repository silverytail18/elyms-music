package my.elyms.music.domain

import java.util.Collections

data class AccountScope(val accountKey: String, val generation: Long)
data class AccountSnapshot(val scope: AccountScope, val nickname: String)
data class Playlist(val id: Long, val title: String, val count: Int)
data class Track(val id: Long, val title: String)
data class TimedWord(val startMs: Long, val endMs: Long, val text: String)
data class LyricLine(val startMs: Long, val text: String, val words: Snapshot<TimedWord>)

class Snapshot<T>(items: Collection<T>) : List<T> by Collections.unmodifiableList(ArrayList(items)) {
    override fun equals(other: Any?) = other is List<*> && size == other.size &&
        indices.all { get(it) == other[it] }
    override fun hashCode() = fold(1) { hash, item -> 31 * hash + item.hashCode() }
}

data class Library<T>(val scope: AccountScope, val capturedAtMs: Long, val items: Snapshot<T>)

interface AccountPort {
    suspend fun current(): AccountSnapshot?
    suspend fun logout(expected: AccountScope)
}

interface CatalogPort {
    suspend fun playlists(scope: AccountScope): Library<Playlist>
    suspend fun liked(scope: AccountScope): Library<Track>
    suspend fun tracks(scope: AccountScope, playlistId: Long): Library<Track>
}

interface LyricsPort {
    suspend fun lyrics(scope: AccountScope, trackId: Long): Library<LyricLine>?
}
