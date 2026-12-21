package my.elyms.music.data.lyrics

/**
 * Pure-Kotlin implementation of QQ Music's custom Triple-DES (ECB) cipher used for
 * `GetPlayLyricInfo(crypt=1)` QRC lyric payloads.
 *
 * Standard JCE `DESede/ECB/NoPadding` MUST NOT be used here because QQ Music's cipher
 * intentionally/historically diverges from FIPS 46-3 DES in three ways (cross-verified
 * against `wangqr/QQMusicDES` [MIT], `QMusicWatch/QqQrcDecoder.kt` [Apache-2.0], and
 * `QQMusicApi/algorithms/tripledes.py` [GPL-3.0]):
 *
 * 1. S-Box divergences from FIPS 46-3:
 *    - S2[23] (row 1, col 7 in 0-based 4x16 layout) = `15` (FIPS 46-3 standard: `14`)
 *    - S4[53] (row 3, col 5 in 0-based 4x16 layout) = `10` (FIPS 46-3 standard: `1`)
 * 2. PC-2 D-half offset:
 *    - Indices 24..47 of PC-2 are shifted by +1 compared to standard DES (`42..33`),
 *      leaving index 39 at bit position `57` (beyond the 56-bit CD register), which
 *      evaluates to `0`.
 * 3. Word packing:
 *    - 64-bit data blocks and 64-bit DES keys are loaded/stored as two 32-bit
 *      little-endian words `(w0 << 32) | w1`, then permuted MSB-first.
 *
 * Triple-DES key schedule and cascade (ECB, 8-byte blocks, no PKCS#7 unpadding):
 * - `K1 = "!@#)(*$%"`, `K2 = "123ZXC!@"`, `K3 = "!@#)(NHL"` (public static ASCII keys)
 * - Decrypt: `DES_Decrypt(K3) -> DES_Encrypt(K2) -> DES_Decrypt(K1)`
 * - Encrypt: `DES_Encrypt(K1) -> DES_Decrypt(K2) -> DES_Encrypt(K3)` (used by tests)
 */
internal object QrcTripleDes {
    internal const val BLOCK_SIZE: Int = 8

    private val key1Bytes = "!@#)(*$%".toByteArray(Charsets.US_ASCII)
    private val key2Bytes = "123ZXC!@".toByteArray(Charsets.US_ASCII)
    private val key3Bytes = "!@#)(NHL".toByteArray(Charsets.US_ASCII)

    private val IP = intArrayOf(
        58, 50, 42, 34, 26, 18, 10, 2, 60, 52, 44, 36, 28, 20, 12, 4,
        62, 54, 46, 38, 30, 22, 14, 6, 64, 56, 48, 40, 32, 24, 16, 8,
        57, 49, 41, 33, 25, 17, 9, 1, 59, 51, 43, 35, 27, 19, 11, 3,
        61, 53, 45, 37, 29, 21, 13, 5, 63, 55, 47, 39, 31, 23, 15, 7
    )

    private val FP = intArrayOf(
        40, 8, 48, 16, 56, 24, 64, 32, 39, 7, 47, 15, 55, 23, 63, 31,
        38, 6, 46, 14, 54, 22, 62, 30, 37, 5, 45, 13, 53, 21, 61, 29,
        36, 4, 44, 12, 52, 20, 60, 28, 35, 3, 43, 11, 51, 19, 59, 27,
        34, 2, 42, 10, 50, 18, 58, 26, 33, 1, 41, 9, 49, 17, 57, 25
    )

    private val E = intArrayOf(
        32, 1, 2, 3, 4, 5, 4, 5, 6, 7, 8, 9,
        8, 9, 10, 11, 12, 13, 12, 13, 14, 15, 16, 17,
        16, 17, 18, 19, 20, 21, 20, 21, 22, 23, 24, 25,
        24, 25, 26, 27, 28, 29, 28, 29, 30, 31, 32, 1
    )

