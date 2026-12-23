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

internal class VaultReadException : IOException("Vault temporarily unreadable")

internal class VaultCorruptedException : IOException("Vault image corrupted")

/**
 * 生产凭据库落盘实现：同目录临时文件写完 fsync 后原子替换。
 * 明确区分暂时不可读（抛 [VaultReadException]，不清空镜像且允许后续重试）与确认损坏
 * （抛 [VaultCorruptedException]，经 [recoverCorrupted] 单调推进代次复归空态）。
 * 事务失败不改变内存与磁盘中的旧镜像；只保存已由 AndroidKeyStore 封存的密文行。
 */
internal class FileVaultStore(
    directory: File,
    private val beforePublish: () -> Unit = {},
    private val beforeRead: () -> Unit = {}
) : VaultStore {
    private val folder = directory.toPath().toAbsolutePath()
    private val target = folder.resolve("vault.bin")
    private val temp = folder.resolve("vault.tmp")
    private val floorTarget = folder.resolve("vault.floor")
    private val floorTemp = folder.resolve("vault.floor.tmp")
    private var image: VaultImage? = null

    @Synchronized
    override fun read(): VaultImage = ensureLoaded()

    @Synchronized
    override fun transaction(change: (VaultImage) -> VaultImage) {
        val current = ensureLoaded()
        val next = change(current)
        check(next.counter >= current.counter && next.active.generation == next.counter)
        writeAtomically(next)
        image = next
        writeFloorBestEffort(next.counter)
    }

    /** 读取已持久化的代次高水位（不含任何账号键或凭据），缺失或损坏时返回 0。 */
    @Synchronized
    fun readFloorGeneration(): Long {
        val bytes = try {
            Files.readAllBytes(floorTarget)
        } catch (_: Exception) {
            return 0L
        }
        return decodeFloor(bytes) ?: 0L
    }

    /**
     * 仅用于确认损坏（魔数/CRC/格式损坏、密文标签篡改或密钥确实丢失）时的受控恢复：
     * 单调推进代次至少至 [minimumGeneration]（且不低于历史水位），避免同号重登复用旧代分区。
     */
    @Synchronized
    fun recoverCorrupted(minimumGeneration: Long): VaultImage {
        val floor = readFloorGeneration()
        val generation = maxOf(minimumGeneration, floor, 1L)
        val recovered = VaultImage(
            active = Active(generation = generation, state = State.INACTIVE),
            counter = generation,
            rows = emptyList()
        )
        writeFloorBestEffort(generation)
        try {
            writeAtomically(recovered)
        } catch (_: Exception) {
            try { Files.deleteIfExists(temp) } catch (_: Exception) { /* 忽略 */ }
            try { Files.deleteIfExists(target) } catch (_: Exception) { /* 忽略 */ }
            throw VaultReadException()
        }
        image = recovered
        return recovered
    }

    private fun ensureLoaded(): VaultImage {
        image?.let { return it }
        val loaded = loadFromDisk()
        image = loaded
        return loaded
    }

    private fun loadFromDisk(): VaultImage {
        try {
            beforeRead()
        } catch (corrupt: VaultCorruptedException) {
            throw corrupt
        } catch (_: Exception) {
            throw VaultReadException()
        }

        val bytes = try {
            Files.newInputStream(target).use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    if (buffer.size() + count > MAX_FILE_BYTES) throw VaultCorruptedException()
                    buffer.write(chunk, 0, count)
                }
                buffer.toByteArray()
            }
        } catch (_: NoSuchFileException) {
            val floor = readFloorGeneration()
            return if (floor > 0L) {
                VaultImage(Active(generation = floor, state = State.INACTIVE), counter = floor)
            } else {
                VaultImage()
            }
        } catch (corrupt: VaultCorruptedException) {
            throw corrupt
        } catch (_: Exception) {
            throw VaultReadException()
        }

        return decode(bytes) ?: throw VaultCorruptedException()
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
            beforePublish()
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            try { Files.deleteIfExists(temp) } catch (_: Exception) { /* 下次事务覆盖或清理 */ }
        }
    }

    private fun writeFloorBestEffort(generation: Long) {
        if (generation <= 0L) return
        val effective = maxOf(generation, readFloorGeneration())
        try {
            Files.createDirectories(folder)
            val encoded = encodeFloor(effective)
            try {
                FileOutputStream(floorTemp.toFile()).use { stream ->
                    stream.write(encoded)
                    stream.flush()
                    stream.fd.sync()
                }
                Files.move(
                    floorTemp,
                    floorTarget,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } finally {
                try { Files.deleteIfExists(floorTemp) } catch (_: Exception) { /* 忽略 */ }
            }
        } catch (_: Exception) {
            // 高水位写入尽力完成；主镜像与 KeyStore 别名仍兜底。
        }
    }

    private fun encodeFloor(generation: Long): ByteArray {
        val payloadBuffer = ByteArrayOutputStream(8)
        DataOutputStream(payloadBuffer).use { it.writeLong(generation) }
        val payload = payloadBuffer.toByteArray()
        val checksum = CRC32().apply { update(payload) }.value.toInt()
        val result = ByteArrayOutputStream(HEADER_BYTES + payload.size)
        DataOutputStream(result).use { out ->
            out.writeInt(FLOOR_MAGIC)
            out.writeInt(VERSION)
            out.writeInt(checksum)
            out.write(payload)
        }
        return result.toByteArray()
    }

    private fun decodeFloor(bytes: ByteArray): Long? {
        return try {
            if (bytes.size != HEADER_BYTES + 8) return null
            val input = DataInputStream(ByteArrayInputStream(bytes))
            if (input.readInt() != FLOOR_MAGIC || input.readInt() != VERSION) return null
            val expectedCrc = input.readInt()
            val actualCrc = CRC32().apply { update(bytes, HEADER_BYTES, 8) }.value.toInt()
            if (expectedCrc != actualCrc) return null
            val value = input.readLong()
            if (value > 0L) value else null
        } catch (_: Exception) {
            null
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
        const val FLOOR_MAGIC = 0x45464C52 // "EFLR"
        const val VERSION = 1
        const val HEADER_BYTES = 12
        const val NO_CHANNEL = -1
        const val MAX_ROWS = 16
        const val MAX_META_BYTES = 64
        const val MAX_CIPHERTEXT_BYTES = 512 * 1024
        const val MAX_FILE_BYTES = 1024 * 1024
    }
}
