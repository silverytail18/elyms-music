package my.elyms.music.playback

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Availability
import my.elyms.music.domain.HistoryEntry
import my.elyms.music.domain.HistoryPort
import my.elyms.music.domain.PlaybackQueue
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.PositionPort
import my.elyms.music.domain.Quality
import my.elyms.music.domain.QueueItem
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.ResumePosition
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.sourceapi.PreparedPlayback
import my.elyms.music.sourceapi.StreamFailure

internal interface Output : AutoCloseable {
    val positionMs: Long
    val durationMs: Long?
    fun load(generation: ReadGeneration, item: QueueItem, prepared: PreparedPlayback, startMs: Long, play: Boolean)
    fun playWhenReady(play: Boolean)
    fun seekTo(positionMs: Long)
    fun clear()
}

enum class Phase { Idle, Preparing, Buffering, Ready, Playing, Paused, Ended, Error }

enum class PreviewAction { STOP, ADVANCE }

data class PreviewEnd(val entryId: UUID, val endMs: Long, val advanced: Boolean)

/** 每个服务固定一个账号代次。trackInfo 仅查内存，写入与断点各用独立串行 IO。 */
class PlaybackHistory internal constructor(
    val account: AccountScope,
    private val port: HistoryPort,
    io: CoroutineDispatcher,
    private val trackInfo: (QueueItem) -> PlayerTrackInfo?
) : HistoryPort by port {
    constructor(
        account: AccountScope,
        port: HistoryPort,
        trackInfo: (QueueItem) -> PlayerTrackInfo? = { null }
    ) : this(account, port, Dispatchers.IO.limitedParallelism(1), trackInfo)

    private val writes = CoroutineScope(io)
    private val writeLock = Any()
    @Volatile private var epoch = Any()

    // UI 与引擎共用本端口。清空与落盘互斥，尚未执行的旧写入也不能复活已清空的历史。
    override fun clear(scope: AccountScope): Boolean = synchronized(writeLock) {
        if (scope != account || !port.clear(scope)) return@synchronized false
        epoch = Any()
        true
    }

    internal fun started(item: QueueItem, now: () -> Long) {
        try {
            val startedIn = epoch
            val time = now()
            val info = try {
                trackInfo(item)?.takeIf { it.trackId == item.trackId && it.mediaId == item.mediaId }
            } catch (_: Exception) {
                null
            }
            writes.launch {
                try {
                    val entry = HistoryEntry(
                        trackId = item.trackId, mediaId = item.mediaId, playedAtMs = time,
                        title = info?.title?.take(HistoryEntry.MAX_TEXT) ?: item.mediaId,
                        artist = info?.artist?.take(HistoryEntry.MAX_TEXT),
                        album = info?.album?.take(HistoryEntry.MAX_TEXT), coverKey = info?.coverKey
                    )
                    synchronized(writeLock) {
                        if (startedIn === epoch) port.record(account, entry)
                    }
                } catch (_: Exception) {
                    // 一次失败不重试，不取消后续记录，也不向播放线程报告私有数据。
                }
            }
        } catch (_: Exception) {
            // 历史采样或投递失败不能中断播放器回执。
        }
    }
}

