package my.elyms.music.playback

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import my.elyms.music.domain.CacheClearResult

/** 每代目录唯一的入口。服务创建只登记占用，策略读取和首次开库都留在加载线程。 */
class PlaybackCache(private val context: Context, private val directory: File) {
    private val gate = CacheGate()

    internal fun acquire(policy: () -> CachePolicy): MediaCache {
        val cache = MediaCache(context, directory, policy, gate, gate::release)
        gate.acquire()
        return cache
    }

    fun clear(): CacheClearResult = gate.clear {
        MediaCache(context, directory, { CachePolicy(CachePolicy.MAX_BYTES) }, gate, {})
            .use { it.clearExclusive() }
    }
}

/** 清理期间新服务可登记，但首次开库须等临时实例释放。主线程登记与归还不等清盘 IO。 */
internal class CacheGate {
    private val owners = AtomicInteger()

    fun acquire() { owners.incrementAndGet() }
    fun release() { owners.decrementAndGet() }

    @Synchronized
    fun <T> open(create: () -> T): T = create()

    @Synchronized
    fun clear(remove: () -> Unit): CacheClearResult {
        if (owners.get() != 0) return CacheClearResult.BUSY
        return try {
            remove()
            CacheClearResult.CLEARED
        } catch (_: Exception) {
            CacheClearResult.FAILED
        }
    }
}
