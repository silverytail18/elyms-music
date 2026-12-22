package my.elyms.music.domain

enum class CacheClearResult { CLEARED, BUSY, FAILED }

/** 账号代次私有的设置。阻塞调用均在 IO 线程执行，过期代次读默认、写入与清理失败。 */
interface SettingsPort {
    /** 返回已保存的字节数，缺失、损坏或不可读时返回 [DEFAULT_BYTES]。 */
    fun cacheLimitBytes(scope: AccountScope): Long

    /**
     * 仅接受 1..MAX_BYTES，越界抛 IllegalArgumentException。原子提交成功才返回 true。
     * 后续新建缓存策略读取新值，不热改已经打开的缓存。
     */
    fun setCacheLimitBytes(scope: AccountScope, bytes: Long): Boolean

    /**
     * 仅清本代密文缓存，不停止播放。播放服务占用或旧游标未释放返回 BUSY。
     * 已空也算 CLEARED，无法确认清空返回 FAILED（可能部分清除）。
     */
    fun clearMediaCache(scope: AccountScope): CacheClearResult

    companion object {
        const val DEFAULT_BYTES = 2L shl 30
        const val MAX_BYTES = 4L shl 30
    }
}
