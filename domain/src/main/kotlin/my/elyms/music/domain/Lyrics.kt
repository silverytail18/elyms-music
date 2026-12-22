package my.elyms.music.domain

/** 翻译或罗马音行。startMs 为本轨在整曲中的绝对毫秒，text 为完整行，不推断字时间。 */
data class TimedLine(val startMs: Long, val text: String) {
    override fun toString() = "TimedLine(redacted)"
}

/**
 * 三轨各自按 startMs 升序，同刻保持源顺序，不保证行数或时间戳一致。
 * 空快照表示该轨缺失。至少一轨有可展示的行，禁止用空文档表示无词。
 * @property scope 取词时的账号代次。
 * @property trackId 数值歌曲 ID，与请求和响应一致。
 * @property original 主轨，可逐行回落到行级时间。
 * @property translation 翻译，仅保留行级时间。
 * @property romanization 罗马音，仅保留行级时间。
 */
data class LyricsDocument(
    val scope: AccountScope,
    val trackId: Long,
    val original: Snapshot<LyricLine> = Snapshot(emptyList()),
    val translation: Snapshot<TimedLine> = Snapshot(emptyList()),
    val romanization: Snapshot<TimedLine> = Snapshot(emptyList())
) {
    init {
        require(original.isNotEmpty() || translation.isNotEmpty() || romanization.isNotEmpty())
        require(original.all { it.text.isNotBlank() } && translation.all { it.text.isNotBlank() } &&
            romanization.all { it.text.isNotBlank() })
    }

    override fun toString() = "LyricsDocument(redacted)"
}

/** retryable 只控制手动重试入口。任何失败都不触发自动重试。 */
enum class LyricsError(val retryable: Boolean) {
    /** 网络中断或传输异常。 */
    NETWORK(true),
    /** 地区限制。 */
    REGION_DENIED(false),
    /** 挑战、设备限制或频控。 */
    CHALLENGE_STOPPED(false),
    /** 登录失效，需要重新登录。 */
    EXPIRED(false),
    /** 账号或代次已变，调用方应丢弃旧请求。 */
    STALE_SCOPE(false),
    /** 响应结构、曲目回显或主轨解码失败，含连续失败后的暂停。 */
    SCHEMA_CHANGED(false),
    /** 请求参数无效或需人工核对。 */
    NEEDS_REVIEW(false),
    /** 未确认含义的服务端拒绝。 */
    UNKNOWN(false)
}

sealed interface LyricsResult {
    /** document 至少有一条可展示的轨道。附轨损坏只移除该轨。 */
    data class Available(val document: LyricsDocument) : LyricsResult

    /** 成功响应无可用歌词，缺乏纯音乐证据。 */
    data object NoLyrics : LyricsResult

    /**
     * 仅当主轨唯一有效行去首尾空白后为「纯音乐，请欣赏」或英文逗号变体，
     * 无逐字时间且没有其他有效轨时成立。绝不通过歌名、时长或缺词推断。
     */
    data object Instrumental : LyricsResult

    /** 请求或非空主轨解码失败。仅 error.retryable 时可提示手动重试。 */
    data class Failed(val error: LyricsError) : LyricsResult
}
