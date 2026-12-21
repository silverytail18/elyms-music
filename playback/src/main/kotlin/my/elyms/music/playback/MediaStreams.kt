package my.elyms.music.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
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

internal class MediaCache(
    private val context: Context,
    private val directory: File,
    private val policy: CachePolicy
) : CipherCache, AutoCloseable {
    private val database = StandaloneDatabaseProvider(context)
    private val storage = lazy {
        SimpleCache(directory, LeastRecentlyUsedCacheEvictor(policy.maxBytes), database)
    }

    override val keys: Set<String> get() = storage.value.keys
    override fun remove(key: String) = storage.value.removeResource(key)

    override fun wrap(key: String, upstream: MediaBytes): MediaBytes = MediaBytes { offset, length ->
        if (directory.usableSpace < (512L shl 20)) {
            upstream.open(offset, length)
        } else {
            val data = CacheDataSource.Factory()
                .setCache(storage.value)
                .setCacheKeyFactory { key }
                .setUpstreamDataSourceFactory(DataSource.Factory { StreamAdapter(upstream) })
                .createDataSource()
            val spec = DataSpec.Builder().setUri("elyms://cipher").setKey(key)
                .setPosition(offset).setLength(length ?: C.LENGTH_UNSET.toLong()).build()
            val size = try {
                data.open(spec)
            } catch (error: Exception) {
                runCatching { data.close() }
                throw error
            }
            object : ByteStream {
                override val length = size
                override fun read(target: ByteArray, start: Int, count: Int) = data.read(target, start, count)
                override fun close() = data.close()
            }
        }
    }

    override fun close() {
        if (storage.isInitialized()) storage.value.release()
        database.close()
    }
}
