package my.elyms.music.source

import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import my.elyms.music.sourceapi.ByteStream
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.StreamFailure

private inline fun <T> network(action: () -> T): T = try {
    action()
} catch (failure: StreamFailure) {
    throw StreamFailure(failure.kind)
} catch (_: Exception) {
    throw StreamFailure(FailureKind.NETWORK)
}

internal fun validateRange(
    code: Int, range: String?, size: Long, offset: Long, length: Long?
): Long {
    require(size > 0 && offset >= 0 && (length == null || length > 0))
    if (code == 200 && offset == 0L && length == null) return size
    require(code == 206)
    val match = requireNotNull(Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(range.orEmpty()))
    val (start, end, total) = match.destructured
    val full = total.toLong()
    require(offset == start.toLong() && offset < full)
    val expected = minOf(length ?: Long.MAX_VALUE, full - offset)
    require(size == expected && end.toLong() == offset + expected - 1)
    return full
}

internal class HttpBytes(ticket: Ticket) : VersionedBytes {
    private val address: URI = ticket.uri
    private var version: String? = null
    private var total: Long? = null
    private var cacheable = false

    @Synchronized
    override fun verifyVersion(): String? {
        open(0, 1).use { /* 先复核对象和响应策略，再允许查缓存 */ }
        return version?.takeIf { cacheable }
    }

    @Synchronized
    private fun checkObject(connection: HttpsURLConnection, size: Long) {
        val tag = connection.getHeaderField("ETag")?.takeIf {
            it.length > 2 && it.first() == '"' && it.last() == '"'
        }
        val digest = tag?.let {
            val identity = "${address.path}:$size:$it"
            MessageDigest.getInstance("SHA-256").digest(identity.encodeToByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
        }
        val allowed = digest != null && connection.headerFields.entries
            .filter { it.key.equals("Cache-Control", ignoreCase = true) }
            .flatMap { it.value }.none {
                it.contains("no-store", true) || it.contains("no-cache", true)
            }
        if (total == null) {
            total = size
            version = digest
            cacheable = allowed
        } else {
            require(total == size && version == digest && (!cacheable || allowed))
        }
    }

    override fun open(offset: Long, length: Long?): ByteStream = network {
        require(offset >= 0 && (length == null || length in 1..(Long.MAX_VALUE - offset)))
        val connection = address.toURL().openConnection() as HttpsURLConnection
        try {
            connection.apply {
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept-Encoding", "identity")
                val end = length?.let { (offset + it - 1).toString() }.orEmpty()
                setRequestProperty("Range", "bytes=$offset-$end")
            }
            val code = connection.responseCode
            if (code == 401 || code == 403 || code == 451) throw StreamFailure(FailureKind.REFUSED)
            require(connection.contentEncoding?.equals("identity", true) != false)
            val size = connection.contentLengthLong
            val full = validateRange(code, connection.getHeaderField("Content-Range"), size, offset, length)
            checkObject(connection, full)
            val input = connection.inputStream
            object : ByteStream {
                override val length = size
                private var remaining = size

                override fun read(target: ByteArray, start: Int, count: Int): Int = network {
                    if (count == 0) 0 else if (remaining == 0L) -1 else {
                        val read = input.read(target, start, minOf(count.toLong(), remaining).toInt())
                        check(read > 0)
                        remaining -= read
                        read
                    }
                }

                override fun close() = network {
                    try { input.close() } finally { connection.disconnect() }
                }
            }
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }
}
