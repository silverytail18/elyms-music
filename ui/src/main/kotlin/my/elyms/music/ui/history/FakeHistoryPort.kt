package my.elyms.music.ui.history

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryEntry
import my.elyms.music.domain.HistoryPort
import my.elyms.music.domain.HistorySnapshot
import my.elyms.music.domain.Snapshot

/**
 * In-memory fake [HistoryPort] for UI previews and JVM unit tests.
 *
 * Contract semantics aligned with `docs/t18-history-contract.md`:
 * - Maintains snapshots and listeners isolated per [AccountScope].
 * - [observe] immediately replays the current snapshot and removes the listener on close.
 * - Equal frames are deduplicated without pushing redundant callbacks.
 * - [clear] pushes an empty frame when successful, and preserves the original frame on failure.
 */
class FakeHistoryPort : HistoryPort {

    private class Subscription(
        val scope: AccountScope,
        val listener: (HistorySnapshot) -> Unit,
        var active: Boolean = true,
    )

    private val lock = Any()
    private val snapshotsByScope = mutableMapOf<AccountScope, HistorySnapshot>()
    private val subscriptions = mutableListOf<Subscription>()
    private val clearedScopesLog = mutableListOf<AccountScope>()

    @Volatile
    var recordShouldSucceed: Boolean = true

    @Volatile
    var clearShouldSucceed: Boolean = true

    @Volatile
    var clearError: Throwable? = null

    val clearCallCount: Int
        get() = synchronized(lock) { clearedScopesLog.size }

    val clearedScopes: List<AccountScope>
        get() = synchronized(lock) { clearedScopesLog.toList() }

    fun activeObserverCount(scope: AccountScope? = null): Int = synchronized(lock) {
        if (scope == null) subscriptions.size else subscriptions.count { it.scope == scope }
    }

    /**
     * Replaces the current frame for [snapshot.scope] with an explicitly ordered [HistorySnapshot].
     * Suppresses notification if equal to the existing frame.
     */
    fun setSnapshot(snapshot: HistorySnapshot): Boolean {
        val listenersToNotify: List<Subscription>
        synchronized(lock) {
            val previous = snapshotsByScope[snapshot.scope] ?: HistorySnapshot(snapshot.scope)
            if (previous == snapshot) return false
            snapshotsByScope[snapshot.scope] = snapshot
            listenersToNotify = subscriptions.filter { it.active && it.scope == snapshot.scope }
        }
        for (subscription in listenersToNotify) {
            if (subscription.active) {
                subscription.listener(snapshot)
            }
        }
        return true
    }

    override fun record(scope: AccountScope, entry: HistoryEntry): Boolean {
        if (!recordShouldSucceed) return false
        val updated: HistorySnapshot
        val listenersToNotify: List<Subscription>
        synchronized(lock) {
            val current = snapshotsByScope[scope] ?: HistorySnapshot(scope)
            if (current.entries.any { it.entryId == entry.entryId }) {
                return true
            }
            val nextEntries = ArrayList<HistoryEntry>(current.entries.size + 1)
            var inserted = false
            for (existing in current.entries) {
                // Descending by playedAtMs; on equal timestamps, newer writes come first.
                if (!inserted && entry.playedAtMs >= existing.playedAtMs) {
                    nextEntries += entry
                    inserted = true
                }
                nextEntries += existing
            }
            if (!inserted) {
                nextEntries += entry
            }
            updated = HistorySnapshot(scope, Snapshot(nextEntries))
            snapshotsByScope[scope] = updated
            listenersToNotify = subscriptions.filter { it.active && it.scope == scope }
        }
        for (subscription in listenersToNotify) {
            if (subscription.active) {
                subscription.listener(updated)
            }
        }
        return true
    }

    override fun snapshot(scope: AccountScope): HistorySnapshot = synchronized(lock) {
        snapshotsByScope[scope] ?: HistorySnapshot(scope)
    }

    override fun observe(scope: AccountScope, listener: (HistorySnapshot) -> Unit): AutoCloseable {
        val initial: HistorySnapshot
        val subscription = Subscription(scope = scope, listener = listener)
        synchronized(lock) {
            initial = snapshotsByScope[scope] ?: HistorySnapshot(scope)
            subscriptions += subscription
        }
        listener(initial)
        return AutoCloseable {
            synchronized(lock) {
                if (subscription.active) {
                    subscription.active = false
                    subscriptions.remove(subscription)
                }
            }
        }
    }

    override fun clear(scope: AccountScope): Boolean {
        synchronized(lock) {
            clearedScopesLog += scope
        }
        clearError?.let { throw it }
        if (!clearShouldSucceed) {
            return false
        }
        val empty = HistorySnapshot(scope)
        val listenersToNotify: List<Subscription>
        synchronized(lock) {
            val previous = snapshotsByScope[scope] ?: HistorySnapshot(scope)
            snapshotsByScope[scope] = empty
            listenersToNotify = if (previous == empty) {
                emptyList()
            } else {
                subscriptions.filter { it.active && it.scope == scope }
            }
        }
        for (subscription in listenersToNotify) {
            if (subscription.active) {
                subscription.listener(empty)
            }
        }
        return true
    }

    companion object {
        fun sample(
            scope: AccountScope = AccountScope("demo-account", 1L),
            nowMs: Long = 1_766_413_200_000L, // 2025-12-22 14:20 UTC
        ): FakeHistoryPort = FakeHistoryPort().apply {
            val entries = listOf(
                HistoryEntry(
                    trackId = 1001L,
                    mediaId = "demo_media_1001",
                    title = "星海航线",
                    playedAtMs = nowMs - 15 * 60_000L,
                    artist = "示例歌手甲",
                    album = "夜航测试集",
                    coverKey = "cover_demo_1001",
                ),
                HistoryEntry(
                    trackId = 1002L,
                    mediaId = "demo_media_1002",
                    title = "清晨电车",
                    playedAtMs = nowMs - 24 * 60 * 60_000L,
                    artist = "示例歌手乙",
                    album = "城市微光",
                    coverKey = "cover_demo_1002",
                ),
                HistoryEntry(
                    trackId = 1001L,
                    mediaId = "demo_media_1001",
                    title = "星海航线（旧标题）",
                    playedAtMs = nowMs - 48 * 60 * 60_000L,
                    artist = "示例歌手甲",
                    album = "夜航测试集",
                    coverKey = "cover_demo_1001",
                ),
            )
            setSnapshot(HistorySnapshot(scope, Snapshot(entries)))
        }
    }
}
