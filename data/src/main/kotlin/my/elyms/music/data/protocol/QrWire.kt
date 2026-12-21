package my.elyms.music.data.protocol

import kotlinx.serialization.Serializable

@Serializable internal class CreateQr(val ct: Int, val cv: Int, val tmeAppID: String = "qqmusic")
@Serializable internal class QrImage(val qrcode: String, val qrcodeID: String)
@Serializable internal class QrProperties(val type: String)
@Serializable internal class QrPayload(val cookies: QrCookies? = null)
@Serializable internal class QrCookies(val qqmusic_uin: QrValue, val qqmusic_key: QrValue)
@Serializable internal class QrValue(val value: String)
@Serializable internal class QrExchange(val musicid: Long, val qrCodeID: String, val token: String)

internal object QrRequests {
    const val socket = "wss://mu.y.qq.com:443/ws/handshake"
    private const val module = "music.login.LoginServer"

    fun create(ct: Int, cv: Int) =
        Request(Common(ct = 23, cv = 0), Call(module, "CreateQRCode", CreateQr(ct, cv)))

    fun exchange(id: String, receipt: QrCookies): Request<QrExchange> {
        val raw = receipt.qqmusic_uin.value
        val account = requireNotNull(raw.toLongOrNull())
        require(account > 0 && account.toString() == raw)
        val value = receipt.qqmusic_key.value
        require(id.isNotBlank() && value.isNotBlank())
        return Request(Common(6), Call(module, "Login", QrExchange(account, id, value)))
    }

    // MQTT properties and topic, not an HTTP polling endpoint.
    class Subscription(id: String) {
        init { require(id.isNotBlank() && id.none { it in "/+#" }) }
        val topic = "management.qrcode_login/$id"
        val authMethod = "pass"
        val connect = mapOf(
            "tmeAppID" to "qqmusic", "business" to "management", "hashTag" to id,
            "clientTag" to "management.user", "userID" to id
        )
        val subscribe = mapOf("authorization" to "tmelogin", "pubsub" to "unicast")
    }
}
