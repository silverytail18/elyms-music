package my.elyms.music.domain

import java.util.UUID

/** 每次入队使用独立 UUID。mediaId 只接受稳定标识，禁止传递地址或授权数据。 */
data class QueueItem(
    val trackId: Long,
    val mediaId: String,
    val entryId: UUID = UUID.randomUUID()
) {
    init {
        require(trackId > 0 && MEDIA_ID.matches(mediaId))
    }

    override fun toString() = "QueueItem(redacted)"

    private companion object {
        val MEDIA_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

enum class RepeatMode { OFF, ALL, ONE }

/** items 是编辑顺序，order 是实际播放顺序，history 尾端为最近一次离开的条目。 */
data class QueueSnapshot(
    val version: Int = VERSION,
    val items: Snapshot<QueueItem> = Snapshot(emptyList()),
    val currentEntryId: UUID? = null,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val seed: Long = 0,
    val order: Snapshot<UUID> = Snapshot(items.map { it.entryId }),
    val history: Snapshot<UUID> = Snapshot(emptyList())
) {
    /** 两序必须为同一组无重复 ID，非空必有当前项，历史允许循环产生的重复。 */
    fun isValid(): Boolean {
        val ids = items.mapTo(HashSet()) { it.entryId }
        return version == VERSION && ids.size == items.size &&
            order.size == ids.size && order.toSet() == ids &&
            (shuffle || items.indices.all { items[it].entryId == order[it] }) &&
            (if (ids.isEmpty()) currentEntryId == null else currentEntryId in ids) &&
            history.size <= HISTORY_LIMIT && history.all { it in ids } &&
            (history.isEmpty() || history.last() != currentEntryId)
    }

    override fun toString() = "QueueSnapshot(version=$version, size=${items.size})"

    companion object {
        const val VERSION = 1
        const val HISTORY_LIMIT = 1024
    }
}

/** 同步、线程安全的内存端口。变更成功后可单独持久化不可变快照。 */
interface PlaybackQueue {
    /** 空队列返回 null。 */
    fun current(): QueueItem?

    /** 无副作用地预览下一首，默认按自然播完计算，规则同 moveNext。 */
    fun peekNext(auto: Boolean = true): QueueItem?

    /** ONE 仅自动重播，手动按 OFF 前进。仅 ALL 绕回；到尾无后继返回 null 并保留当前项。 */
    fun moveNext(auto: Boolean): QueueItem?

    /** 弹出真实历史（最多保留最近 1024 次切换），不重抽、不绕回；无历史返回 null。 */
    fun movePrevious(): QueueItem?

    /** 两序均插在当前之后；空队列选中首项。重复 entryId 返回 false。 */
    fun enqueueNext(item: QueueItem): Boolean

    /** 追加至两序末尾；空队列选中首项。重复 entryId 返回 false。 */
    fun enqueueLast(item: QueueItem): Boolean

    /** 未命中返回 false。删除当前选播放序后继，尾项选前驱，删空清除当前与历史，保留模式。 */
    fun remove(entryId: UUID): Boolean

    /** 编辑序零基最终下标；越界返回 false，同位成功。随机时保持播放序，始终保留当前 ID。 */
    fun move(fromIndex: Int, toIndex: Int): Boolean

    /** 清空两序、当前与历史，保留模式和种子。 */
    fun clear()

    /** 仅改变循环策略。 */
    fun setRepeatMode(mode: RepeatMode)

    /** 开启或换种子时固定当前为首项，确定性洗牌其余项；关闭恢复编辑序。保留历史。 */
    fun setShuffle(enabled: Boolean, seed: Long)

    /** 返回一个完整不可变版本。 */
    fun snapshot(): QueueSnapshot

    /** 原样恢复两序、当前位置、模式和历史。版本不符或非法时重置为空并返回 false。 */
    fun restore(snapshot: QueueSnapshot): Boolean

    /** 先交付订阅时快照，再按提交顺序通知变化。回调应快速返回，关闭后可完成在途通知。 */
    fun observe(listener: (QueueSnapshot) -> Unit): AutoCloseable
}
