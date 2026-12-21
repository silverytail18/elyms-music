/*
 * Test vector provenance & licenses:
 * - Single-block QQ-DES KAT (`28EAF5BDF9C72A33` with key `!@#)(NHL` -> `B35AD16943327F27`):
 *   Public test vector from QMusicWatch (`app/src/test/java/com/ronan/qmusicwatch/QqQrcDecoderTest.kt:11`,
 *   Apache-2.0; upstream custom DES specification from `wangqr/QQMusicDES`, MIT), recorded in
 *   `design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md` §3.4(1).
 * - All end-to-end QRC XML / LRC / failure vectors below are 100% synthetic (no real accounts,
 *   no real or copyrighted song lyrics).
 */
package my.elyms.music.data.lyrics

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import my.elyms.music.data.protocol.LyricPayload
import my.elyms.music.data.protocol.Operation
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.SchemaGuard
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.TimedWord
import org.junit.Assert.*
import org.junit.Test

class QrcDecoderTest {

    // --- Test helpers (synthetic encryption using the same custom 3DES + zlib pipeline) ---

    private fun toHex(bytes: ByteArray, uppercase: Boolean = true): String {
        val alphabet = if (uppercase) "0123456789ABCDEF" else "0123456789abcdef"
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = alphabet[v ushr 4]
            chars[i * 2 + 1] = alphabet[v and 0x0F]
        }
        return String(chars)
    }

    private fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater()
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(maxOf(input.size, 32))
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun padToBlockMultiple(data: ByteArray, pkcs7: Boolean = false): ByteArray {
        val rem = data.size % QrcTripleDes.BLOCK_SIZE
        val padLen = if (pkcs7) {
            QrcTripleDes.BLOCK_SIZE - rem
        } else if (rem == 0) {
            0
        } else {
            QrcTripleDes.BLOCK_SIZE - rem
        }
        if (padLen == 0) return data
        val out = ByteArray(data.size + padLen)
        System.arraycopy(data, 0, out, 0, data.size)
        if (pkcs7) {
            for (i in data.size until out.size) out[i] = padLen.toByte()
        }
        return out
    }

    private fun encryptSyntheticQrcHex(
        rawBytes: ByteArray,
        pkcs7Padding: Boolean = false,
        uppercase: Boolean = true
    ): String {
        val compressed = zlibCompress(rawBytes)
        val padded = padToBlockMultiple(compressed, pkcs7 = pkcs7Padding)
        val encrypted = QrcTripleDes.encryptBlocks(padded)
        return toHex(encrypted, uppercase = uppercase)
    }

    private fun flipFirstBitOfBlock(hex: String, blockIndex: Int): String {
        val bytes = fromHex(hex)
        val target = blockIndex * QrcTripleDes.BLOCK_SIZE
        bytes[target] = (bytes[target].toInt() xor 0x01).toByte()
        return toHex(bytes)
    }

    // --- 1. QMusicWatch public KAT (Apache-2.0) & divergence from standard JCE DES ---

    @Test
    fun matchesQMusicWatchSingleBlockKatAndProducesZlibHeaderIn3DesCascade() {
        val cipherBlock = fromHex("28EAF5BDF9C72A33")
        val key3 = "!@#)(NHL".toByteArray(Charsets.US_ASCII) // 21402329284E484C

        // Step 1: Single QQ-DES decrypt KAT from QMusicWatch/QqQrcDecoderTest.kt:11 (Apache-2.0)
        val afterK3 = QrcTripleDes.desBlock(cipherBlock, 0, key3, decrypt = true)
        assertEquals("B35AD16943327F27", toHex(afterK3))

        // Full 3-stage DED cascade: Dec(K3) -> Enc(K2) -> Dec(K1) yields RFC 1950 zlib header 78 9C
        val plainBlock = QrcTripleDes.decryptBlocks(cipherBlock)
        assertEquals("789C4D9ADB8F5D55", toHex(plainBlock))

        // Exact inverse: Enc(K1) -> Dec(K2) -> Enc(K3) reproduces the original ciphertext block
        val reEncrypted = QrcTripleDes.encryptBlocks(plainBlock)
        assertEquals("28EAF5BDF9C72A33", toHex(reEncrypted))

        // Verify standard JCE DES/ECB/NoPadding does NOT match QQ's custom DES
        val stdCipher = Cipher.getInstance("DES/ECB/NoPadding")
        stdCipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key3, "DES"))
        val stdOutput = stdCipher.doFinal(cipherBlock)
        assertNotEquals("B35AD16943327F27", toHex(stdOutput))
    }

    // --- 2. Normal decoding & QRC XML / LRC mapping (synthetic round-trip vectors) ---

    @Test
    fun decodesSyntheticQrcXmlRoundTripAndMapsTimedWords() {
        val qrcXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <QrcInfos>
            <QrcHeadInfo SaveTime="1" Version="100"/>
            <LyricInfo LyricCount="1">
            <Lyric_1 LyricType="1" LyricContent="[ti:Synthetic Demo]&#13;&#10;[0,1200]星(0,400)光(400,800)&#10;[1500,1800]A&amp;B(1500,600) &quot;foo(bar)&quot;(2100,1200)"/>
            </LyricInfo>
            </QrcInfos>
        """.trimIndent()

        // Test both zero-padded uppercase hex and PKCS#7-padded lowercase hex with surrounding whitespace
        val hexUpper = encryptSyntheticQrcHex(qrcXml.toByteArray(Charsets.UTF_8), pkcs7Padding = false, uppercase = true)
        val hexLower = "  \n${encryptSyntheticQrcHex(qrcXml.toByteArray(Charsets.UTF_8), pkcs7Padding = true, uppercase = false)}\t "

        val decodedUpper = QrcDecoder.decodeHex(hexUpper)
        assertEquals(QrcDecodeResult.Decoded(qrcXml), decodedUpper)

        val decodedLower = QrcDecoder.decodeHex(hexLower)
        assertEquals(QrcDecodeResult.Decoded(qrcXml), decodedLower)

        val mapped = QrcLyricsMapper.decodeHexToLines(hexUpper)
        assertTrue(mapped is QrcLinesResult.Parsed)
        val parsed = mapped as QrcLinesResult.Parsed
        assertEquals(qrcXml, parsed.rawText)
        assertTrue(parsed.isWordTimed)
        assertEquals(
            listOf(
                LyricLine(
                    startMs = 0L,
                    text = "星光",
                    words = Snapshot(
                        listOf(
                            TimedWord(0L, 400L, "星"),
                            TimedWord(400L, 1200L, "光")
                        )
                    )
                ),
                LyricLine(
                    startMs = 1500L,
                    text = "A&B \"foo(bar)\"",
                    words = Snapshot(
                        listOf(
                            TimedWord(1500L, 2100L, "A&B"),
                            TimedWord(2100L, 3300L, " \"foo(bar)\"")
                        )
                    )
                )
            ),
            parsed.lines
        )

        val scope = AccountScope("demo", 1L)
        val library = QrcLyricsMapper.toLibraryOrThrow(scope, 456L, parsed)
        assertEquals(scope, library.scope)
        assertEquals(456L, library.capturedAtMs)
        assertEquals(parsed.lines, library.items)
    }

    @Test
    fun decodesExact8ByteAlignedZlibStreamAndStripsUtf8Bom() {
        // Choose synthetic inputs covering every compressedLength % 8 remainder (0..7)
        // to ensure exact 8-byte-aligned zlib streams (zero trailing padding) succeed cleanly.
        var hitExactMultiple = false
        for (pad in 0 until 64) {
            val extra = buildString {
                for (k in 0 until pad) append(" w$k")
            }
            val lrc = "\uFEFF[00:01.25]Synthetic line$extra\n[00:03.50]Second line"
            val rawBytes = lrc.toByteArray(Charsets.UTF_8)
            val compressed = zlibCompress(rawBytes)
            if (compressed.size % QrcTripleDes.BLOCK_SIZE == 0) {
                hitExactMultiple = true
            }
            val hex = toHex(QrcTripleDes.encryptBlocks(padToBlockMultiple(compressed, pkcs7 = false)))
            val result = QrcDecoder.decodeHex(hex)
            assertEquals(QrcDecodeResult.Decoded(lrc.removePrefix("\uFEFF")), result)
        }
        assertTrue("expected at least one exact 8-byte-aligned zlib stream", hitExactMultiple)
    }

    @Test
    fun decodesSyntheticEncryptedLrcFallbackAndMapsLyricPayloadIndependently() {
        val mainQrc = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="[100,500]Hi(100,500)"/></LyricInfo></QrcInfos>"""
        val transLrc = "[00:00.10]你好\n[00:02.050]世界"

        val mainHex = encryptSyntheticQrcHex(mainQrc.toByteArray(Charsets.UTF_8))
        val transHex = encryptSyntheticQrcHex(transLrc.toByteArray(Charsets.UTF_8))

        // Valid primary + valid LRC trans + empty roma (matching songId=100 empty auxiliary field)
        val decoded = QrcLyricsMapper.decodePayload(
            LyricPayload(songID = 42L, lyric = mainHex, trans = transHex, roma = "")
        )
        assertEquals(42L, decoded.songId)
        assertTrue(decoded.lyric is QrcLinesResult.Parsed)
        assertTrue((decoded.lyric as QrcLinesResult.Parsed).isWordTimed)
        assertNull(decoded.roma)

        val transParsed = decoded.trans as QrcLinesResult.Parsed
        assertFalse(transParsed.isWordTimed)
        assertEquals(
            listOf(
                LyricLine(100L, "你好", Snapshot(emptyList())),
                LyricLine(2050L, "世界", Snapshot(emptyList()))
            ),
            transParsed.lines
        )

        // Independent per-field degradation: corrupt trans must not break valid primary lyric
        val degraded = QrcLyricsMapper.decodePayload(
            LyricPayload(songID = 42L, lyric = mainHex, trans = flipFirstBitOfBlock(transHex, 0), roma = null)
        )
        assertTrue(degraded.lyric is QrcLinesResult.Parsed)
        assertEquals(
            QrcLinesResult.Failed(QrcFailureReason.ZLIB_CORRUPT, ResultKind.SchemaChanged),
            degraded.trans
        )
    }

    // --- 3. Failure modes & :data error classification mapping ---

    @Test
    fun rejectsEmptyAndBlankInputWithoutSilentEmptySuccess() {
        for (empty in listOf("", "   ", "\r\n\t ")) {
            val decodeResult = QrcDecoder.decodeHex(empty)
            assertEquals(
                QrcDecodeResult.Failed(QrcFailureReason.EMPTY_INPUT, ResultKind.SchemaChanged),
                decodeResult
            )
            assertTrue((decodeResult as QrcDecodeResult.Failed).kind.stopAutomatic)

            val linesResult = QrcLyricsMapper.decodeHexToLines(empty)
            assertEquals(
                QrcLinesResult.Failed(QrcFailureReason.EMPTY_INPUT, ResultKind.SchemaChanged),
                linesResult
            )
        }

        // Primary lyric empty in LyricPayload must fail rather than emit empty Library
        val payloadResult = QrcLyricsMapper.decodePayload(LyricPayload(songID = 7L, lyric = ""))
        assertEquals(
            QrcLinesResult.Failed(QrcFailureReason.EMPTY_INPUT, ResultKind.SchemaChanged),
            payloadResult.lyric
        )
        try {
            QrcLyricsMapper.toLibraryOrThrow(AccountScope("demo", 1L), 100L, payloadResult.lyric)
            fail("expected QrcDecodeException")
        } catch (e: QrcDecodeException) {
            assertEquals(QrcFailureReason.EMPTY_INPUT, e.reason)
            assertEquals(ResultKind.SchemaChanged, e.kind)
        }
    }

    @Test
    fun rejectsInvalidHexInputs() {
        val badHexCases = listOf(
            "28EAF5BDF9C72A3",     // odd length (15 chars)
            "28EAF5BD",            // 4 bytes, not an 8-byte DES block multiple
            "28EAF5BDF9C72A3G",    // non-hex char
            "ZZZZZZZZZZZZZZZZ",    // invalid hex chars
            "28EAF5BD F9C72A33"    // internal whitespace
        )
        for (bad in badHexCases) {
            assertEquals(
                "case=$bad",
                QrcDecodeResult.Failed(QrcFailureReason.INVALID_HEX, ResultKind.SchemaChanged),
                QrcDecoder.decodeHex(bad)
            )
        }
    }

    @Test
    fun rejectsTamperedCiphertextAcrossBlocksAndTruncation() {
        val longQrc = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="${
            (0 until 12).joinToString("&#10;") { idx -> "[${idx * 1000},900]Line$idx(${idx * 1000},900)" }
        }"/></LyricInfo></QrcInfos>"""
        val validHex = encryptSyntheticQrcHex(longQrc.toByteArray(Charsets.UTF_8))
        val blockCount = validHex.length / 16
        assertTrue("need >= 3 blocks for header/middle/tail tamper tests", blockCount >= 3)

        // Tamper block 0 (corrupts zlib header), middle block (corrupts deflate body), last block (corrupts Adler-32)
        for (blockIdx in listOf(0, blockCount / 2, blockCount - 1)) {
            val tampered = flipFirstBitOfBlock(validHex, blockIdx)
            assertEquals(
                "blockIdx=$blockIdx",
                QrcDecodeResult.Failed(QrcFailureReason.ZLIB_CORRUPT, ResultKind.SchemaChanged),
                QrcDecoder.decodeHex(tampered)
            )
        }

        // Truncate last 8-byte block
        val truncated = validHex.dropLast(16)
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.ZLIB_CORRUPT, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(truncated)
        )
    }

    @Test
    fun rejectsCorruptZlibPayloadsEvenWhen3DesSucceeds() {
        // 1. Valid 3DES encryption of non-zlib plaintext bytes
        val notZlibHex = toHex(QrcTripleDes.encryptBlocks("NOT_ZLIB_HEADER!".toByteArray(Charsets.US_ASCII)))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.ZLIB_CORRUPT, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(notZlibHex)
        )

        // 2. Valid zlib stream with corrupted Adler-32 checksum byte, then validly 3DES-encrypted
        val validZlib = zlibCompress("[00:01.00]Checksum check".toByteArray(Charsets.UTF_8))
        val badChecksum = validZlib.copyOf()
        badChecksum[badChecksum.lastIndex] = (badChecksum[badChecksum.lastIndex].toInt() xor 0xFF).toByte()
        val badChecksumHex = toHex(QrcTripleDes.encryptBlocks(padToBlockMultiple(badChecksum)))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.ZLIB_CORRUPT, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(badChecksumHex)
        )

        // 3. Truncated zlib stream padded with zeros, then validly 3DES-encrypted
        val truncatedZlib = validZlib.copyOf(validZlib.size - 5)
        val truncatedZlibHex = toHex(QrcTripleDes.encryptBlocks(padToBlockMultiple(truncatedZlib)))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.ZLIB_CORRUPT, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(truncatedZlibHex)
        )
    }

    @Test
    fun enforcesInputBytesAndDecodedCharsLimitsSeparatelyIncludingZipBomb() {
        // 1. Oversized hex input rejected before allocation
        val sampleHex = encryptSyntheticQrcHex("[00:01.00]Small".toByteArray(Charsets.UTF_8))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.INPUT_TOO_LARGE, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(sampleHex, maxHexChars = sampleHex.length - 1)
        )

        // 2. Real high-ratio zlib zip-bomb exceeding DEFAULT_MAX_INFLATED_BYTES (2 MiB)
        val bombPlain = ByteArray(QrcDecoder.DEFAULT_MAX_INFLATED_BYTES + 4096) { 'A'.code.toByte() }
        val bombHex = encryptSyntheticQrcHex(bombPlain)
        assertTrue("compressed bomb should be tiny", bombHex.length < 20_000)
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.OUTPUT_TOO_LARGE, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(bombHex)
        )

        // 3. Separate byte vs UTF-16 char budget: 3-byte UTF-8 chars fit in maxDecodedChars=10
        //    but exceed maxInflatedBytes=20; ASCII fits in maxInflatedBytes=20 but exceeds maxDecodedChars=10.
        val cjkText = "歌词测试文本内容一二" // 10 chars, 30 UTF-8 bytes
        val cjkHex = encryptSyntheticQrcHex(cjkText.toByteArray(Charsets.UTF_8))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.OUTPUT_TOO_LARGE, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(cjkHex, maxInflatedBytes = 20, maxDecodedChars = 10)
        )

        val asciiText = "0123456789ABCDEF" // 16 chars, 16 UTF-8 bytes
        val asciiHex = encryptSyntheticQrcHex(asciiText.toByteArray(Charsets.UTF_8))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.OUTPUT_TOO_LARGE, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(asciiHex, maxInflatedBytes = 20, maxDecodedChars = 10)
        )
    }

    @Test
    fun rejectsInvalidUtf8ControlCharsEmptyInflateAndXxeOrMalformedQrc() {
        // Invalid UTF-8 bytes (strict UTF-8 reporting, no silent U+FFFD replacement)
        val badUtf8Hex = encryptSyntheticQrcHex(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte()))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.INVALID_UTF8, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(badUtf8Hex)
        )

        // Non-whitespace ASCII control char
        val controlCharHex = encryptSyntheticQrcHex("hello\u0001world".toByteArray(Charsets.UTF_8))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.UNREADABLE_TEXT, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(controlCharHex)
        )

        // Empty zlib payload (0 bytes) and whitespace-only payload
        val emptyZlibHex = encryptSyntheticQrcHex(ByteArray(0))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.UNREADABLE_TEXT, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(emptyZlibHex)
        )
        val blankTextHex = encryptSyntheticQrcHex("   \r\n\t ".toByteArray(Charsets.UTF_8))
        assertEquals(
            QrcDecodeResult.Failed(QrcFailureReason.UNREADABLE_TEXT, ResultKind.SchemaChanged),
            QrcDecoder.decodeHex(blankTextHex)
        )

        // XXE / DTD declaration rejected
        val xxeXml = """<!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><QrcInfos><LyricInfo><Lyric_1 LyricContent="[0,100]&xxe;(0,100)"/></LyricInfo></QrcInfos>"""
        val xxeHex = encryptSyntheticQrcHex(xxeXml.toByteArray(Charsets.UTF_8))
        assertEquals(
            QrcLinesResult.Failed(QrcFailureReason.INVALID_QRC_FORMAT, ResultKind.SchemaChanged),
            QrcLyricsMapper.decodeHexToLines(xxeHex)
        )

        // Smuggled ASCII control char via numeric XML entity rejected
        val smuggledCtrlXml = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="[0,100]Hi&#1;(0,100)"/></LyricInfo></QrcInfos>"""
        assertEquals(
            QrcLinesResult.Failed(QrcFailureReason.INVALID_QRC_FORMAT, ResultKind.SchemaChanged),
            QrcLyricsMapper.parseDecodedText(smuggledCtrlXml)
        )

        // Metadata-only QRC (zero timed lines) must NOT silently succeed with empty Snapshot
        val metadataOnlyQrc = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="[ti:Only Header]&#10;[ar:Demo]"/></LyricInfo></QrcInfos>"""
        val metadataOnlyHex = encryptSyntheticQrcHex(metadataOnlyQrc.toByteArray(Charsets.UTF_8))
        assertEquals(
            QrcLinesResult.Failed(QrcFailureReason.INVALID_QRC_FORMAT, ResultKind.SchemaChanged),
            QrcLyricsMapper.decodeHexToLines(metadataOnlyHex)
        )
    }

    @Test
    fun schemaGuardTripsAfterThreeDistinctTracksWithDecodeFailures() {
        val guard = SchemaGuard()
        val f1 = QrcDecoder.decodeHex("BAD_HEX") as QrcDecodeResult.Failed
        val f2 = QrcDecoder.decodeHex("") as QrcDecodeResult.Failed
        val f3 = QrcDecoder.decodeHex(toHex(QrcTripleDes.encryptBlocks("01234567".toByteArray(Charsets.US_ASCII)))) as QrcDecodeResult.Failed

        assertFalse(guard.record(Operation.LYRICS, "track-1", f1.kind))
        assertFalse(guard.record(Operation.LYRICS, "track-1", f1.kind))
        assertFalse(guard.record(Operation.LYRICS, "track-2", f2.kind))
        assertTrue(guard.record(Operation.LYRICS, "track-3", f3.kind))
    }

    // --- 4. R2 blocker 4 & suggestions regression tests (F5) ---

    @Test
    fun scalesLinearlyOnLongMalformedEntitiesParensAndLrcTags() {
        val smallN = 12_000
        val largeN = 60_000 // 5x scale: linear ~5x, quadratic ~25x

        fun measureQrc(contentBuilder: (Int) -> String): Pair<Long, Long> {
            val c1 = ScanCounter()
            val xml1 = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="${contentBuilder(smallN)}"/></LyricInfo></QrcInfos>"""
            val r1 = QrcLyricsMapper.parseDecodedText(xml1, c1)
            assertTrue(r1 is QrcLinesResult.Parsed)

            val c2 = ScanCounter()
            val xml2 = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="${contentBuilder(largeN)}"/></LyricInfo></QrcInfos>"""
            val r2 = QrcLyricsMapper.parseDecodedText(xml2, c2)
            assertTrue(r2 is QrcLinesResult.Parsed)
            return c1.steps to c2.steps
        }

        // 1. Unterminated '&' flood (no ';') and repeated 11-char non-entity '&aaaaaaaaaa'
        for (builder in listOf<(Int) -> String>(
            { n -> "[0,1000]" + "&".repeat(n) + "(0,1000)" },
            { n -> "[0,1000]" + "&aaaaaaaaaa".repeat(n / 11) + "(0,1000)" }
        )) {
            val (s1, s2) = measureQrc(builder)
            assertTrue("expected linear upper bound for largeN=$largeN, got $s2", s2 <= 4L * largeN + 512L)
            val ratio = s2.toDouble() / s1.toDouble()
            assertTrue("expected ~5x linear scaling ratio, got $ratio (s1=$s1, s2=$s2)", ratio < 6.5)
        }

        // 2. Unterminated '(' flood, nested '(' with single trailing ')', and partial '(123,' flood
        for (builder in listOf<(Int) -> String>(
            { n -> "[0,1000]" + "(".repeat(n) + "tail(0,1000)" },
            { n -> "[0,1000]" + "(".repeat(n) + ")tail(0,1000)" },
            { n -> "[0,1000]" + "(123,".repeat(n / 5) + "tail(0,1000)" }
        )) {
            val (s1, s2) = measureQrc(builder)
            assertTrue("expected linear upper bound for largeN=$largeN, got $s2", s2 <= 4L * largeN + 512L)
            val ratio = s2.toDouble() / s1.toDouble()
            assertTrue("expected ~5x linear scaling ratio, got $ratio (s1=$s1, s2=$s2)", ratio < 6.5)
        }

        // 3. Long malformed LRC '[' without ']' (bounded tag window)
        val lrcC1 = ScanCounter()
        assertEquals(
            QrcLinesResult.Failed(QrcFailureReason.INVALID_QRC_FORMAT, ResultKind.SchemaChanged),
            QrcLyricsMapper.parseDecodedText("[" + "a".repeat(smallN) + "]", lrcC1)
        )
        val lrcC2 = ScanCounter()
        assertEquals(
            QrcLinesResult.Failed(QrcFailureReason.INVALID_QRC_FORMAT, ResultKind.SchemaChanged),
            QrcLyricsMapper.parseDecodedText("[" + "a".repeat(largeN) + "]", lrcC2)
        )
        assertTrue("bounded LRC tag scan must stay O(1) per malformed header", lrcC2.steps <= 64L)
        assertEquals(lrcC1.steps, lrcC2.steps)
    }

    @Test
    fun ignoresTrailingAppendedCiphertextBlockAfterCompletedZlibStream() {
        val qrcXml = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="[0,500]Ok(0,500)"/></LyricInfo></QrcInfos>"""
        val validHex = encryptSyntheticQrcHex(qrcXml.toByteArray(Charsets.UTF_8))

        // Append a full extra 8-byte encrypted block after the completed zlib stream.
        // Because QRC has no MAC and Inflater terminates at the zlib stream end marker + Adler-32,
        // post-stream padding / trailing blocks are ignored rather than rejected.
        val extraBlockHex = toHex(QrcTripleDes.encryptBlocks("TRAILING".toByteArray(Charsets.US_ASCII)))
        val withAppendedBlock = validHex + extraBlockHex

        assertEquals(QrcDecodeResult.Decoded(qrcXml), QrcDecoder.decodeHex(withAppendedBlock))
    }

    @Test
    fun preservesTrailingUntaggedTextByDegradingOnlyThatLineToLineLevelTiming() {
        val qrcXml = """
            <QrcInfos><LyricInfo><Lyric_1 LyricContent="[0,1000]Hel(0,400)lo(400,400) world&#10;[1000,800]Foo(12(1000,400)Bar(1400,400)&#10;[2000,600]Clean(2000,600)"/></LyricInfo></QrcInfos>
        """.trimIndent()

        val result = QrcLyricsMapper.parseDecodedText(qrcXml)
        assertTrue(result is QrcLinesResult.Parsed)
        val parsed = result as QrcLinesResult.Parsed
        assertTrue(parsed.isWordTimed)
        assertEquals(
            listOf(
                // Line 1 has untagged suffix " world": full text preserved, degraded to line-level timing
                LyricLine(
                    startMs = 0L,
                    text = "Hello world",
                    words = Snapshot(emptyList())
                ),
                // Line 2 verifies digits immediately before a later '(' are preserved as literal text
                LyricLine(
                    startMs = 1000L,
                    text = "Foo(12Bar",
                    words = Snapshot(
                        listOf(
                            TimedWord(1000L, 1400L, "Foo(12"),
                            TimedWord(1400L, 1800L, "Bar")
                        )
                    )
                ),
                // Line 3 remains word-timed without interference
                LyricLine(
                    startMs = 2000L,
                    text = "Clean",
                    words = Snapshot(listOf(TimedWord(2000L, 2600L, "Clean")))
                )
            ),
            parsed.lines
        )
    }
}
