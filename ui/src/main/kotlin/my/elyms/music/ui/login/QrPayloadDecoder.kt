package my.elyms.music.ui.login

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.Base64

/**
 * Decodes a plain Base64 PNG QR payload into raw bytes in memory.
 * Never logs or persists the payload.
 */
fun decodeQrPngBytes(payload: String?): ByteArray? {
    val trimmed = payload?.trim()
    if (trimmed.isNullOrEmpty()) return null
    return runCatching {
        val decoded = Base64.getDecoder().decode(trimmed)
        if (decoded.isEmpty()) null else decoded
    }.getOrNull()
}

/**
 * Decodes a plain Base64 PNG QR payload using a caller-supplied [imageDecoder].
 * Returns null on missing, malformed, or undecodable input without throwing.
 */
fun <T> decodeQrPayload(
    payload: String?,
    imageDecoder: (ByteArray) -> T?,
): T? {
    val bytes = decodeQrPngBytes(payload) ?: return null
    return runCatching { imageDecoder(bytes) }.getOrNull()
}

/**
 * Android Bitmap decoder for QR PNG payloads. Keeps decoded image in memory only.
 */
fun decodeQrImageBitmap(payload: String?): ImageBitmap? {
    return decodeQrPayload(payload) { bytes ->
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
}
