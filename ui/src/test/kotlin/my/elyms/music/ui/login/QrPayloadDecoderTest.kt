package my.elyms.music.ui.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QrPayloadDecoderTest {

    @Test
    fun nullAndBlankPayloadsReturnNullWithoutThrowing() {
        assertNull(decodeQrPngBytes(null))
        assertNull(decodeQrPngBytes(""))
        assertNull(decodeQrPngBytes("   "))
        assertNull(decodeQrPayload<String>(null) { "unused" })
    }

    @Test
    fun malformedBase64ReturnsNullWithoutThrowing() {
        assertNull(decodeQrPngBytes("!!!not-valid-base64!!!"))
        assertNull(decodeQrPayload("%%%invalid%%%") { bytes -> bytes.size })
    }

    @Test
    fun failingImageDecoderReturnsNullWithoutThrowing() {
        val resultReturningNull = decodeQrPayload<String>(FakeQrLoginPort.FAKE_QR_PNG_BASE64) { null }
        assertNull(resultReturningNull)

        val resultThrowing = decodeQrPayload<String>(FakeQrLoginPort.FAKE_QR_PNG_BASE64) {
            throw IllegalStateException("corrupted image")
        }
        assertNull(resultThrowing)
    }

    @Test
    fun validBase64PngDecodesExpectedPngHeader() {
        val bytes = decodeQrPngBytes(FakeQrLoginPort.FAKE_QR_PNG_BASE64)
        assertNotNull(bytes)
        val nonNullBytes = bytes!!
        // PNG magic header: 89 50 4E 47 0D 0A 1A 0A
        assertEquals(0x89.toByte(), nonNullBytes[0])
        assertEquals(0x50.toByte(), nonNullBytes[1])
        assertEquals(0x4E.toByte(), nonNullBytes[2])
        assertEquals(0x47.toByte(), nonNullBytes[3])

        val decoded = decodeQrPayload(FakeQrLoginPort.FAKE_QR_PNG_BASE64) { it.size }
        assertEquals(nonNullBytes.size, decoded)
    }
}
