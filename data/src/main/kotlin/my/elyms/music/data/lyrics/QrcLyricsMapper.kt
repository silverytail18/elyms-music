package my.elyms.music.data.lyrics

import my.elyms.music.data.protocol.LyricPayload
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Library
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.TimedWord

internal sealed interface QrcLinesResult {
    data class Parsed(
        val rawText: String,
        val isWordTimed: Boolean,
        val lines: Snapshot<LyricLine>
    ) : QrcLinesResult {
        override fun toString() = "Parsed(redacted)"
    }

    data class Failed(val reason: QrcFailureReason, val kind: ResultKind) : QrcLinesResult
}

internal data class DecodedLyricPayload(
    val songId: Long,
    val lyric: QrcLinesResult,
    val trans: QrcLinesResult? = null,
    val roma: QrcLinesResult? = null
)

internal class ScanCounter(var steps: Long = 0L)

/**
 * Bridges `QrcDecoder` output (QRC XML or LRC text) to `:domain`'s [LyricLine] / [TimedWord]
 * snapshot models and `:data`'s [LyricPayload] wire DTO.
 *
 * Uses strictly linear O(n), dependency-free scanners for `<Lyric_1 ... LyricContent="...">`,
 * XML entity unescaping (bounded candidate window <= 12 chars), QRC word timing (single-pass
 * forward scan without backtracking or failed-candidate copies), and LRC timestamps (bounded
 * tag window <= 32 chars). Explicitly rejects XML DOCTYPE / ENTITY declarations (XXE guard)
 * and runs identically on plain JVM unit tests without Android XML stubs.
 */
internal object QrcLyricsMapper {
    private const val MAX_ENTITY_SCAN_LEN: Int = 12
    private const val MAX_LRC_TAG_SCAN_LEN: Int = 32

    internal fun decodeHexToLines(
        hexCiphertext: String,
        maxHexChars: Int = QrcDecoder.DEFAULT_MAX_HEX_CHARS,
        maxInflatedBytes: Int = QrcDecoder.DEFAULT_MAX_INFLATED_BYTES,
        maxDecodedChars: Int = QrcDecoder.DEFAULT_MAX_DECODED_CHARS
    ): QrcLinesResult = when (
        val decoded = QrcDecoder.decodeHex(hexCiphertext, maxHexChars, maxInflatedBytes, maxDecodedChars)
    ) {
        is QrcDecodeResult.Failed -> QrcLinesResult.Failed(decoded.reason, decoded.kind)
        is QrcDecodeResult.Decoded -> parseDecodedText(decoded.text)
    }

    internal fun decodePayload(payload: LyricPayload): DecodedLyricPayload = DecodedLyricPayload(
        songId = payload.songID,
        lyric = decodeField(payload.lyric),
        trans = payload.trans?.takeIf { it.isNotBlank() }?.let(::decodeField),
        roma = payload.roma?.takeIf { it.isNotBlank() }?.let(::decodeField)
    )

    // Response flags do not determine the encoding of any individual field.
    private fun decodeField(value: String): QrcLinesResult {
        val input = value.trim()
        if (input.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return decodeHexToLines(input)
        }
        return when (val decoded = QrcDecoder.decodeBase64(input)) {
            is QrcDecodeResult.Failed -> QrcLinesResult.Failed(decoded.reason, decoded.kind)
            is QrcDecodeResult.Decoded -> parseDecodedText(decoded.text, counter = null, allowQrc = false)
        }
    }

    internal fun toLibraryOrThrow(
        scope: AccountScope,
        capturedAtMs: Long,
        result: QrcLinesResult
    ): Library<LyricLine> = when (result) {
        is QrcLinesResult.Parsed -> Library(scope, capturedAtMs, result.lines)
        is QrcLinesResult.Failed -> throw QrcDecodeException(result.reason, result.kind)
    }

    internal fun parseDecodedText(text: String): QrcLinesResult =
        parseDecodedText(text, counter = null)

