package my.elyms.music.data.queue

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.CRC32
import my.elyms.music.domain.QueueItem
import my.elyms.music.domain.QueueSnapshot
import my.elyms.music.domain.RepeatMode
import my.elyms.music.domain.Snapshot

enum class QueueError { CORRUPT, VERSION, IO, INVALID }

data class QueueRead(val snapshot: QueueSnapshot = QueueSnapshot(), val error: QueueError? = null)

/** 每个账号代次使用独立私有路径。阻塞调用，调用方在串行 IO 任务中保存。 */
class QueueStore(private val file: File) {
    @Synchronized
    fun load(): QueueRead {
        val bytes = try {
            Files.newInputStream(file.toPath()).use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    if (buffer.size() + count > MAX_BYTES) return QueueRead(error = QueueError.CORRUPT)
                    buffer.write(chunk, 0, count)
                }
                buffer.toByteArray()
            }
        } catch (_: NoSuchFileException) {
            return QueueRead()
        } catch (_: Exception) {
            return QueueRead(error = QueueError.IO)
        }

        return try {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            require(input.readInt() == MAGIC)
            if (input.readInt() != QueueSnapshot.VERSION) return QueueRead(error = QueueError.VERSION)
            val checksum = CRC32().apply { update(bytes, 12, bytes.size - 12) }
            require(input.readInt() == checksum.value.toInt())
            val mode = RepeatMode.valueOf(input.readUTF())
            val shuffle = input.readUnsignedByte().also { require(it <= 1) } == 1
            val seed = input.readLong()
            val count = input.readInt().also { require(it in 0..MAX_ITEMS) }
            val items = List(count) {
                val id = input.uuid()
                QueueItem(input.readLong(), input.readUTF(), id)
            }
            val current = if (count == 0) null else input.uuid()
            val order = List(count) { input.uuid() }
            val length = input.readInt().also { require(it in 0..QueueSnapshot.HISTORY_LIMIT) }
            val history = List(length) { input.uuid() }
            val snapshot = QueueSnapshot(
                items = Snapshot(items), currentEntryId = current, repeatMode = mode,
                shuffle = shuffle, seed = seed, order = Snapshot(order), history = Snapshot(history)
            )
            require(input.available() == 0 && snapshot.isValid())
            QueueRead(snapshot)
        } catch (_: Exception) {
            QueueRead(error = QueueError.CORRUPT)
        }
    }

    /** null 代表提交成功。校验或写入失败时保留旧文件，不向外传递底层异常。 */
    @Synchronized
    fun save(snapshot: QueueSnapshot): QueueError? {
        if (snapshot.version != QueueSnapshot.VERSION) return QueueError.VERSION
        if (snapshot.items.size > MAX_ITEMS || !snapshot.isValid()) return QueueError.INVALID
        return try {
            val buffer = ByteArrayOutputStream()
            DataOutputStream(buffer).use { out ->
                out.writeUTF(snapshot.repeatMode.name)
                out.writeBoolean(snapshot.shuffle)
                out.writeLong(snapshot.seed)
                out.writeInt(snapshot.items.size)
                snapshot.items.forEach {
                    out.uuid(it.entryId)
                    out.writeLong(it.trackId)
                    out.writeUTF(it.mediaId)
                }
                snapshot.currentEntryId?.let { out.uuid(it) }
                snapshot.order.forEach { out.uuid(it) }
                out.writeInt(snapshot.history.size)
                snapshot.history.forEach { out.uuid(it) }
            }
            val payload = buffer.toByteArray()
            if (12 + payload.size > MAX_BYTES) return QueueError.INVALID
            val target = file.absoluteFile.toPath()
            val directory = Files.createDirectories(requireNotNull(target.parent))
            val temp = Files.createTempFile(directory, "queue-", ".tmp")
            try {
                FileOutputStream(temp.toFile()).use { stream ->
                    val out = DataOutputStream(stream)
                    out.writeInt(MAGIC)
                    out.writeInt(snapshot.version)
                    out.writeInt(CRC32().apply { update(payload) }.value.toInt())
                    out.write(payload)
                    out.flush()
                    stream.fd.sync()
                }
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                try { Files.deleteIfExists(temp) } catch (_: Exception) { /* Best effort. */ }
            }
            null
        } catch (_: Exception) {
            QueueError.IO
        }
    }

    private fun DataOutputStream.uuid(id: UUID) {
        writeLong(id.mostSignificantBits)
        writeLong(id.leastSignificantBits)
    }

    private fun DataInputStream.uuid() = UUID(readLong(), readLong())

    private companion object {
        const val MAGIC = 0x45514D31
        const val MAX_ITEMS = 50_000
        const val MAX_BYTES = 10 * 1024 * 1024
    }
}
