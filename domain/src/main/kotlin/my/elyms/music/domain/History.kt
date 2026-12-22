package my.elyms.music.domain

import java.util.UUID

/**
 * 一次实际整曲起播的本地快照。entryId 每次起播独立生成，与队列 UUID 无关。
 * playedAtMs 在收到起播回执时取 System.currentTimeMillis()（Unix 毫秒），测试可注入时钟。
 * 仅允许稳定标识和展示文本。coverKey 沿用 [PlayerTrackInfo] 的本地不透明键约束。
 */
data class HistoryEntry(
    val trackId: Long,
    val mediaId: String,
    val title: String,
    val playedAtMs: Long,
    val artist: String? = null,
    val album: String? = null,
    val coverKey: String? = null,
    val entryId: UUID = UUID.randomUUID()
) {
    init {
        require(trackId > 0 && KEY.matches(mediaId))
        require(coverKey == null || KEY.matches(coverKey))
        require(playedAtMs >= 0)
        require(listOfNotNull(title, artist, album).all { it.length <= MAX_TEXT })
    }

    override fun toString() = "HistoryEntry(redacted)"

    companion object {
        const val MAX_TEXT = 1024
        private val KEY = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

/** 同一 trackId 在当前保留明细中的次数与最近快照，mediaId 变化不拆组。 */
data class HistoryTrack(val latest: HistoryEntry, val count: Int) {
    val lastPlayedAtMs get() = latest.playedAtMs
}

/**
 * 与 [Library] 一样由外层标注整份数据的账号代次。明细按起播时间倒序，同毫秒后写在前。
 * 按歌列表从同一批明细派生，按最近起播倒序，空帧也保留 scope。
 */
data class HistorySnapshot(
    val scope: AccountScope,
    val entries: Snapshot<HistoryEntry> = Snapshot(emptyList())
) {
    val byTrack: Snapshot<HistoryTrack> by lazy {
        val groups = entries.groupBy { it.trackId }
        Snapshot(groups.values.map { HistoryTrack(it.first(), it.size) })
    }

    override fun toString() = "HistorySnapshot(size=${entries.size})"
}

/**
 * 账号代次私有的本地历史。阻塞操作在 IO 线程执行，过期或不匹配的 scope 读空、写失败。
 *
 * 实际起播指引擎接受当前装载的真实播放回执、有播放意图且进入 Playing，且为 [Availability.Full]。
 * Preparing、Buffering、Ready、Blocked、Error 和试听均不计。无时长门槛，短曲也在起播时记。
 * 同一次选曲仅记首次起播，暂停恢复、seek、缓冲抖动、切档与回滚不重置。
 * 切走再回来、自然循环或停止/终态后重新装载，须再次实际起播才记新条目。
 */
interface HistoryPort {
    /** 成功落盘返回 true。保留期内重复 entryId 幂等，不按歌曲去重。 */
    fun record(scope: AccountScope, entry: HistoryEntry): Boolean

    fun snapshot(scope: AccountScope): HistorySnapshot

    /** 首先交付订阅时快照，再按提交顺序推送变化。回调快速返回，关闭后仅在途回调可完成。 */
    fun observe(scope: AccountScope, listener: (HistorySnapshot) -> Unit): AutoCloseable

    /** 删除该代的本地明细，已空也算成功。确认交互由调用方负责。 */
    fun clear(scope: AccountScope): Boolean
}
