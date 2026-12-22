package my.elyms.music.domain

import java.util.UUID

/**
 * 编辑序中的一行。同曲多次入队按 entryId 区分。元数据缺失或标识不符时 trackInfo 为空。
 * 仅当前项展示引擎已核验的可用性和终态错误。未核验为 Blocked(UNCONFIRMED)，不能据此禁用跳播。
 * 封面只用 [PlayerTrackInfo] 的本地映射键。
 */
data class QueueEntryView(
    val entryId: UUID,
    val trackInfo: PlayerTrackInfo?,
    val isCurrent: Boolean,
    val availability: Availability = Availability.Blocked(Refusal.UNCONFIRMED),
    val error: PlayerError? = null
) {
    override fun toString() = "QueueEntryView(isCurrent=$isCurrent)"
}

/**
 * 在播放器串行线程调用，包含订阅和关闭。命令返回队列是否接受操作，实际装载异步完成。
 * 播放控制、循环与随机模式的读取和设置均走 [PlayerPort]。
 */
interface QueuePort {
    /** 同步首帧，随后按值去重推送，短暂中间态可合并。回调快速返回，关闭后仅在途回调可完成。 */
    fun observe(listener: (Snapshot<QueueEntryView>) -> Unit): AutoCloseable

    /** 即时读取不可变编辑序。空队列返回空列表，非空恰有一个当前项。 */
    fun snapshot(): Snapshot<QueueEntryView>

    /**
     * 空队列或 ID 不存在返回 false，无副作用。已是当前项返回 true，不重装、不新增历史。
     * 先提交当前项并将离开的 ID 压入历史，再经引擎装载，保留播放意图（暂停时只备播）。
     * 装载失败保留选择与历史，不回滚，原因见当前行及 [PlayerPort]。
     */
    fun jumpTo(entryId: UUID): Boolean

    /**
     * 同 [PlaybackQueue.move]，按零基最终下标移动。空队列或越界返回 false，无副作用，同位成功。
     * 保留当前项，随机模式保持播放序，不触发装载。
     */
    fun move(fromIndex: Int, toIndex: Int): Boolean

    /**
     * 空队列或 ID 不存在返回 false，无副作用。先提交删除，非当前项不打断播放。
     * 删除当前项按播放序选后继、到尾选前驱，引擎保持播放意图装载，失败不回滚删除或选择。
     * 删空释放源、清除播放意图并回到 Idle，保留循环和随机模式。
     */
    fun remove(entryId: UUID): Boolean
}
