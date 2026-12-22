package my.elyms.music.data.lyrics

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import my.elyms.music.data.protocol.Layer
import my.elyms.music.data.protocol.Operation
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.Signal
import my.elyms.music.data.protocol.classify

internal enum class QrcFailureReason {
    EMPTY_INPUT,
    INPUT_TOO_LARGE,
    INVALID_HEX,
    INVALID_BASE64,
    ZLIB_CORRUPT,
    OUTPUT_TOO_LARGE,
    INVALID_UTF8,
    UNREADABLE_TEXT,
    INVALID_QRC_FORMAT
}

internal sealed interface QrcDecodeResult {
    data class Decoded(val text: String) : QrcDecodeResult {
        override fun toString() = "Decoded(redacted)"
    }
    data class Failed(val reason: QrcFailureReason, val kind: ResultKind) : QrcDecodeResult
}

// Never embed ciphertext or decoded lyric payloads in exception messages.
internal class QrcDecodeException(
    val reason: QrcFailureReason,
    val kind: ResultKind
) : Exception("QRC lyric decode failed: $reason ($kind)")

internal fun classifyLyricsDecodeFailure(reason: QrcFailureReason): ResultKind =
    classify(Operation.LYRICS, Layer.DATA, null, setOf(Signal.MALFORMED))

/**
 * Decodes `GetPlayLyricInfo(crypt=1)` hex ciphertext payloads through:
 * `hex decode -> QQ custom 3DES (DED ECB) -> bounded zlib inflate -> strict UTF-8`.
 *
 * All failure modes map through `:data`'s existing [classify] pipeline (`Operation.LYRICS`,
 * `Layer.DATA`, `Signal.MALFORMED` -> [ResultKind.SchemaChanged]) and never silently
 * return empty text as success.
 *
 * Inflated byte budget ([DEFAULT_MAX_INFLATED_BYTES]) and decoded UTF-16 character budget
 * ([DEFAULT_MAX_DECODED_CHARS]) are tracked and enforced separately.
 */
internal object QrcDecoder {
    internal const val DEFAULT_MAX_HEX_CHARS: Int = 4_000_000
    internal const val DEFAULT_MAX_INFLATED_BYTES: Int = 2 * 1024 * 1024
    internal const val DEFAULT_MAX_DECODED_CHARS: Int = 2_000_000

    private const val INFLATE_BUFFER_SIZE: Int = 4096

    internal fun decodeHex(
        hexCiphertext: String,
        maxHexChars: Int = DEFAULT_MAX_HEX_CHARS,
        maxInflatedBytes: Int = DEFAULT_MAX_INFLATED_BYTES,
        maxDecodedChars: Int = DEFAULT_MAX_DECODED_CHARS
    ): QrcDecodeResult {
        require(maxHexChars > 0 && maxInflatedBytes > 0 && maxDecodedChars > 0)

        val trimmed = hexCiphertext.trim()
        if (trimmed.isEmpty()) return fail(QrcFailureReason.EMPTY_INPUT)
        if (trimmed.length > maxHexChars) return fail(QrcFailureReason.INPUT_TOO_LARGE)
        if (trimmed.length % (QrcTripleDes.BLOCK_SIZE * 2) != 0) {
            return fail(QrcFailureReason.INVALID_HEX)
        }

        val cipherBytes = decodeHexBytes(trimmed) ?: return fail(QrcFailureReason.INVALID_HEX)
        val decrypted = QrcTripleDes.decryptBlocks(cipherBytes)

        val inflated = when (val outcome = inflateBounded(decrypted, maxInflatedBytes)) {
            is InflateOutcome.Bytes -> outcome.bytes
            is InflateOutcome.Error -> return fail(outcome.reason)
        }
        return decodeText(inflated, maxDecodedChars)
    }

    /** Base64 LRC shares the Hex path's byte, character and text validation limits. */
    internal fun decodeBase64(input: String): QrcDecodeResult {
        if (input.length > DEFAULT_MAX_HEX_CHARS) return fail(QrcFailureReason.INPUT_TOO_LARGE)
        if (input.length % 4 != 0) return fail(QrcFailureReason.INVALID_BASE64)
        val padding = when {
            input.endsWith("==") -> 2
            input.endsWith("=") -> 1
            else -> 0
        }
        if (input.length / 4 * 3 - padding > DEFAULT_MAX_INFLATED_BYTES) {
            return fail(QrcFailureReason.OUTPUT_TOO_LARGE)
        }
        val bytes = try {
            Base64.getDecoder().decode(input)
        } catch (_: IllegalArgumentException) {
            return fail(QrcFailureReason.INVALID_BASE64)
        }
        return decodeText(bytes, DEFAULT_MAX_DECODED_CHARS)
    }

    private fun decodeText(bytes: ByteArray, maxDecodedChars: Int): QrcDecodeResult {
        val decodedText = decodeStrictUtf8(bytes) ?: return fail(QrcFailureReason.INVALID_UTF8)
        if (decodedText.length > maxDecodedChars) return fail(QrcFailureReason.OUTPUT_TOO_LARGE)

        val text = decodedText.removePrefix("\uFEFF")
        if (!isReadableText(text)) return fail(QrcFailureReason.UNREADABLE_TEXT)
        return QrcDecodeResult.Decoded(text)
    }

    private fun fail(reason: QrcFailureReason): QrcDecodeResult.Failed =
        QrcDecodeResult.Failed(reason, classifyLyricsDecodeFailure(reason))

    private fun decodeHexBytes(hex: String): ByteArray? {
        val out = ByteArray(hex.length / 2)
        var i = 0
        var j = 0
        while (i < hex.length) {
            val hi = hexNibble(hex[i])
            val lo = hexNibble(hex[i + 1])
            if (hi < 0 || lo < 0) return null
            out[j] = ((hi shl 4) or lo).toByte()
            i += 2
            j += 1
        }
        return out
    }

    private fun hexNibble(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch.code - '0'.code
        in 'a'..'f' -> ch.code - 'a'.code + 10
        in 'A'..'F' -> ch.code - 'A'.code + 10
        else -> -1
    }

    private sealed interface InflateOutcome {
        class Bytes(val bytes: ByteArray) : InflateOutcome
        class Error(val reason: QrcFailureReason) : InflateOutcome
    }

    private fun inflateBounded(input: ByteArray, maxInflatedBytes: Int): InflateOutcome {
        val inflater = Inflater(false)
        try {
            inflater.setInput(input)
            val output = ByteArrayOutputStream(minOf(input.size * 2, INFLATE_BUFFER_SIZE))
            val buffer = ByteArray(INFLATE_BUFFER_SIZE)
            var totalBytes = 0
            while (!inflater.finished()) {
                val count = try {
                    inflater.inflate(buffer)
                } catch (_: DataFormatException) {
                    return InflateOutcome.Error(QrcFailureReason.ZLIB_CORRUPT)
                }
                if (count > 0) {
                    if (count > maxInflatedBytes - totalBytes) {
                        return InflateOutcome.Error(QrcFailureReason.OUTPUT_TOO_LARGE)
                    }
                    output.write(buffer, 0, count)
                    totalBytes += count
                } else if (inflater.finished()) {
                    break
                } else {
                    return InflateOutcome.Error(QrcFailureReason.ZLIB_CORRUPT)
                }
            }
            return InflateOutcome.Bytes(output.toByteArray())
        } finally {
            inflater.end()
        }
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun isReadableText(text: String): Boolean {
        if (text.isBlank()) return false
        for (ch in text) {
            if (ch == '\uFFFD') return false
            if (ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r') return false
        }
        return true
    }
}