    internal fun parseDecodedText(text: String, counter: ScanCounter?, allowQrc: Boolean = true): QrcLinesResult {
        if (containsDisallowedXmlDeclaration(text)) {
            return formatFailure()
        }
        val looksLikeQrcXml = text.contains("<QrcInfos", ignoreCase = true) ||
            text.contains("<Lyric_1", ignoreCase = true)
        if (looksLikeQrcXml) {
            if (!allowQrc) return formatFailure()
            val rawContent = extractLyricContentAttribute(text) ?: return formatFailure()
            val content = unescapeXmlEntities(rawContent, counter) ?: return formatFailure()
            val lines = parseQrcContentLines(content, counter)
            if (lines.isEmpty()) return formatFailure()
            return QrcLinesResult.Parsed(
                rawText = text,
                isWordTimed = lines.any { it.words.isNotEmpty() },
                lines = Snapshot(lines)
            )
        }
        val lrcLines = parseLrcLines(text, counter)
        if (lrcLines.isEmpty()) return formatFailure()
        return QrcLinesResult.Parsed(
            rawText = text,
            isWordTimed = false,
            lines = Snapshot(lrcLines)
        )
    }

    private fun formatFailure(): QrcLinesResult.Failed =
        QrcLinesResult.Failed(
            QrcFailureReason.INVALID_QRC_FORMAT,
            classifyLyricsDecodeFailure(QrcFailureReason.INVALID_QRC_FORMAT)
        )

    private fun containsDisallowedXmlDeclaration(text: String): Boolean =
        text.contains("<!DOCTYPE", ignoreCase = true) ||
            text.contains("<!ENTITY", ignoreCase = true)

    // Linear quote-aware scan of `<Lyric_1 ... LyricContent="...">` (or single-quoted).
    private fun extractLyricContentAttribute(xml: String): String? {
        val tagStart = xml.indexOf("<Lyric_1", ignoreCase = true)
        if (tagStart < 0) return null
        var i = tagStart + "<Lyric_1".length
        if (i < xml.length && !xml[i].isWhitespace() && xml[i] != '/' && xml[i] != '>') {
            return null
        }
        val n = xml.length
        while (i < n) {
            while (i < n && xml[i].isWhitespace()) i++
            if (i >= n || xml[i] == '>' || (xml[i] == '/' && i + 1 < n && xml[i + 1] == '>')) {
                return null
            }
            val nameStart = i
            while (i < n && !xml[i].isWhitespace() && xml[i] != '=' && xml[i] != '>' && xml[i] != '/') {
                i++
            }
            if (i == nameStart) return null
            val attrName = xml.substring(nameStart, i)
            while (i < n && xml[i].isWhitespace()) i++
            if (i >= n || xml[i] != '=') return null
            i++ // skip '='
            while (i < n && xml[i].isWhitespace()) i++
            if (i >= n) return null
            val quote = xml[i]
            if (quote != '"' && quote != '\'') return null
            i++
            val valueStart = i
            val valueEnd = xml.indexOf(quote, valueStart)
            if (valueEnd < 0) return null
            if (attrName.equals("LyricContent", ignoreCase = true)) {
                return xml.substring(valueStart, valueEnd)
            }
            i = valueEnd + 1
        }
        return null
    }

