package my.elyms.music.data.queue

import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.CRC32
import my.elyms.music.domain.PositionPort
import my.elyms.music.domain.ResumePosition

/** 每个 entry 一份定长记录。损坏、版本不支持或不可读时从头准备。 */
class PositionStore(private val directory: File) : PositionPort {
    private fun path(id: UUID) = directory.toPath().resolve("$id.pos")

    @Synchronized
    override fun load(entryId: UUID): ResumePosition? = try {
        val bytes = DataInputStream(Files.newInputStream(path(entryId))).use { input ->
            val record = ByteArray(SIZE)
            input.readFully(record)
            require(input.read() == -1)
            record
        }
        val input = ByteBuffer.wrap(bytes)
        require(input.int == MAGIC && input.int == VERSION)
        require(UUID(input.long, input.long) == entryId)
        val value = ResumePosition(input.long, input.long)
        require(input.int == checksum(bytes))
        value
    } catch (_: Exception) {
        null
    }

    @Synchronized
    override fun save(entryId: UUID, position: ResumePosition?): Boolean = try {
        val target = path(entryId)
        if (position == null) {
            Files.deleteIfExists(target)
        } else {
            val bytes = ByteBuffer.allocate(SIZE).apply {
                putInt(MAGIC).putInt(VERSION)
                putLong(entryId.mostSignificantBits).putLong(entryId.leastSignificantBits)
                putLong(position.positionMs).putLong(position.updatedAtMs)
                putInt(checksum(array()))
            }.array()
            val temp = Files.createTempFile(Files.createDirectories(directory.toPath()), "pos-", ".tmp")
            try {
                FileOutputStream(temp.toFile()).use {
                    it.write(bytes)
                    it.fd.sync()
                }
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                try { Files.deleteIfExists(temp) } catch (_: Exception) { /* 尽力清理 */ }
            }
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun checksum(bytes: ByteArray) = CRC32().apply { update(bytes, 0, SIZE - 4) }.value.toInt()

    private companion object {
        const val MAGIC = 0x45504F53
        const val VERSION = 1
        const val SIZE = 44
    }
}