    private val P = intArrayOf(
        16, 7, 20, 21, 29, 12, 28, 17, 1, 15, 23, 26, 5, 18, 31, 10,
        2, 8, 24, 14, 32, 27, 3, 9, 19, 13, 30, 6, 22, 11, 4, 25
    )

    private val PC1 = intArrayOf(
        57, 49, 41, 33, 25, 17, 9, 1, 58, 50, 42, 34, 26, 18,
        10, 2, 59, 51, 43, 35, 27, 19, 11, 3, 60, 52, 44, 36,
        63, 55, 47, 39, 31, 23, 15, 7, 62, 54, 46, 38, 30, 22,
        14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 28, 20, 12, 4
    )

    // Custom PC-2: C-half (0..23) matches FIPS 46-3; D-half (24..47) is shifted +1
    // relative to standard DES (entry 39 = 57 reads 0 beyond the 56-bit CD register).
    private val PC2_QQ = intArrayOf(
        14, 17, 11, 24, 1, 5, 3, 28, 15, 6, 21, 10, 23, 19, 12, 4,
        26, 8, 16, 7, 27, 20, 13, 2,
        42, 53, 32, 38, 48, 56, 31, 41, 52, 46, 34, 49, 45, 50, 40, 57,
        35, 54, 47, 43, 51, 37, 30, 33
    )

    private val KEY_SHIFTS = intArrayOf(1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1)

    // Custom S-boxes: identical to FIPS 46-3 except S2[23] = 15 (std 14) and S4[53] = 10 (std 1).
    private val SBOX_QQ = arrayOf(
        intArrayOf(
            14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7,
            0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
            4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0,
            15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13
        ),
        intArrayOf(
            15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10,
            3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5, // index 23: 15 (FIPS 46-3: 14)
            0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15,
            13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9
        ),
        intArrayOf(
            10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8,
            13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
            13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7,
            1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12
        ),
        intArrayOf(
            7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15,
            13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
            10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4,
            3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14 // index 53: 10 (FIPS 46-3: 1)
        ),
        intArrayOf(
            2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9,
            14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
            4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14,
            11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3
        ),
        intArrayOf(
            12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11,
            10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
            9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6,
            4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13
        ),
        intArrayOf(
            4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1,
            13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
            1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2,
            6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12
        ),
        intArrayOf(
            13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7,
            1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
            7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8,
            2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11
        )
    )

    private val decSubkeys3 = generateSubkeys(key3Bytes, decrypt = true)
    private val encSubkeys2 = generateSubkeys(key2Bytes, decrypt = false)
    private val decSubkeys1 = generateSubkeys(key1Bytes, decrypt = true)

    private val encSubkeys1 = generateSubkeys(key1Bytes, decrypt = false)
    private val decSubkeys2 = generateSubkeys(key2Bytes, decrypt = true)
    private val encSubkeys3 = generateSubkeys(key3Bytes, decrypt = false)

    internal fun decryptBlocks(ciphertext: ByteArray): ByteArray {
        require(ciphertext.isNotEmpty() && ciphertext.size % BLOCK_SIZE == 0)
        val out = ByteArray(ciphertext.size)
        var offset = 0
        while (offset < ciphertext.size) {
            val s0 = packLe32(ciphertext, offset)
            val s1 = processBlock(s0, decSubkeys3)
            val s2 = processBlock(s1, encSubkeys2)
            val s3 = processBlock(s2, decSubkeys1)
            unpackLe32(s3, out, offset)
            offset += BLOCK_SIZE
        }
        return out
    }

    internal fun encryptBlocks(plaintext: ByteArray): ByteArray {
        require(plaintext.isNotEmpty() && plaintext.size % BLOCK_SIZE == 0)
        val out = ByteArray(plaintext.size)
        var offset = 0
        while (offset < plaintext.size) {
            val s0 = packLe32(plaintext, offset)
            val s1 = processBlock(s0, encSubkeys1)
            val s2 = processBlock(s1, decSubkeys2)
            val s3 = processBlock(s2, encSubkeys3)
            unpackLe32(s3, out, offset)
            offset += BLOCK_SIZE
        }
        return out
    }

