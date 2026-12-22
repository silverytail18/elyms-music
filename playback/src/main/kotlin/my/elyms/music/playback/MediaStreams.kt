package my.elyms.music.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.nio.file.Files
import my.elyms.music.sourceapi.ByteStream
import my.elyms.music.sourceapi.MediaBytes

/** Media3 只见本地逻辑标识，无法从 DataSpec、重定向元数据或异常获得取源地址。 */
internal class StreamAdapter(private val bytes: MediaBytes) : BaseDataSource(true) {
    private var stream: ByteStream? = null
    private var uri: Uri? = null

    override fun getUri() = uri

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val input = bytes.open(dataSpec.position, dataSpec.length.takeIf { it != C.LENGTH_UNSET.toLong() })
        stream = input
        uri = dataSpec.uri
        transferStarted(dataSpec)
        return input.length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(stream).read(buffer, offset, length).also { if (it > 0) bytesTransferred(it) }

    override fun close() {
        val input = stream ?: return
        stream = null
        uri = null
        try { input.close() } finally { transferEnded() }
    }
}

/** CacheDataSource 在 open/read/close 内部都可能写盘。退场后仍须让它释放已占用的写入区间。 */
internal class GenerationCache(
    private val storage: Cache,
    private val owner: CipherCache,
    private val generation: ReadGeneration
) : Cache by storage {
    // 默认的非阻塞读取也会更新 LRU 和占用写入区间。
    override fun startReadWriteNonBlocking(key: String, position: Long, length: Long): CacheSpan? =
        synchronized(owner) {
            generation.checkReadable()
            storage.startReadWriteNonBlocking(key, position, length)
        }

    override fun startFile(key: String, position: Long, length: Long): File = synchronized(owner) {
        generation.checkReadable()
        storage.startFile(key, position, length)
    }

    override fun commitFile(file: File, length: Long) {
        synchronized(owner) {
            if (generation.readable) storage.commitFile(file, length)
            else file.delete() // 仅丢弃该游标未提交的文件，不删除整键。
        }
    }

    override fun applyContentMetadataMutations(key: String, mutations: ContentMetadataMutations) {
        synchronized(owner) {
            if (generation.readable) storage.applyContentMetadataMutations(key, mutations)
        }
    }
}

internal class MediaCache(
    private val context: Context,
    private val directory: File,
    private val policy: () -> CachePolicy,
    private val gate: CacheGate,
    private val onReleased: () -> Unit
) : CipherCache, AutoCloseable {
    private val database = StandaloneDatabaseProvider(context)
    private val storage = lazy {
        val limit = policy().maxBytes
        gate.open { SimpleCache(directory, LeastRecentlyUsedCacheEvictor(limit), database) }
    }

    /** 仅在目录独占时由临时实例调用。Media3 索引移除后仍要检查文件删除是否成功。 */
    fun clearExclusive() {
        val cache = storage.value
        cache.checkInitialization()
        cache.keys.toList().forEach { cache.removeResource(it) }
        check(cache.cacheSpace == 0L)
        Files.walk(directory.toPath()).use { paths ->
            check(paths.noneMatch { it.fileName.toString().endsWith(".exo") })
        }
    }

    override val keys: Set<String> get() = storage.value.keys
    override fun remove(key: String) = storage.value.removeResource(key)

    private var users = 0
    private var closing = false

    override fun wrap(key: String, upstream: MediaBytes, generation: ReadGeneration) = MediaBytes { offset, length ->
        generation.checkReadable()
        if (directory.usableSpace < (512L shl 20)) {
            upstream.open(offset, length)
        } else {
            val spec = DataSpec.Builder().setUri("elyms://cipher").setKey(key)
                .setPosition(offset).setLength(length ?: C.LENGTH_UNSET.toLong()).build()
            val data = synchronized(this) {
                generation.checkReadable()
                check(!closing)
                CacheDataSource.Factory()
                    .setCache(GenerationCache(storage.value, this, generation))
                    .setCacheKeyFactory { key }
                    .setUpstreamDataSourceFactory(DataSource.Factory { StreamAdapter(upstream) })
                    .createDataSource().also { users++ }
            }
            val size = try {
                data.open(spec)
            } catch (error: Exception) {
                runCatching { data.close() }
                releaseUser()
                throw error
            }
            object : ByteStream {
                override val length = size
                override fun read(target: ByteArray, start: Int, count: Int) = data.read(target, start, count)
                override fun close() {
                    try { data.close() } finally { releaseUser() }
                }
            }
        }
    }

    // player.release 返回后仍可能有 Loader 在关闭游标，最后一个游标负责归还目录。
    @Synchronized
    private fun releaseUser() {
        users--
        if (closing && users == 0) releaseStorage()
    }

    @Synchronized
    override fun close() {
        if (closing) return
        closing = true
        if (users == 0) releaseStorage()
    }

    private fun releaseStorage() {
        try {
            if (storage.isInitialized()) storage.value.release()
        } finally {
            database.close()
        }
        onReleased()
    }
}
