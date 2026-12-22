package my.elyms.music.playback

import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import my.elyms.music.domain.*
import my.elyms.music.sourceapi.FailureKind

/** scope 与引擎共用串行调度器。trackInfo 只查内存，未命中返回 null。 */
class EnginePlayerPort(
    private val engine: PlaybackEngine,
    private val queue: PlaybackQueue,
    private val scope: CoroutineScope,
    private val trackInfo: (QueueItem) -> PlayerTrackInfo?
) : PlayerPort {
    /** 宿主只提供元数据查询，队列与订阅生命周期直接取自服务引擎。 */
    constructor(engine: PlaybackEngine, trackInfo: (QueueItem) -> PlayerTrackInfo?) :
        this(engine, engine.queue, engine.scope, trackInfo)

    override fun snapshot(): PlayerSnapshot {
        val state = queue.snapshot()
        val item = state.items.firstOrNull { it.entryId == state.currentEntryId }
        val base = PlayerSnapshot(
            entryId = item?.entryId,
            trackInfo = item?.let { selected ->
                trackInfo(selected)?.takeIf { it.trackId == selected.trackId && it.mediaId == selected.mediaId }
            },
            repeatMode = state.repeatMode,
            shuffle = state.shuffle
        )
        if (item == null) return base
        // 外部队列编辑可能先于引擎 reconcile，不能把旧源的状态附到新条目。
        if (item != engine.selectedItem) return base.copy(phase = PlayerPhase.Preparing)
        val availability = engine.availability
        return base.copy(
            phase = PlayerPhase.valueOf(engine.phase.name),
            positionMs = engine.positionMs,
            durationMs = engine.durationMs,
            availability = availability,
            quality = (availability as? Availability.Full)?.requested,
            error = if (engine.phase == Phase.Error) when (engine.error) {
                FailureKind.NETWORK -> PlayerError.NETWORK
                FailureKind.REFUSED -> PlayerError.REFUSED
                FailureKind.DECRYPTION -> PlayerError.DECRYPTION
                FailureKind.DECODE -> PlayerError.DECODE
                FailureKind.UNKNOWN, null -> PlayerError.UNKNOWN
            } else null
        )
    }

    override fun observe(listener: (PlayerSnapshot) -> Unit): AutoCloseable {
        var last = snapshot()
        listener(last)
        fun publish() {
            val next = snapshot()
            if (next != last) {
                last = next
                listener(next)
            }
        }

        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val subscription = queue.observe { launch { publish() } }
            try {
                while (isActive) {
                    delay(200)
                    publish()
                }
            } finally {
                subscription.close()
            }
        }
        return AutoCloseable { job.cancel() }
    }

    override fun play() = engine.play()
    override fun pause() = engine.pause()
    override fun next() = engine.next()
    override fun previous() = engine.previous()
    override fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
    override fun setRepeatMode(mode: RepeatMode) = queue.setRepeatMode(mode)

    override fun setShuffle(enabled: Boolean) {
        val state = queue.snapshot()
        if (state.shuffle != enabled) queue.setShuffle(enabled, if (enabled) Random.nextLong() else state.seed)
    }
}
