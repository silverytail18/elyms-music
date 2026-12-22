package my.elyms.music.data.settings

import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.CacheClearResult
import my.elyms.music.domain.SettingsPort

/** 每代装配一个实例，清理回调绑定同代的播放缓存。 */
class SettingsStore(
    directory: File,
    private val owner: AccountScope,
    private val clearCache: () -> CacheClearResult
) : SettingsPort {
    private val partition = MessageDigest.getInstance("SHA-256")
        .digest(owner.accountKey.toByteArray()).joinToString("") { "%02x".format(it) } + "-${owner.generation}"
    private val folder = directory.toPath().resolve(partition)
    private val target = folder.resolve("limit")
    private val temp = folder.resolve("limit.tmp")
    private var destroyed = false

    @Synchronized
    override fun cacheLimitBytes(scope: AccountScope): Long {
        if (destroyed || scope != owner) return SettingsPort.DEFAULT_BYTES
        return try {
            val record = ByteArray(SIZE)
            DataInputStream(Files.newInputStream(target)).use {
                it.readFully(record)
                require(it.read() == -1)
            }
            val input = ByteBuffer.wrap(record)
            require(input.int == MAGIC && input.int == VERSION)
            val limit = input.long
            require(input.int == checksum(record) && limit in 1..SettingsPort.MAX_BYTES)
            limit
        } catch (_: Exception) {
            SettingsPort.DEFAULT_BYTES
        }
    }

    @Synchronized
    override fun setCacheLimitBytes(scope: AccountScope, bytes: Long): Boolean {
        require(bytes in 1..SettingsPort.MAX_BYTES)
        if (destroyed || scope != owner) return false
        return try {
            val record = ByteBuffer.allocate(SIZE).apply {
                putInt(MAGIC).putInt(VERSION).putLong(bytes)
                putInt(checksum(array()))
            }.array()
            Files.createDirectories(folder)
            FileOutputStream(temp.toFile()).use {
                it.write(record)
                it.fd.sync()
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            false
        } finally {
            try { Files.deleteIfExists(temp) } catch (_: Exception) { /* 销毁时重试 */ }
        }
    }

    @Synchronized
    override fun clearMediaCache(scope: AccountScope): CacheClearResult {
        if (destroyed || scope != owner) return CacheClearResult.FAILED
        return try {
            clearCache()
        } catch (_: Exception) {
            CacheClearResult.FAILED
        }
    }

    /** 确认退出后撤销设置实例，失败可重试。媒体目录由播放层另行清理。 */
    @Synchronized
    fun destroy(): Boolean {
        destroyed = true
        return try {
            Files.deleteIfExists(temp)
            Files.deleteIfExists(target)
            Files.deleteIfExists(folder)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun checksum(record: ByteArray) = CRC32().apply { update(record, 0, SIZE - 4) }.value.toInt()

    private companion object {
        const val MAGIC = 0x45534554
        const val VERSION = 1
        const val SIZE = 20
    }
}