    internal fun desBlock(block: ByteArray, offset: Int, key: ByteArray, decrypt: Boolean): ByteArray {
        require(offset >= 0 && offset + BLOCK_SIZE <= block.size)
        require(key.size == BLOCK_SIZE)
        val subkeys = generateSubkeys(key, decrypt)
        val result = processBlock(packLe32(block, offset), subkeys)
        val out = ByteArray(BLOCK_SIZE)
        unpackLe32(result, out, 0)
        return out
    }

    private fun generateSubkeys(key: ByteArray, decrypt: Boolean): LongArray {
        val cd = permute(packLe32(key, 0), PC1, 64)
        var c = (cd ushr 28) and 0x0FFFFFFFL
        var d = cd and 0x0FFFFFFFL
        val subkeys = LongArray(16)
        for (round in 0 until 16) {
            val shift = KEY_SHIFTS[round]
            c = ((c shl shift) or (c ushr (28 - shift))) and 0x0FFFFFFFL
            d = ((d shl shift) or (d ushr (28 - shift))) and 0x0FFFFFFFL
            val subkey = permute((c shl 28) or d, PC2_QQ, 56)
            subkeys[if (decrypt) 15 - round else round] = subkey
        }
        return subkeys
    }

    private fun processBlock(block64: Long, subkeys: LongArray): Long {
        val permuted = permute(block64, IP, 64)
        var left = (permuted ushr 32) and 0xFFFFFFFFL
        var right = permuted and 0xFFFFFFFFL
        for (round in 0 until 16) {
            val expanded = permute(right, E, 32) xor subkeys[round]
            var sOut = 0L
            for (box in 0 until 8) {
                val chunk = ((expanded ushr (42 - 6 * box)) and 0x3FL).toInt()
                val row = ((chunk and 0x20) ushr 4) or (chunk and 0x01)
                val col = (chunk ushr 1) and 0x0F
                sOut = (sOut shl 4) or (SBOX_QQ[box][row * 16 + col].toLong() and 0x0FL)
            }
            val nextRight = left xor permute(sOut, P, 32)
            left = right
            right = nextRight
        }
        return permute((right shl 32) or left, FP, 64)
    }

    private fun permute(value: Long, table: IntArray, inputBits: Int): Long {
        var out = 0L
        for (pos in table) {
            val bit = if (pos > inputBits) 0L else (value ushr (inputBits - pos)) and 1L
            out = (out shl 1) or bit
        }
        return out
    }

    private fun packLe32(bytes: ByteArray, offset: Int): Long {
        val w0 = (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
        val w1 = (bytes[offset + 4].toLong() and 0xFFL) or
            ((bytes[offset + 5].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 6].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 7].toLong() and 0xFFL) shl 24)
        return (w0 shl 32) or w1
    }

    private fun unpackLe32(value: Long, out: ByteArray, offset: Int) {
        val w0 = (value ushr 32) and 0xFFFFFFFFL
        val w1 = value and 0xFFFFFFFFL
        out[offset] = (w0 and 0xFFL).toByte()
        out[offset + 1] = ((w0 ushr 8) and 0xFFL).toByte()
        out[offset + 2] = ((w0 ushr 16) and 0xFFL).toByte()
        out[offset + 3] = ((w0 ushr 24) and 0xFFL).toByte()
        out[offset + 4] = (w1 and 0xFFL).toByte()
        out[offset + 5] = ((w1 ushr 8) and 0xFFL).toByte()
        out[offset + 6] = ((w1 ushr 16) and 0xFFL).toByte()
        out[offset + 7] = ((w1 ushr 24) and 0xFFL).toByte()
    }
}
