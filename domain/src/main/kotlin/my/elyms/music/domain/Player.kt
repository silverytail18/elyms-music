package my.elyms.music.domain

import java.util.UUID

/** 纯展示信息。coverKey 只能是本地映射表中的不透明键，禁止地址、票据或授权数据。 */
data class PlayerTrackInfo(
    val trackId: Long,
    val mediaId: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val coverKey: String? = null
) {
    init {
        require(coverKey == null || COVER_KEY.matches(coverKey))
    }

    override fun toString() = "PlayerTrackInfo(redacted)"

    private companion object {
        val COVER_KEY = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

/** 与引擎 Phase 同名一一映射。Ready 仅表示已就绪，只有 Playing 表示正在播放。 */
enum class PlayerPhase { Idle, Preparing, Buffering, Ready, Playing, Paused, Ended, Error }

/** retryable 只用于展示手动重试入口。拒绝、解密和解码失败不建议重试。 */
enum class PlayerError(val retryable: Boolean) {
    NETWORK(true), REFUSED(false), DECRYPTION(false), DECODE(false), UNKNOWN(false)
}

/**
 * entryId 区分重复入队，trackInfo 缺失时仍可控制当前项。空队列二者均为空，保留模式。
 * positionMs 和 durationMs 相对可播窗口，未知时长为 null。Preview 区间使用整曲坐标。
 * quality 是当前整曲源选定的请求档位，无法据此推断编码质量。
 * 无有效源时默认 Blocked(UNCONFIRMED)，仅 Error 时展示 error。
 */
data class PlayerSnapshot(
    val entryId: UUID? = null,
    val trackInfo: PlayerTrackInfo? = null,
    val phase: PlayerPhase = PlayerPhase.Idle,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val quality: Quality? = null,
    val availability: Availability = Availability.Blocked(Refusal.UNCONFIRMED),
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val error: PlayerError? = null
) {
    val isPlaying: Boolean get() = phase == PlayerPhase.Playing
}

/** 在播放器串行线程调用（含关闭订阅）。命令同步提交，播放结果以快照为准。 */
interface PlayerPort {
    /** 同步交付首帧，随后仅通知变化。回调应快速返回，关闭后仅在途回调可完成。 */
    fun observe(listener: (PlayerSnapshot) -> Unit): AutoCloseable

    /** 即时采样，无需订阅。 */
    fun snapshot(): PlayerSnapshot

    /** 请求播放或恢复，结束或失败后重新取源。空队列不装载，失败见 Error。 */
    fun play()

    /** 撤销播放意图，有活动源时暂停并请求保存断点。无源时不操作输出。 */
    fun pause()

    /** 手动前进，ONE 不重播，仅 ALL 绕回。无后继保持现状。 */
    fun next()

    /** 沿真实历史返回，无历史保持现状。 */
    fun previous()

    /** 窗口内绝对毫秒。引擎合并请求并钳制到已知边界，无源时忽略。时长未知时 UI 禁用拖动。 */
    fun seekTo(positionMs: Long)

    /** 仅更新循环策略，空队列也生效，重复设置无可见变化。 */
    fun setRepeatMode(mode: RepeatMode)

    /** 切换随机顺序，保留当前项和历史。空队列也生效，重复开启不重排。 */
    fun setShuffle(enabled: Boolean)
}