    // Strict O(n) single-pass XML entity unescaper with bounded candidate window (<= 12 chars);
    // rejects smuggled ASCII control characters (< 0x20 except \t\n\r).
    private fun unescapeXmlEntities(raw: String, counter: ScanCounter?): String? {
        val sb = StringBuilder(raw.length)
        var i = 0
        val n = raw.length
        while (i < n) {
            counter?.let { it.steps++ }
            val ch = raw[i]
            if (ch == '&') {
                val windowEnd = minOf(i + MAX_ENTITY_SCAN_LEN, n - 1)
                var semi = -1
                var k = i + 1
                while (k <= windowEnd) {
                    counter?.let { it.steps++ }
                    val c = raw[k]
                    if (c == ';') {
                        semi = k
                        break
                    }
                    if (c == '&') break
                    k++
                }
                if (semi > i + 1) {
                    val entity = raw.substring(i + 1, semi)
                    val decoded = decodeEntity(entity)
                    if (decoded != null) {
                        if (!isAllowedDecodedString(decoded)) return null
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            if (ch == '\uFFFD' || (ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r')) {
                return null
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    private fun decodeEntity(entity: String): String? = when (entity) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        else -> if (entity.startsWith("#")) decodeNumericEntity(entity) else null
    }

    private fun decodeNumericEntity(entity: String): String? {
        val codePoint = if (entity.length > 2 && (entity[1] == 'x' || entity[1] == 'X')) {
            entity.substring(2).toIntOrNull(16)
        } else {
            entity.substring(1).toIntOrNull(10)
        } ?: return null
        if (codePoint <= 0 || !Character.isValidCodePoint(codePoint)) return null
        if (codePoint in 0xD800..0xDFFF) return null
        return String(Character.toChars(codePoint))
    }

    private fun isAllowedDecodedString(s: String): Boolean {
        for (ch in s) {
            if (ch == '\uFFFD') return false
            if (ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r') return false
        }
        return true
    }

    private class ParsedQrcBody(
        val words: List<TimedWord>,
        val trailingText: String
    )

    private fun parseQrcContentLines(content: String, counter: ScanCounter?): List<LyricLine> {
        val result = mutableListOf<LyricLine>()
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            if (line.isBlank() || !line.startsWith("[")) continue
            val closeBracket = line.indexOf(']')
            if (closeBracket <= 1) continue
            val header = line.substring(1, closeBracket)
            val comma = header.indexOf(',')
            if (comma <= 0) continue // skip metadata tags like [ti:...], [ar:...], [offset:...]
            val lineStartMs = header.substring(0, comma).toLongOrNull() ?: continue
            val lineDurationMs = header.substring(comma + 1).toLongOrNull() ?: continue
            if (lineStartMs < 0L || lineDurationMs < 0L) continue

            val body = line.substring(closeBracket + 1)
            val parsedBody = parseQrcWords(body, counter)
            if (parsedBody.words.isNotEmpty()) {
                val joinedText = buildString {
                    for (word in parsedBody.words) append(word.text)
                    append(parsedBody.trailingText)
                }
                if (joinedText.isNotEmpty()) {
                    // When untagged trailing text follows timed words, preserve the complete line
                    // text and degrade this line to line-level timing so no suffix is dropped and
                    // no unverified word timestamps are fabricated.
                    val lineWords = if (parsedBody.trailingText.isEmpty()) {
                        Snapshot(parsedBody.words)
                    } else {
                        Snapshot(emptyList())
                    }
                    result.add(LyricLine(lineStartMs, joinedText, lineWords))
                }
            } else if (body.isNotEmpty()) {
                result.add(LyricLine(lineStartMs, body, Snapshot(emptyList())))
            }
        }
        return result
    }

    // Strict single-pass O(n) forward scan for `wordText(startMs,durationMs)` tokens:
    // - Advances strictly forward without searching ahead for ')' across arbitrary text.
    // - Never allocates intermediate substrings for failed candidates.
    // - Preserves literal parentheses (including digits before a later '(') inside wordText.
    private fun parseQrcWords(body: String, counter: ScanCounter?): ParsedQrcBody {
        val words = mutableListOf<TimedWord>()
        var textStart = 0
        var i = 0
        val n = body.length
        while (i < n) {
            counter?.let { it.steps++ }
            if (body[i] == '(') {
                var j = i + 1
                var startVal = 0L
                var startDigits = 0
                var overflow = false
                while (j < n && body[j] in '0'..'9') {
                    counter?.let { it.steps++ }
                    val digit = body[j].code - '0'.code
                    if (startVal > (Long.MAX_VALUE - digit) / 10L) {
                        overflow = true
                    } else {
                        startVal = startVal * 10L + digit
                    }
                    startDigits++
                    j++
                }
                if (startDigits > 0 && j < n && body[j] == ',') {
                    counter?.let { it.steps++ }
                    j++
                    var durVal = 0L
                    var durDigits = 0
                    while (j < n && body[j] in '0'..'9') {
                        counter?.let { it.steps++ }
                        val digit = body[j].code - '0'.code
                        if (durVal > (Long.MAX_VALUE - digit) / 10L) {
                            overflow = true
                        } else {
                            durVal = durVal * 10L + digit
                        }
                        durDigits++
                        j++
                    }
                    if (!overflow && durDigits > 0 && j < n && body[j] == ')') {
                        counter?.let { it.steps++ }
                        val wordText = body.substring(textStart, i)
                        val endMs = if (durVal > Long.MAX_VALUE - startVal) {
                            Long.MAX_VALUE
                        } else {
                            startVal + durVal
                        }
                        words.add(TimedWord(startVal, endMs, wordText))
                        textStart = j + 1
                        i = j + 1
                        continue
                    }
                }
                // Characters in (i + 1) until j are strictly digits and at most one ',', so none
                // can be '('. Advance directly to j (preserving body[j] when it is '(').
                i = if (j < n && body[j] == '(') j else j + 1
                continue
            }
            i++
        }
        val trailing = if (textStart < n) body.substring(textStart) else ""
        return ParsedQrcBody(words, trailing)
    }

    private fun parseLrcLines(text: String, counter: ScanCounter?): List<LyricLine> {
        val entries = mutableListOf<Pair<Long, String>>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            var pos = 0
            val timestamps = mutableListOf<Long>()
            while (pos < line.length && line[pos] == '[') {
                counter?.let { it.steps++ }
                val windowEnd = minOf(pos + MAX_LRC_TAG_SCAN_LEN, line.length - 1)
                var close = -1
                var k = pos + 1
                while (k <= windowEnd) {
                    counter?.let { it.steps++ }
                    val c = line[k]
                    if (c == ']') {
                        close = k
                        break
                    }
                    if (c == '[') break
                    k++
                }
                if (close < 0) break
                val tag = line.substring(pos + 1, close)
                val ts = parseLrcTimestampMs(tag) ?: break
                timestamps.add(ts)
                pos = close + 1
            }
            if (timestamps.isNotEmpty()) {
                val lyricText = line.substring(pos).trim()
                if (lyricText.isNotEmpty()) {
                    for (ts in timestamps) {
                        entries.add(ts to lyricText)
                    }
                }
            }
        }
        if (entries.isEmpty()) return emptyList()
        entries.sortBy { it.first }
        return entries.map { (startMs, lyricText) ->
            LyricLine(startMs, lyricText, Snapshot(emptyList()))
        }
    }

    private fun parseLrcTimestampMs(tag: String): Long? {
        val colon = tag.indexOf(':')
        if (colon <= 0 || colon >= tag.length - 1) return null
        val minStr = tag.substring(0, colon)
        if (!isAsciiDigits(minStr)) return null
        val minutes = minStr.toLongOrNull() ?: return null
        if (minutes > (Long.MAX_VALUE - 60_000L) / 60_000L) return null
        val rest = tag.substring(colon + 1)
        val sep = rest.indexOfFirst { it == '.' || it == ':' }
        val secStr: String
        val millis: Long
        if (sep < 0) {
            secStr = rest
            millis = 0L
        } else {
            secStr = rest.substring(0, sep)
            val fracStr = rest.substring(sep + 1)
            if (fracStr.isEmpty() || fracStr.length > 3 || !isAsciiDigits(fracStr)) return null
            val frac = fracStr.toLongOrNull() ?: return null
            millis = when (fracStr.length) {
                1 -> frac * 100L
                2 -> frac * 10L
                else -> frac
            }
        }
        if (secStr.length != 2 || !isAsciiDigits(secStr)) return null
        val seconds = secStr.toLongOrNull() ?: return null
        if (seconds !in 0L..59L) return null
        return minutes * 60_000L + seconds * 1_000L + millis
    }

    private fun isAsciiDigits(s: String): Boolean {
        if (s.isEmpty()) return false
        for (ch in s) {
            if (ch !in '0'..'9') return false
        }
        return true
    }
}
