package my.elyms.music.ui.catalog

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CatalogPort
import my.elyms.music.domain.Library
import my.elyms.music.domain.Playlist
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.Track

/**
 * In-memory fake [CatalogPort] for UI preview and unit tests.
 * Uses only synthetic fake data and never performs real network or account requests.
 */
class FakeCatalogPort(
    private val capturedAtMsProvider: () -> Long = { 1_000L },
) : CatalogPort {

    private val playlistsByScope = mutableMapOf<AccountScope, List<Playlist>>()
    private val likedByScope = mutableMapOf<AccountScope, List<Track>>()
    private val tracksByScopeAndPlaylist = mutableMapOf<Pair<AccountScope, Long>, List<Track>>()

    var playlistsError: Throwable? = null
    var likedError: Throwable? = null
    var tracksError: Throwable? = null

    /**
     * Optional override to simulate a stale/wrong-scope response in tests.
     */
    var overrideResponseScope: AccountScope? = null

    fun setPlaylists(scope: AccountScope, playlists: List<Playlist>) {
        playlistsByScope[scope] = playlists.toList()
    }

    fun setLiked(scope: AccountScope, tracks: List<Track>) {
        likedByScope[scope] = tracks.toList()
    }

    fun setTracks(scope: AccountScope, playlistId: Long, tracks: List<Track>) {
        tracksByScopeAndPlaylist[scope to playlistId] = tracks.toList()
    }

    override suspend fun playlists(scope: AccountScope): Library<Playlist> {
        playlistsError?.let { throw it }
        val responseScope = overrideResponseScope ?: scope
        val items = playlistsByScope[scope].orEmpty()
        return Library(
            scope = responseScope,
            capturedAtMs = capturedAtMsProvider(),
            items = Snapshot(items),
        )
    }

    override suspend fun liked(scope: AccountScope): Library<Track> {
        likedError?.let { throw it }
        val responseScope = overrideResponseScope ?: scope
        val items = likedByScope[scope].orEmpty()
        return Library(
            scope = responseScope,
            capturedAtMs = capturedAtMsProvider(),
            items = Snapshot(items),
        )
    }

    override suspend fun tracks(scope: AccountScope, playlistId: Long): Library<Track> {
        tracksError?.let { throw it }
        val responseScope = overrideResponseScope ?: scope
        val items = tracksByScopeAndPlaylist[scope to playlistId].orEmpty()
        return Library(
            scope = responseScope,
            capturedAtMs = capturedAtMsProvider(),
            items = Snapshot(items),
        )
    }

    companion object {
        fun sample(scope: AccountScope = AccountScope("demo-account", 1L)): FakeCatalogPort {
            return FakeCatalogPort().apply {
                setPlaylists(
                    scope,
                    listOf(
                        Playlist(id = 101L, title = "深夜循环", count = 2),
                        Playlist(id = 102L, title = "通勤清单", count = 1),
                    ),
                )
                setLiked(
                    scope,
                    listOf(
                        Track(id = 201L, title = "示例我喜欢曲目 A"),
                        Track(id = 202L, title = "示例我喜欢曲目 B"),
                    ),
                )
                setTracks(
                    scope,
                    playlistId = 101L,
                    tracks = listOf(
                        Track(id = 301L, title = "歌单示例曲目 1"),
                        Track(id = 302L, title = "歌单示例曲目 2"),
                    ),
                )
                setTracks(
                    scope,
                    playlistId = 102L,
                    tracks = listOf(
                        Track(id = 303L, title = "通勤示例曲目 1"),
                    ),
                )
            }
        }
    }
}
