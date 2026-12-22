package my.elyms.music.playback

import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import my.elyms.music.domain.*
import my.elyms.music.playback.queue.QueueEngine
import my.elyms.music.playback.queue.jumpingTo

/** 与引擎共用队列和串行调度器。trackInfo 只查内存。替换 QueueEngine 时所有写入须在引擎线程串行提交。 */
class EngineQueuePort(
    private val engine: PlaybackEngine,
    private val queue: PlaybackQueue,
    private val trackInfo: (QueueItem) -> PlayerTrackInfo?
) : QueuePort {
    init {
        require(queue === engine.queue)
    }

    private data class Status(val item: QueueItem?, val availability: Availability, val error: PlayerError?)

    private fun status() = Status(
        engine.selectedItem,
        engine.availability,
        if (engine.phase == Phase.Error) engine.error?.let { PlayerError.valueOf(it.name) } ?: PlayerError.UNKNOWN
        else null
    )

    private fun entries(state: QueueSnapshot, status: Status) = Snapshot(state.items.map { item ->
        val info = try {
            trackInfo(item)?.takeIf { it.trackId == item.trackId && it.mediaId == item.mediaId }
        } catch (_: Exception) {
            null
        }
        val current = item.entryId == state.currentEntryId
        // 队列先于引擎切换期间，不能把上一条的权益或错误附给新条目。
        if (current && item == status.item) {
            QueueEntryView(item.entryId, info, true, status.availability, status.error)
        } else QueueEntryView(item.entryId, info, current)
    })

    override fun snapshot() = entries(queue.snapshot(), status())

    override fun observe(listener: (Snapshot<QueueEntryView>) -> Unit): AutoCloseable {
        var lastStatus = status()
        var last = entries(queue.snapshot(), lastStatus)
        listener(last)

        fun publish(nextStatus: Status) {
            lastStatus = nextStatus
            val next = entries(queue.snapshot(), nextStatus)
            if (last != next) {
                last = next
                listener(next)
            }
        }

        val job = engine.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val subscription = queue.observe { launch { publish(status()) } }
            try {
                // 取源结果及播放失败不会改变队列。只采样当前源，进度变化无需扫描整张列表。
                while (isActive) {
                    delay(200)
                    val next = status()
                    if (next != lastStatus) publish(next)
                }
            } finally {
                subscription.close()
            }
        }
        return AutoCloseable { job.cancel() }
    }

    override fun jumpTo(entryId: UUID): Boolean {
        val accepted = if (queue is QueueEngine) queue.jumpTo(entryId) else {
            // 仅实现 T11 的串行队列没有绝对定位方法。合法快照一次提交，不逐首推进。
            val state = queue.snapshot()
            val next = state.jumpingTo(entryId) ?: return false
            next === state || queue.restore(next)
        }
        if (accepted) engine.reconcile()
        return accepted
    }

    override fun move(fromIndex: Int, toIndex: Int) = queue.move(fromIndex, toIndex)

    override fun remove(entryId: UUID): Boolean {
        if (!queue.remove(entryId)) return false
        engine.reconcile()
        return true
    }
}
