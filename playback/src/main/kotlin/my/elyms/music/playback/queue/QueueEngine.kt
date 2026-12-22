package my.elyms.music.playback.queue

import java.util.ArrayDeque
import java.util.Collections
import java.util.Random
import java.util.UUID
import my.elyms.music.domain.PlaybackQueue
import my.elyms.music.domain.QueueItem
import my.elyms.music.domain.QueueSnapshot
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot

internal fun QueueSnapshot.jumpingTo(entryId: UUID): QueueSnapshot? {
    val old = currentEntryId ?: return null
    if (old == entryId) return this
    if (entryId !in order) return null
    return copy(
        currentEntryId = entryId,
        history = Snapshot((history + old).takeLast(QueueSnapshot.HISTORY_LIMIT))
    )
}

class QueueEngine : PlaybackQueue {
    private val lock = Any()
    @Volatile private var state = QueueSnapshot()
    private val observers = mutableSetOf<Subscription>()
    private val pending = ArrayDeque<() -> Unit>()
    private var draining = false

    private inner class Subscription(val listener: (QueueSnapshot) -> Unit) : AutoCloseable {
        override fun close() {
            synchronized(lock) { observers.remove(this) }
        }

        fun deliver(value: QueueSnapshot) {
            if (!synchronized(lock) { this in observers }) return
            try {
                listener(value)
            } catch (failure: Throwable) {
                close()
                if (failure !is Exception) throw failure
            }
        }
    }

    // One writer drains after unlocking, including notifications caused by reentrant calls.
    private fun <T> transaction(block: () -> T): T {
        val result: T
        synchronized(lock) {
            result = block()
            if (draining || pending.isEmpty()) return result
            draining = true
        }
        var ownsDrain = true
        var firstFailure: Throwable? = null
        try {
            while (true) {
                val notify = synchronized(lock) {
                    // Release atomically with the empty check. Another writer may take over immediately.
                    pending.pollFirst().also {
                        if (it == null) {
                            draining = false
                            ownsDrain = false
                        }
                    }
                } ?: break
                try {
                    notify()
                } catch (failure: Throwable) {
                    if (firstFailure == null) firstFailure = failure
                }
            }
        } finally {
            if (ownsDrain) synchronized(lock) { draining = false }
        }
        firstFailure?.let { throw it }
        return result
    }

    private fun publish(next: QueueSnapshot) {
        if (state == next) return
        state = next
        observers.forEach { observer -> pending.add { observer.deliver(next) } }
    }

    override fun observe(listener: (QueueSnapshot) -> Unit): AutoCloseable = transaction {
        val subscription = Subscription(listener)
        val initial = state
        observers.add(subscription)
        pending.add { subscription.deliver(initial) }
        subscription
    }

    override fun snapshot() = state

    private fun QueueSnapshot.item(id: UUID?) = items.firstOrNull { it.entryId == id }

    override fun current() = state.run { item(currentEntryId) }

    override fun peekNext(auto: Boolean): QueueItem? = state.run {
        val id = currentEntryId ?: return null
        if (auto && repeatMode == RepeatMode.ONE) return item(id)
        val next = order.getOrNull(order.indexOf(id) + 1)
            ?: if (repeatMode == RepeatMode.ALL) order.first() else return null
        item(next)
    }

    // 在同一事务中读写，避免用旧快照覆盖其他线程刚提交的编辑。
    internal fun jumpTo(entryId: UUID): Boolean = transaction {
        val next = state.jumpingTo(entryId) ?: return@transaction false
        if (next !== state) publish(next)
        true
    }

    override fun moveNext(auto: Boolean): QueueItem? = transaction {
        val next = peekNext(auto) ?: return@transaction null
        val old = checkNotNull(state.currentEntryId)
        if (next.entryId != old) {
            publish(state.copy(
                currentEntryId = next.entryId,
                history = Snapshot((state.history + old).takeLast(QueueSnapshot.HISTORY_LIMIT))
            ))
        }
        next
    }

    override fun movePrevious(): QueueItem? = transaction {
        val id = state.history.lastOrNull() ?: return@transaction null
        publish(state.copy(currentEntryId = id, history = Snapshot(state.history.dropLastWhile { it == id })))
        state.item(id)
    }

    override fun enqueueNext(item: QueueItem) = enqueue(item, true)
    override fun enqueueLast(item: QueueItem) = enqueue(item, false)

    private fun enqueue(item: QueueItem, next: Boolean) = transaction {
        if (item.entryId in state.order) return@transaction false
        val id = state.currentEntryId
        val items = state.items.toMutableList()
        val order = state.order.toMutableList()
        items.add(if (next) items.indexOfFirst { it.entryId == id } + 1 else items.size, item)
        order.add(if (next) order.indexOf(id) + 1 else order.size, item.entryId)
        publish(state.copy(
            items = Snapshot(items), order = Snapshot(order), currentEntryId = id ?: item.entryId
        ))
        true
    }

    override fun remove(entryId: UUID) = transaction {
        val index = state.order.indexOf(entryId)
        if (index < 0) return@transaction false
        val order = state.order - entryId
        val current = if (entryId == state.currentEntryId) {
            order.getOrNull(index) ?: order.lastOrNull()
        } else state.currentEntryId
        publish(state.copy(
            items = Snapshot(state.items.filterNot { it.entryId == entryId }),
            order = Snapshot(order), currentEntryId = current,
            history = Snapshot(state.history.filterNot { it == entryId }.dropLastWhile { it == current })
        ))
        true
    }

    override fun move(fromIndex: Int, toIndex: Int) = transaction {
        if (fromIndex !in state.items.indices || toIndex !in state.items.indices) return@transaction false
        val items = state.items.toMutableList()
        items.add(toIndex, items.removeAt(fromIndex))
        publish(state.copy(
            items = Snapshot(items),
            order = if (state.shuffle) state.order else Snapshot(items.map { it.entryId })
        ))
        true
    }

    override fun clear() = transaction {
        publish(QueueSnapshot(repeatMode = state.repeatMode, shuffle = state.shuffle, seed = state.seed))
    }

    override fun setRepeatMode(mode: RepeatMode) = transaction {
        publish(state.copy(repeatMode = mode))
    }

    override fun setShuffle(enabled: Boolean, seed: Long) = transaction {
        if (state.shuffle == enabled && state.seed == seed) return@transaction
        val order = state.items.map { it.entryId }.toMutableList()
        if (enabled) {
            state.currentEntryId?.let { current ->
                order.remove(current)
                Collections.shuffle(order, Random(seed))
                order.add(0, current)
            }
        }
        publish(state.copy(shuffle = enabled, seed = seed, order = Snapshot(order)))
    }

    override fun restore(snapshot: QueueSnapshot) = transaction {
        val valid = snapshot.isValid()
        publish(if (valid) snapshot else QueueSnapshot())
        valid
    }
}