/** 调用与回执都在同一串行 scope。storeIo 也须串行，确保切回时先写后读。 */
class PlaybackEngine internal constructor(
    internal val queue: PlaybackQueue,
    private val sources: PlaybackSourcePort,
    private val positions: PositionPort,
    private val output: Output,
    internal val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val storeIo: CoroutineDispatcher,
    private val previewAction: PreviewAction = PreviewAction.STOP,
    private val preferred: Quality = Quality.STANDARD,
    private val history: PlaybackHistory? = null,
    private val now: () -> Long = System::currentTimeMillis
) : AutoCloseable {
    var phase = Phase.Idle
        private set
    var error: FailureKind? = null
        private set
    var refusal: Refusal? = null
        private set
    var switchError: FailureKind? = null
        private set
    var lastPreview: PreviewEnd? = null
        private set

    private var item: QueueItem? = null
    private var active: PreparedPlayback? = null
    private var rollback: PreparedPlayback? = null
    private var resumeAt = 0L
    private var token = 0L
    private var generation: ReadGeneration? = null
    private var intent = false
    private var historyRecorded = false
    private var closed = false
    private var request: Job? = null
    private var timeout: Job? = null
    private var seekJob: Job? = null
    private val seek = Seek()
    private val writes = CoroutineScope(storeIo)
    private val subscription = queue.observe { scope.launch { reconcile() } }

    // 仅在引擎线程读取。释放后不读取 Output，避免沿用上一首的位置或时长。
    internal val selectedItem get() = item
    internal val positionMs get() = if (active == null) 0L else output.positionMs.coerceAtLeast(0)
    internal val durationMs get() = when (val source = active) {
        null -> null
        is PreparedPlayback.Preview -> source.durationMs
        else -> output.durationMs?.takeIf { it >= 0 }
    }
    internal val availability: Availability get() = when (val source = active) {
        is PreparedPlayback.Plain -> source.grant
        is PreparedPlayback.Encrypted -> source.grant
        is PreparedPlayback.Preview -> source.window
        else -> Availability.Blocked(if (phase == Phase.Error) refusal ?: Refusal.UNKNOWN else Refusal.UNCONFIRMED)
    }

    // 队列命令提交后可在引擎线程立即跟进，随后到达的队列通知按当前项去重。
    internal fun reconcile() {
        if (closed) return
        val selected = queue.current()
        if (selected != item) select(selected)
    }

    fun play() {
        if (closed) return
        intent = true
        val current = queue.current()
        if (current != item || phase == Phase.Idle || phase == Phase.Ended || phase == Phase.Error) select(current)
        else if (active != null) output.playWhenReady(true)
    }

    fun pause() {
        if (closed) return
        intent = false
        if (active != null) {
            output.playWhenReady(false)
            phase = Phase.Paused
            checkpoint()
        }
    }

    fun stop() {
        if (closed) return
        intent = false
        checkpoint()
        releaseSource()
        phase = Phase.Idle
    }

    fun next() {
        if (!closed) queue.moveNext(auto = false)?.let { select(it) }
    }

    fun previous() {
        if (!closed) queue.movePrevious()?.let { select(it) }
    }

    private fun select(selected: QueueItem?, restart: Boolean = false) {
        val old = item
        if (old != null && queue.snapshot().items.none { it == old }) save(old, null)
        else checkpoint()
        releaseSource()
        item = selected
        // 仅重新选曲开启下一次记录。切档和回滚走 load，保持同一播放周期。
        historyRecorded = false
        error = null
        refusal = null
        switchError = null
        if (selected == null) {
            intent = false
            phase = Phase.Idle
            return
        }
        phase = Phase.Preparing
        prepare(selected, preferred, switching = false, restart = restart)
    }

    fun switchQuality(quality: Quality) {
        val current = item ?: return
        val old = active ?: return
        if (old is PreparedPlayback.Preview || rollback != null || phase == Phase.Buffering) return
        request?.cancel()
        timeout?.cancel()
        switchError = null
        prepare(current, quality, switching = true, restart = false)
        timeout = scope.launch {
            delay(5_000)
            request?.cancel()
            if (rollback != null) failed(token, FailureKind.NETWORK)
            else switchError = FailureKind.NETWORK
        }
    }

    private fun prepare(current: QueueItem, quality: Quality, switching: Boolean, restart: Boolean) {
        request = scope.launch {
            var pending: PreparedPlayback? = null
            try {
                val start = if (switching || restart) 0L else withContext(storeIo) {
                    positions.load(current.entryId)?.positionMs ?: 0L
                }
                // 在 IO 块内登记所有权，切回主线程前发生取消也能在 finally 释放。
                withContext(io) { pending = sources.prepare(current.trackId, quality) }
                if (!isActive || closed || current != queue.current()) return@launch
                val result = checkNotNull(pending)
                if (result is PreparedPlayback.Rejected) {
                    if (!switching) refusal = result.reason
                    throw StreamFailure(if (result.reason == Refusal.NETWORK) FailureKind.NETWORK else FailureKind.REFUSED)
                }
                if (switching) {
                    val tier = when (result) {
                        is PreparedPlayback.Plain -> result.grant.requested
                        is PreparedPlayback.Encrypted -> result.grant.requested
                        else -> null
                    }
                    if (tier != quality) throw StreamFailure(FailureKind.REFUSED)
                    rollback = checkNotNull(active)
                    resumeAt = output.positionMs
                }
                active = result
                pending = null
                load(current, result, when {
                    switching -> resumeAt
                    result is PreparedPlayback.Preview -> 0
                    else -> start
                })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (!isActive || closed || current != queue.current()) return@launch
                val kind = when (failure) {
                    is StreamFailure -> failure.kind
                    is IOException -> FailureKind.NETWORK
                    else -> FailureKind.UNKNOWN
                }
                if (switching && rollback == null) {
                    timeout?.cancel()
                    switchError = kind
                } else failed(token, kind)
            } finally {
                pending?.close()
            }
        }
    }

    private fun load(current: QueueItem, source: PreparedPlayback, start: Long) {
        cancelSeek()
        phase = Phase.Buffering
        generation?.detach()
        val next = ReadGeneration(++token)
        generation = next
        output.load(next, current, source, start, intent)
    }

    private fun accepts(id: Long) = !closed && id == token && item == queue.current()

    internal fun buffering(id: Long) {
        if (accepts(id) && active != null) phase = Phase.Buffering
    }

    internal fun ready(id: Long) {
        if (!accepts(id) || active == null) return
        if (rollback != null) {
            timeout?.cancel()
            rollback?.close()
            rollback = null
        }
        phase = if (intent) Phase.Ready else Phase.Paused
    }

    internal fun playing(id: Long, playing: Boolean) {
        if (!accepts(id) || active == null) return
        if (playing && intent) {
            phase = Phase.Playing
            if (!historyRecorded && availability is Availability.Full) {
                historyRecorded = true
                item?.let { history?.started(it, now) }
            }
        } else if (phase == Phase.Playing) phase = Phase.Paused
    }

    internal fun interrupted(id: Long) {
        if (accepts(id)) pause()
    }

    internal fun failed(id: Long, kind: FailureKind) {
        if (!accepts(id)) return
        val old = rollback
        if (old != null) {
            timeout?.cancel()
            switchError = kind
            rollback = null
            clearOutput()
            active?.close()
            active = old
            try {
                load(checkNotNull(item), old, resumeAt)
                return
            } catch (_: Exception) {
                // 回退源也无法装载，进入终态，不循环重试。
            }
        }
        checkpoint()
        releaseSource()
        error = kind
        phase = Phase.Error
    }

    internal fun ended(id: Long) {
        if (!accepts(id)) return
        val current = item ?: return
        val source = active ?: return
        if (rollback != null) {
            failed(id, FailureKind.DECODE)
            return
        }
        save(current, null)
        releaseSource()
        phase = Phase.Ended
        val next = if (source is PreparedPlayback.Preview) {
            val canMove = previewAction == PreviewAction.ADVANCE &&
                queue.peekNext()?.entryId?.let { it != current.entryId } == true
            val target = if (canMove) queue.moveNext(auto = true) else null
            lastPreview = PreviewEnd(current.entryId, source.window.endMs, target != null)
            target
        } else queue.moveNext(auto = true)
        if (next != null) select(next, restart = next == current)
        else intent = false
    }

    /** 位置相对于实际播放窗口，试听不能越过片段边界。 */
    fun seekTo(positionMs: Long) {
        val source = active ?: return
        val duration = (source as? PreparedPlayback.Preview)?.durationMs ?: output.durationMs
        val target = seek.request(positionMs, duration)
        seekJob?.cancel()
        seekJob = scope.launch {
            delay(40)
            seek.consume(target)?.let {
                if (rollback != null) resumeAt = it
                output.seekTo(it)
            }
        }
    }

    private fun cancelSeek() {
        seekJob?.cancel()
        seek.cancel()
    }

    internal fun checkpoint() {
        val current = item ?: return
        val source = active ?: return
        if (source is PreparedPlayback.Preview) return
        val position = if (rollback != null) resumeAt else output.positionMs
        save(current, ResumePosition(position.coerceAtLeast(0), now()))
    }

    private fun save(current: QueueItem, position: ResumePosition?) {
        writes.launch { positions.save(current.entryId, position) }
    }

    private fun clearOutput() {
        ++token
        generation?.detach()
        generation = null
        output.clear()
    }

    private fun releaseSource() {
        request?.cancel()
        timeout?.cancel()
        cancelSeek()
        try {
            clearOutput()
            if (closed) output.close()
        } finally {
            active?.close()
            rollback?.close()
            active = null
            rollback = null
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        subscription.close()
        checkpoint()
        releaseSource()
        phase = Phase.Idle
    }
}
