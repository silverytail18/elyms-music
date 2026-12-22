package my.elyms.music.data.history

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
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryEntry
import my.elyms.music.domain.HistoryPort
import my.elyms.music.domain.HistorySnapshot
import my.elyms.music.domain.Snapshot

/** 每个私有目录、账号及代次只装配一个实例。文件 IO 串行，通知在锁外交付。 */
class HistoryStore(
    directory: File,
    private val owner: AccountScope,
    private val limit: Int = MAX_ENTRIES
) : HistoryPort {
    init {
        require(limit in 1..MAX_ENTRIES)
    }

    private val file = HistoryFile(directory, owner)
    private val lock = Any()
    private var destroyed = false
    private val observers = mutableSetOf<Subscription>()
    private val pending = ArrayDeque<() -> Unit>()
    private var draining = false

    override fun snapshot(scope: AccountScope): HistorySnapshot = synchronized(lock) {
        if (destroyed || scope != owner) HistorySnapshot(scope)
        else HistorySnapshot(owner, Snapshot(file.read().orEmpty()))
    }

    override fun record(scope: AccountScope, entry: HistoryEntry): Boolean = transaction {
        if (destroyed || scope != owner) return@transaction false
        val previous = file.read() ?: return@transaction false
        if (previous.any { it.entryId == entry.entryId }) return@transaction true
        val next = previous.toMutableList()
        val index = next.indexOfFirst { it.playedAtMs <= entry.playedAtMs }
        next.add(if (index < 0) next.size else index, entry)
        val retained = next.take(limit)
        if (!file.write(retained)) return@transaction false
        publish(HistorySnapshot(owner, Snapshot(retained)))
        true
    }

    override fun clear(scope: AccountScope): Boolean = transaction {
        if (destroyed || scope != owner || !file.delete()) return@transaction false
        publish(HistorySnapshot(owner))
        true
    }

    /** 退出或切代时永久撤销本实例。删除失败可重复调用，迟到写入不能复活分区。 */
    fun destroy(): Boolean = synchronized(lock) {
        destroyed = true
        observers.toList().forEach { it.close() }
        file.delete()
    }

    override fun observe(scope: AccountScope, listener: (HistorySnapshot) -> Unit): AutoCloseable {
        return transaction {
            val subscription = Subscription(listener)
            if (!destroyed && scope == owner) observers.add(subscription)
            subscription.enqueue(snapshot(scope))
            subscription
        }
    }

    private inner class Subscription(val listener: (HistorySnapshot) -> Unit) : AutoCloseable {
        private var last: HistorySnapshot? = null
        private var closed = false

        fun enqueue(value: HistorySnapshot) {
            if (last == value) return
            last = value
            pending.addLast {
                if (!synchronized(lock) { closed }) {
                    try {
                        listener(value)
                    } catch (failure: Throwable) {
                        close()
                        if (failure !is Exception) throw failure
                    }
                }
            }
        }

        override fun close() {
            synchronized(lock) {
                closed = true
                last = null
                observers.remove(this)
            }
        }
    }

    private fun publish(value: HistorySnapshot) = observers.forEach { it.enqueue(value) }

    // 重入写入只排队，避免第二位观察者在旧帧之前收到新帧。
    private fun <T> transaction(block: () -> T): T {
        val result: T
        synchronized(lock) {
            result = block()
            if (draining || pending.isEmpty()) return result
            draining = true
        }
        var failure: Throwable? = null
        while (true) {
            val notify = synchronized(lock) {
                pending.removeFirstOrNull().also { if (it == null) draining = false }
            } ?: break
            try {
                notify()
            } catch (error: Throwable) {
                if (failure == null) failure = error
            }
        }
        failure?.let { throw it }
        return result
    }
}

private const val MAX_ENTRIES = 1000
private const val MAX_BYTES = 10 * 1024 * 1024
private const val MAGIC = 0x45484D31
private const val VERSION = 1

private class HistoryFile(directory: File, scope: AccountScope) {
    private val partition = MessageDigest.getInstance("SHA-256")
        .digest(scope.accountKey.toByteArray()).joinToString("") { "%02x".format(it) } + "-${scope.generation}"
    private val target = directory.resolve("$partition.history").toPath()
    private val temp = directory.resolve("$partition.tmp").toPath()

    /** 缺失或格式损坏从空开始。IO 失败返回 null，阻止把暂时不可读的旧文件当空覆盖。 */
    fun read(): List<HistoryEntry>? {
        val bytes = try {
            Files.newInputStream(target).use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    if (buffer.size() + count > MAX_BYTES) return emptyList()
                    buffer.write(chunk, 0, count)
                }
                buffer.toByteArray()
            }
        } catch (_: NoSuchFileException) {
            return emptyList()
        } catch (_: Exception) {
            return null
        }

        return try {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            require(input.readInt() == MAGIC && input.readInt() == VERSION)
            require(input.readInt() == CRC32().apply { update(bytes, 12, bytes.size - 12) }.value.toInt())
            require(input.readUTF() == partition)
            val count = input.readInt().also { require(it in 0..MAX_ENTRIES) }
            val entries = List(count) {
                HistoryEntry(
                    entryId = UUID(input.readLong(), input.readLong()),
                    playedAtMs = input.readLong(), trackId = input.readLong(),
                    mediaId = input.readUTF(), title = input.readUTF(),
                    artist = input.optional(), album = input.optional(), coverKey = input.optional()
                )
            }
            require(input.available() == 0 && entries.distinctBy { it.entryId }.size == count)
            require(entries.zipWithNext().all { (newer, older) -> newer.playedAtMs >= older.playedAtMs })
            entries
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun write(entries: List<HistoryEntry>): Boolean = try {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeUTF(partition)
            out.writeInt(entries.size)
            for (entry in entries) {
                out.writeLong(entry.entryId.mostSignificantBits)
                out.writeLong(entry.entryId.leastSignificantBits)
                out.writeLong(entry.playedAtMs)
                out.writeLong(entry.trackId)
                out.writeUTF(entry.mediaId)
                out.writeUTF(entry.title)
                out.optional(entry.artist)
                out.optional(entry.album)
                out.optional(entry.coverKey)
            }
        }
        val payload = buffer.toByteArray()
        require(payload.size + 12 <= MAX_BYTES)
        Files.createDirectories(target.toAbsolutePath().parent)
        FileOutputStream(temp.toFile()).use { stream ->
            val out = DataOutputStream(stream)
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeInt(CRC32().apply { update(payload) }.value.toInt())
            out.write(payload)
            out.flush()
            stream.fd.sync()
        }
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        true
    } catch (_: Exception) {
        false
    } finally {
        try { Files.deleteIfExists(temp) } catch (_: Exception) { /* clear/destroy 也会清理残留 */ }
    }

    fun delete(): Boolean = try {
        Files.deleteIfExists(temp)
        Files.deleteIfExists(target)
        true
    } catch (_: Exception) {
        false
    }

    private fun DataOutputStream.optional(text: String?) {
        writeBoolean(text != null)
        if (text != null) writeUTF(text)
    }

    private fun DataInputStream.optional(): String? = when (readUnsignedByte()) {
        0 -> null
        1 -> readUTF()
        else -> throw IOException()
    }
}
