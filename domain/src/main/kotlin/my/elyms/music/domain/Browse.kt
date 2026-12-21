package my.elyms.music.domain

enum class Category { SONG, SINGER, ALBUM, PLAYLIST }
data class CatalogItem(val category: Category, val key: String, val title: String)
data class BrowsePage<T>(val items: Snapshot<T>, val next: Int?, val total: Int? = null)

// Public discovery does not require an account generation. Cursors are opaque to callers.
interface BrowsePort {
    suspend fun recommendations(offset: Int = 0): BrowsePage<CatalogItem>
    suspend fun search(query: String, category: Category, page: Int = 1): BrowsePage<CatalogItem>
    suspend fun songs(collection: CatalogItem, offset: Int = 0): BrowsePage<Track>
}

enum class Quality { STANDARD, HQ, SQ }
enum class Refusal { REGION, REMOVED, PAYMENT, UNKNOWN, NETWORK, CHALLENGE, MISSING, UNCONFIRMED }
enum class Downgrade { TIER_UNAVAILABLE, ACCOUNT_LIMIT }
sealed interface Availability {
    data class Full(val requested: Quality, val reason: Downgrade?) : Availability
    data class Preview(val startMs: Long, val endMs: Long) : Availability
    data class Blocked(val reason: Refusal) : Availability
}

interface MusicCatalog : CatalogPort, BrowsePort
