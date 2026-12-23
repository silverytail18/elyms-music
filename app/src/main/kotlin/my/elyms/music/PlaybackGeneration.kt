package my.elyms.music

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import my.elyms.music.data.history.HistoryStore
import my.elyms.music.data.queue.PositionStore
import my.elyms.music.data.settings.SettingsStore
import my.elyms.music.domain.*
import my.elyms.music.playback.*
import my.elyms.music.playback.queue.QueueEngine
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.history.QueuePlayerHistoryReplayCommand

internal val GUEST = AccountScope("guest", 0)

/**
 * 仅在凭据库确认损坏并推进代次复归空态时调用：先原子改名隔离旧账号分区目录，再尽力清理，
 * 确保即使旧文件短暂被占用，新代重登也绝不会读到残留历史、设置、断点或缓存。
 */
internal fun isolateResidualAccountPartitions(filesDir: File, cacheDir: File) {
    for (base in listOf(filesDir, cacheDir)) {
        val accountsDir = base.resolve("accounts")
        if (!accountsDir.exists()) continue
        val quarantine = base.resolve("accounts-quarantine-${UUID.randomUUID()}")
        val target = if (accountsDir.renameTo(quarantine)) quarantine else accountsDir
        try {
            target.deleteRecursively()
        } catch (_: Exception) {
            // 改名已完成隔离，后续清理尽力执行。
        }
    }
}

/** 访客没有私人曲库。公开推荐走同一 MusicCatalog 的 BrowsePort。 */
internal object GuestLibrary : CatalogPort {
    private fun <T> empty(scope: AccountScope): Library<T> {
        require(scope == GUEST)
        return Library(scope, System.currentTimeMillis(), Snapshot(emptyList()))
    }

    override suspend fun playlists(scope: AccountScope) = empty<Playlist>(scope)
    override suspend fun liked(scope: AccountScope) = empty<Track>(scope)
    override suspend fun tracks(scope: AccountScope, playlistId: Long) = empty<Track>(scope)
}

internal class PlaybackGeneration(
    app: Context,
    val scope: AccountScope,
    val catalog: MusicCatalog,
    val lyrics: LyricsPort,
    val sources: PlaybackSourcePort
) {
    private val partition = if (scope == GUEST) "guest" else {
        val digest = MessageDigest.getInstance("SHA-256").digest(scope.accountKey.toByteArray())
        "accounts/" + digest.joinToString("") { "%02x".format(it) } + "-" + scope.generation
    }
    private val root = app.filesDir.resolve(partition)
    private val historyStore = HistoryStore(root.resolve("history"), scope)
    private val positionStore = PositionStore(root.resolve("positions"))
    private var revoked = false
    val positions = object : PositionPort {
        override fun load(entryId: UUID) = synchronized(positionStore) {
            if (revoked) null else positionStore.load(entryId)
        }
        override fun save(entryId: UUID, position: ResumePosition?) = synchronized(positionStore) {
            !revoked && positionStore.save(entryId, position)
        }
    }
    val cache = PlaybackCache(app, app.cacheDir.resolve(partition).resolve("cipher"))
    val settings = SettingsStore(root.resolve("settings"), scope, cache::clear)
    val queue = QueueEngine()
    private val metadata = ConcurrentHashMap<Pair<Long, String>, PlayerTrackInfo>()
    val history = PlaybackHistory(scope, historyStore, ::info)

    fun info(item: QueueItem) = metadata[item.trackId to item.mediaId]
    fun remember(info: PlayerTrackInfo) {
        metadata[info.trackId to info.mediaId] = info
    }

    /** 历史跨进程保留。只在装配时读盘，播放器和队列的查询始终在主线程读内存。 */
    private var restored = false
    suspend fun restoreTitles() {
        if (restored) return
        val records = withContext(Dispatchers.IO) { history.snapshot(scope).byTrack }
        for ((entry) in records) {
            remember(PlayerTrackInfo(entry.trackId, entry.mediaId, entry.title,
                entry.artist, entry.album, entry.coverKey))
        }
        restored = true
    }

    /** 仅在账号层确认旧代失效且服务销毁后调用，撤销异步尾写。 */
    suspend fun destroy() {
        check(scope != GUEST)
        synchronized(positionStore) { revoked = true }
        repeat(4) { attempt ->
            if (attempt > 0) delay(500L * attempt)
            val historyGone = historyStore.destroy()
            val settingsGone = settings.destroy()
            val positionsGone = root.resolve("positions").deleteRecursively()
            val cacheGone = cache.clear() == CacheClearResult.CLEARED
            if (historyGone && settingsGone && positionsGone && cacheGone) return
        }
    }
}

/** 服务每次创建只装配一对端口，所有界面共用。 */
internal class EnginePorts(val generation: PlaybackGeneration, engine: PlaybackEngine) {
    val player = EnginePlayerPort(engine, generation::info)
    val queue = EngineQueuePort(engine, generation.queue, generation::info)
    val replay = QueuePlayerHistoryReplayCommand(generation.queue, player)

    fun select(row: CatalogRowItem) {
        if (row.id <= 0) return
        // 现有目录只给数值歌曲 ID。使用其十进制串作本地稳定标识，取源仍走 trackId。
        val info = PlayerTrackInfo(row.id, row.id.toString(), row.title)
        generation.remember(info)
        replay.replay(info.trackId, info.mediaId)
    }
}
