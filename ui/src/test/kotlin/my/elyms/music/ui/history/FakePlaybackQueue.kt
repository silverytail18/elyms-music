package my.elyms.music.ui.history

import java.util.UUID
import my.elyms.music.domain.PlaybackQueue
import my.elyms.music.domain.QueueItem
import my.elyms.music.domain.QueueSnapshot
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot

/**
 * Lightweight in-memory [PlaybackQueue] fake for history replay unit tests.
 */
class FakePlaybackQueue(
    initialItems: List<QueueItem> = emptyList(),
) : PlaybackQueue {

    private val items = initialItems.toMutableList()
    private var currentId: UUID? = initialItems.firstOrNull()?.entryId
    private val enqueuedNextLog = mutableListOf<QueueItem>()

    var enqueueNextShouldSucceed: Boolean = true

    val recordedEnqueueNext: List<QueueItem>
        get() = enqueuedNextLog.toList()

    override fun current(): QueueItem? = items.firstOrNull { it.entryId == currentId }

    override fun peekNext(auto: Boolean): QueueItem? {
        val index = items.indexOfFirst { it.entryId == currentId }
        if (index < 0 || index + 1 >= items.size) return null
        return items[index + 1]
    }

    override fun moveNext(auto: Boolean): QueueItem? {
        val next = peekNext(auto) ?: return null
        currentId = next.entryId
        return next
    }

    override fun movePrevious(): QueueItem? = null

    override fun enqueueNext(item: QueueItem): Boolean {
        enqueuedNextLog += item
        if (!enqueueNextShouldSucceed) return false
        if (items.any { it.entryId == item.entryId }) return false
        val currentIndex = items.indexOfFirst { it.entryId == currentId }
        if (currentIndex < 0) {
            items.add(item)
            currentId = item.entryId
        } else {
            items.add(currentIndex + 1, item)
        }
        return true
    }

    override fun enqueueLast(item: QueueItem): Boolean {
        if (items.any { it.entryId == item.entryId }) return false
        items.add(item)
        if (currentId == null) currentId = item.entryId
        return true
    }

    override fun remove(entryId: UUID): Boolean = items.removeAll { it.entryId == entryId }

    override fun move(fromIndex: Int, toIndex: Int): Boolean = false

    override fun clear() {
        items.clear()
        currentId = null
    }

    override fun setRepeatMode(mode: RepeatMode) = Unit

    override fun setShuffle(enabled: Boolean, seed: Long) = Unit

    override fun snapshot(): QueueSnapshot = QueueSnapshot(
        items = Snapshot(items),
        currentEntryId = currentId,
    )

    override fun restore(snapshot: QueueSnapshot): Boolean {
        items.clear()
        items.addAll(snapshot.items)
        currentId = snapshot.currentEntryId
        return true
    }

    override fun observe(listener: (QueueSnapshot) -> Unit): AutoCloseable {
        listener(snapshot())
        return AutoCloseable { }
    }
}
