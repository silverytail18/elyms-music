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
    ) : QrcLinesResult

    data class Failed(val reason: QrcFailureReason, val kind: ResultKind) : QrcLinesResult
}

internal data class DecodedLyricPayload(
    val songId: Long,
    val lyric: QrcLinesResult,
    val trans: QrcLinesResult? = null,
    val roma: QrcLinesResult? = null
)

/**
 * Bridges `QrcDecoder` output (QRC XML or LRC text) to `:domain`'s [LyricLine] / [TimedWord]
 * snapshot models and `:data`'s [LyricPayload] wire DTO.
 *
 * Uses a strictly linear, dependency-free scanner for `<Lyric_1 ... LyricContent="...">`
 * that explicitly rejects XML DOCTYPE / ENTITY declarations (XXE guard) and runs identically
 * on plain JVM unit tests without Android XML stubs.
 */
internal object QrcLyricsMapper {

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
        lyric = decodeHexToLines(payload.lyric),
        trans = payload.trans?.takeIf { it.isNotBlank() }?.let(::decodeHexToLines),
        roma = payload.roma?.takeIf { it.isNotBlank() }?.let(::decodeHexToLines)
    )

    internal fun toLibraryOrThrow(
        scope: AccountScope,
        capturedAtMs: Long,
        result: QrcLinesResult
    ): Library<LyricLine> = when (result) {
        is QrcLinesResult.Parsed -> Library(scope, capturedAtMs, result.lines)
        is QrcLinesResult.Failed -> throw QrcDecodeException(result.reason, result.kind)
    }

    internal fun parseDecodedText(text: String): QrcLinesResult {
        if (containsDisallowedXmlDeclaration(text)) {
            return formatFailure()
        }
        val looksLikeQrcXml = text.contains("<QrcInfos", ignoreCase = true) ||
            text.contains("<Lyric_1", ignoreCase = true)
        if (looksLikeQrcXml) {
            val rawContent = extractLyricContentAttribute(text) ?: return formatFailure()
            val content = unescapeXmlEntities(rawContent) ?: return formatFailure()
            val lines = parseQrcContentLines(content)
            if (lines.isEmpty()) return formatFailure()
            return QrcLinesResult.Parsed(
                rawText = text,
                isWordTimed = lines.any { it.words.isNotEmpty() },
                lines = Snapshot(lines)
            )
        }
        val lrcLines = parseLrcLines(text)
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

    // Single-pass XML entity unescaper; rejects smuggled ASCII control characters (< 0x20 except \t\n\r).
    private fun unescapeXmlEntities(raw: String): String? {
        val sb = StringBuilder(raw.length)
        var i = 0
        val n = raw.length
        while (i < n) {
            val ch = raw[i]
            if (ch == '&') {
                val semi = raw.indexOf(';', i + 1)
                if (semi > i + 1 && semi - i <= 12) {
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

    private fun parseQrcContentLines(content: String): List<LyricLine> {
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
            val words = parseQrcWords(body)
            if (words.isNotEmpty()) {
                val joinedText = buildString {
                    for (word in words) append(word.text)
                }
                if (joinedText.isNotEmpty()) {
                    result.add(LyricLine(lineStartMs, joinedText, Snapshot(words)))
                }
            } else if (body.isNotEmpty()) {
                result.add(LyricLine(lineStartMs, body, Snapshot(emptyList())))
            }
        }
        return result
    }

    // Linear scan for `wordText(startMs,durationMs)` tokens; preserves literal parentheses inside text.
    private fun parseQrcWords(body: String): List<TimedWord> {
        val words = mutableListOf<TimedWord>()
        var textStart = 0
        var i = 0
        val n = body.length
        while (i < n) {
            if (body[i] == '(') {
                val close = body.indexOf(')', i + 1)
                if (close > i + 1) {
                    val inside = body.substring(i + 1, close)
                    val comma = inside.indexOf(',')
                    if (comma > 0 && comma < inside.length - 1) {
                        val startStr = inside.substring(0, comma)
                        val durStr = inside.substring(comma + 1)
                        if (isAsciiDigits(startStr) && isAsciiDigits(durStr)) {
                            val wordStart = startStr.toLongOrNull()
                            val wordDuration = durStr.toLongOrNull()
                            if (wordStart != null && wordDuration != null) {
                                val wordText = body.substring(textStart, i)
                                val endMs = if (wordDuration > Long.MAX_VALUE - wordStart) {
                                    Long.MAX_VALUE
                                } else {
                                    wordStart + wordDuration
                                }
                                words.add(TimedWord(wordStart, endMs, wordText))
                                textStart = close + 1
                                i = close + 1
                                continue
                            }
                        }
                    }
                }
            }
            i++
        }
        return words
    }

    private fun parseLrcLines(text: String): List<LyricLine> {
        val entries = mutableListOf<Pair<Long, String>>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            var pos = 0
            val timestamps = mutableListOf<Long>()
            while (pos < line.length && line[pos] == '[') {
                val close = line.indexOf(']', pos + 1)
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
