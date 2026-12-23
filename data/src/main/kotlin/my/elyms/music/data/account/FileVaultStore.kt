package my.elyms.music.data.account

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

/**
 * 生产凭据库落盘实现：同目录临时文件写完 fsync 后原子替换，文件缺失或损坏时回退空态。
 * 事务失败不改变内存与磁盘中的旧镜像；只保存已由 AndroidKeyStore 封存的密文行。
 */
internal class FileVaultStore(
    directory: File,
    private val beforePublish: () -> Unit = {}
) : VaultStore {
    private val folder = directory.toPath().toAbsolutePath()
    private val target = folder.resolve("vault.bin")
    private val temp = folder.resolve("vault.tmp")
    private var image: VaultImage = loadFromDisk()

    @Synchronized
    override fun read(): VaultImage = image

    @Synchronized
    override fun transaction(change: (VaultImage) -> VaultImage) {
        val current = image
        val next = change(current)
        check(next.counter >= current.counter && next.active.generation == next.counter)
        beforePublish()
        writeAtomically(next)
        image = next
    }

    /** 仅用于启动期密钥丢失/封存损坏时的安全复归，清空磁盘镜像并重置为空态。 */
    @Synchronized
    fun resetToEmpty() {
        val empty = VaultImage()
        try {
            Files.deleteIfExists(temp)
            Files.deleteIfExists(target)
        } catch (_: Exception) {
            // 尽力清理，若目录存在则覆盖写入空镜像。
            try { writeAtomically(empty) } catch (_: Exception) { /* 忽略 */ }
        }
        image = empty
    }

    private fun loadFromDisk(): VaultImage {
        val bytes = try {
            Files.newInputStream(target).use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    if (buffer.size() + count > MAX_FILE_BYTES) return VaultImage()
                    buffer.write(chunk, 0, count)
                }
                buffer.toByteArray()
            }
        } catch (_: NoSuchFileException) {
            return VaultImage()
        } catch (_: Exception) {
            return VaultImage()
        }

        return decode(bytes) ?: VaultImage()
    }

    private fun writeAtomically(next: VaultImage) {
        val encoded = encode(next)
        Files.createDirectories(folder)
        try {
            FileOutputStream(temp.toFile()).use { stream ->
                stream.write(encoded)
                stream.flush()
                stream.fd.sync()
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            try { Files.deleteIfExists(temp) } catch (_: Exception) { /* 下次事务覆盖或清理 */ }
        }
    }

    private fun encode(value: VaultImage): ByteArray {
        val payloadBuffer = ByteArrayOutputStream()
        DataOutputStream(payloadBuffer).use { out ->
            out.writeLong(value.counter)
            val active = value.active
            out.writeLong(active.generation)
            out.writeByte(active.state.ordinal)
            out.writeOptionalUtf(active.accountKey)
            out.writeLong(active.revision)
            out.writeByte(active.channel?.ordinal ?: NO_CHANNEL)
            out.writeInt(value.rows.size)
            for (row in value.rows) {
                out.writeUTF(row.accountKey)
                out.writeLong(row.generation)
                out.writeLong(row.revision)
                out.writeInt(row.schema)
                out.writeUTF(row.alias)
                out.writeBytesWithLength(row.iv)
                out.writeBytesWithLength(row.ciphertext)
                out.writeBytesWithLength(row.tag)
            }
        }
        val payload = payloadBuffer.toByteArray()
        require(payload.size + HEADER_BYTES <= MAX_FILE_BYTES)
        val checksum = CRC32().apply { update(payload) }.value.toInt()
        val result = ByteArrayOutputStream(payload.size + HEADER_BYTES)
        DataOutputStream(result).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeInt(checksum)
            out.write(payload)
        }
        return result.toByteArray()
    }

    private fun decode(bytes: ByteArray): VaultImage? {
        return try {
            if (bytes.size < HEADER_BYTES) return null
            val input = DataInputStream(ByteArrayInputStream(bytes))
            if (input.readInt() != MAGIC || input.readInt() != VERSION) return null
            val expectedCrc = input.readInt()
            val actualCrc = CRC32().apply { update(bytes, HEADER_BYTES, bytes.size - HEADER_BYTES) }.value.toInt()
            if (expectedCrc != actualCrc) return null

            val counter = input.readLong()
            val generation = input.readLong()
            val stateOrdinal = input.readUnsignedByte()
            val accountKey = input.readOptionalUtf()
            val revision = input.readLong()
            val channelRaw = input.readByte().toInt()
            val rowCount = input.readInt()

            if (counter < 0L || generation != counter || revision < 0L) return null
            val state = State.entries.getOrNull(stateOrdinal) ?: return null
            val channel = when (channelRaw) {
                NO_CHANNEL -> null
                else -> Channel.entries.getOrNull(channelRaw) ?: return null
            }
            if (state == State.ACTIVE && (accountKey.isNullOrBlank() || channel == null || generation <= 0L)) {
                return null
            }
            if (rowCount !in 0..MAX_ROWS) return null

            val rows = List(rowCount) {
                val rowAccount = input.readUTF()
                val rowGen = input.readLong()
                val rowRev = input.readLong()
                val rowSchema = input.readInt()
                val rowAlias = input.readUTF()
                val iv = input.readBytesWithLength(MAX_META_BYTES)
                val ciphertext = input.readBytesWithLength(MAX_CIPHERTEXT_BYTES)
                val tag = input.readBytesWithLength(MAX_META_BYTES)
                SealedRow(rowAccount, rowGen, rowRev, rowSchema, rowAlias, iv, ciphertext, tag)
            }
            if (input.available() != 0) return null

            VaultImage(
                active = Active(
                    accountKey = accountKey,
                    generation = generation,
                    state = state,
                    revision = revision,
                    channel = channel
                ),
                counter = counter,
                rows = rows
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun DataOutputStream.writeOptionalUtf(value: String?) {
        writeBoolean(value != null)
        if (value != null) writeUTF(value)
    }

    private fun DataInputStream.readOptionalUtf(): String? = when (readUnsignedByte()) {
        0 -> null
        1 -> readUTF()
        else -> throw IOException("Invalid optional string marker")
    }

    private fun DataOutputStream.writeBytesWithLength(bytes: ByteArray) {
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readBytesWithLength(maxLen: Int): ByteArray {
        val len = readInt()
        if (len !in 0..maxLen) throw IOException("Invalid byte length")
        return ByteArray(len).also { readFully(it) }
    }

    private companion object {
        const val MAGIC = 0x45564C54 // "EVLT"
        const val VERSION = 1
        const val HEADER_BYTES = 12
        const val NO_CHANNEL = -1
        const val MAX_ROWS = 16
        const val MAX_META_BYTES = 64
        const val MAX_CIPHERTEXT_BYTES = 512 * 1024
        const val MAX_FILE_BYTES = 1024 * 1024
    }
}
