package my.elyms.music.data.account

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import my.elyms.music.data.protocol.Gateway
import my.elyms.music.data.protocol.Layer
import my.elyms.music.data.protocol.Operation
import my.elyms.music.data.protocol.QrExchange
import my.elyms.music.data.protocol.QrImage
import my.elyms.music.data.protocol.QrPayload
import my.elyms.music.data.protocol.QrProperties
import my.elyms.music.data.protocol.QrRequests
import my.elyms.music.data.protocol.Request
import my.elyms.music.data.protocol.Response
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.Session
import my.elyms.music.data.protocol.Signal
import my.elyms.music.data.protocol.classify
import my.elyms.music.data.protocol.wire
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

internal interface QrSocket {
    fun send(bytes: ByteArray): Boolean
    fun close()
}

internal interface QrSocketListener {
    fun onOpen()
    fun onBinary(bytes: ByteArray)
    fun onClosed()
    fun onFailure(httpStatus: Int?)
}

internal fun interface QrSocketFactory {
    fun open(url: String, listener: QrSocketListener): QrSocket
}

internal class OkHttpQrSocketFactory(client: OkHttpClient) : QrSocketFactory {
    private val wsClient = client.newBuilder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    override fun open(url: String, listener: QrSocketListener): QrSocket {
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("Sec-WebSocket-Protocol", "mqtt")
            .header("User-Agent", "Mozilla/5.0")
            .header("Origin", "https://y.qq.com")
            .build()
        val socket = wsClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                listener.onBinary(bytes.toByteArray())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                listener.onClosed()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                listener.onFailure(response?.code)
            }
        })
        return object : QrSocket {
            override fun send(bytes: ByteArray): Boolean = socket.send(bytes.toByteString(0, bytes.size))
            override fun close() {
                socket.close(1000, "closed")
                socket.cancel()
            }
        }
    }
}

/**
 * 生产扫码网关：通过 musicu CGI 发起 CreateQRCode / Login，
 * 并经 wss://mu.y.qq.com:443/ws/handshake 建立 MQTT 5.0 订阅通道接收扫码状态推送。
 * 每次尝试仅建立一条订阅，不自动重连；[close] 清理对应尝试的 WebSocket 与缓冲事件。
 */
private fun defaultElapsedMs(): Long = try {
    android.os.SystemClock.elapsedRealtime()
} catch (_: RuntimeException) {
    System.nanoTime() / 1_000_000L
}

internal class HttpQrGateway(
    private val sender: AccountHttpSender,
    private val socketFactory: QrSocketFactory,
    private val ct: Int = DEFAULT_QR_CT,
    private val cv: Int = DEFAULT_QR_CV,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = ::defaultElapsedMs,
    private val keepAliveIntervalMs: Long = DEFAULT_KEEP_ALIVE_PING_MS
) : QrGateway {
    init {
        require(keepAliveIntervalMs > 0L)
    }

    constructor(client: OkHttpClient = defaultAccountHttpClient()) : this(
        sender = OkHttpAccountSender(client),
        socketFactory = OkHttpQrSocketFactory(client)
    )

    private val sessionsLock = Any()
    private val sessions = mutableMapOf<String, AttemptSession>()
    private val closedAttempts = LinkedHashSet<String>()

    override suspend fun create(attemptId: String): Challenge = withContext(ioDispatcher) {
        val requestBody = wire.encodeToString(QrRequests.create(ct, cv))
        val http = sender.post(Gateway.STANDARD.url, requestBody, null)
        checkHttpStatus(http.code)
        val response = try {
            wire.decodeFromString<Response<QrImage>>(http.body)
        } catch (error: SerializationException) {
            throw IOException("Invalid CreateQRCode response", error)
        }
        checkLoginCode(Layer.ENVELOPE, response.code)
        checkLoginCode(Layer.CALL, response.req_0?.code)
        val image = response.req_0?.data ?: throw IOException("Missing QR image data")
        if (image.qrcodeID.isBlank() || image.qrcode.substringAfterLast(',').isBlank()) {
            throw IOException("Incomplete QR image payload")
        }
        Challenge(image, deadlineMs = null)
    }

    override suspend fun poll(attemptId: String, subscription: QrRequests.Subscription): QrEvent? {
        val session = synchronized(sessionsLock) {
            if (attemptId in closedAttempts) return null
            sessions[attemptId] ?: AttemptSession(
                attemptId = attemptId,
                subscription = subscription,
                socketFactory = socketFactory,
                now = now,
                keepAliveIntervalMs = keepAliveIntervalMs
            ).also {
                sessions[attemptId] = it
            }
        }
        session.ensureStarted()
        session.maybeKeepAlive()
        return session.drainNext()
    }

    override suspend fun exchange(request: Request<QrExchange>): Candidate = withContext(ioDispatcher) {
        val requestBody = wire.encodeToString(request)
        val http = sender.post(Gateway.STANDARD.url, requestBody, null)
        checkHttpStatus(http.code)
        val response = try {
            wire.decodeFromString<Response<JsonObject>>(http.body)
        } catch (error: SerializationException) {
            throw IOException("Invalid Login exchange response", error)
        }
        checkLoginCode(Layer.ENVELOPE, response.code)
        checkLoginCode(Layer.CALL, response.req_0?.code)
        val data = response.req_0?.data ?: throw IOException("Missing Login session data")
        if ("code" in data) {
            checkLoginCode(Layer.DATA, (data["code"] as? JsonPrimitive)?.intOrNull)
        }
        val session = try {
            wire.decodeFromJsonElement<Session>(data)
        } catch (error: SerializationException) {
            throw IOException("Invalid Session payload", error)
        }
        if (session.musicid <= 0L || session.musickey.isBlank()) {
            throw IOException("Invalid Session credentials")
        }
        val nick = (data["nick"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        Candidate(session.musicid.toString(), encodeStoredSession(session, nick))
    }

    override fun close(attemptId: String) {
        val session = synchronized(sessionsLock) {
            rememberClosed(attemptId)
            sessions.remove(attemptId)
        }
        session?.close()
    }

    fun close() {
        val active = synchronized(sessionsLock) {
            val all = sessions.values.toList()
            for (id in sessions.keys) rememberClosed(id)
            sessions.clear()
            all
        }
        for (session in active) {
            session.close()
        }
    }

    private fun rememberClosed(attemptId: String) {
        closedAttempts.add(attemptId)
        if (closedAttempts.size > MAX_CLOSED_MEMORY) {
            val iterator = closedAttempts.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
    }

    private fun checkHttpStatus(code: Int) {
        when (code) {
            200 -> Unit
            451 -> throw AuthStopped(StopReason.REGION)
            429 -> throw AuthStopped(StopReason.RATE_LIMIT)
            else -> throw IOException("HTTP error $code")
        }
    }

    private fun checkLoginCode(layer: Layer, code: Int?) {
        when (classify(Operation.LOGIN, layer, code)) {
            ResultKind.Success -> Unit
            ResultKind.RegionDenied -> throw AuthStopped(StopReason.REGION)
            ResultKind.ChallengeStopped -> throw AuthStopped(StopReason.CHALLENGE)
            else -> throw IOException("Login protocol error")
        }
    }

    private companion object {
        const val DEFAULT_QR_CT = 11
        const val DEFAULT_QR_CV = 13020508
        const val MAX_CLOSED_MEMORY = 64
        const val DEFAULT_KEEP_ALIVE_PING_MS = 25_000L
    }
}

private class AttemptSession(
    private val attemptId: String,
    private val subscription: QrRequests.Subscription,
    private val socketFactory: QrSocketFactory,
    private val now: () -> Long,
    private val keepAliveIntervalMs: Long
) {
    private val lock = Any()
    private val events = ArrayDeque<QrEvent>()
    private val clientId = "elyms_" + attemptId.filter { it.isLetterOrDigit() }.take(16).ifEmpty { "qr" }

    private var started = false
    private var closed = false
    private var wsOpened = false
    private var connectSent = false
    private var subscribeSent = false
    private var lastActivityMs = 0L
    private var socket: QrSocket? = null
    private var terminalFailure: QrEvent? = null
    private var buffer = ByteArray(0)

    private val listener = object : QrSocketListener {
        override fun onOpen() {
            var target: QrSocket? = null
            var packet: ByteArray? = null
            synchronized(lock) {
                if (closed) return
                wsOpened = true
                val current = socket
                if (current != null && !connectSent) {
                    connectSent = true
                    lastActivityMs = now()
                    target = current
                    packet = Mqtt5Wire.encodeConnect(clientId, subscription)
                }
            }
            val sendTarget = target
            val sendBytes = packet
            if (sendTarget != null && sendBytes != null) {
                sendPacket(sendTarget, sendBytes)
            }
        }

        override fun onBinary(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            val outgoing = mutableListOf<ByteArray>()
            var target: QrSocket? = null
            synchronized(lock) {
                if (closed) return
                if (buffer.size + bytes.size > MAX_BUFFER_BYTES) {
                    markFailedLocked(Signal.MALFORMED)
                    return
                }
                buffer = if (buffer.isEmpty()) bytes.copyOf() else buffer + bytes
                target = socket
                processBufferLocked(outgoing)
            }
            val activeSocket = target
            if (activeSocket != null) {
                for (packet in outgoing) {
                    if (!sendPacket(activeSocket, packet)) break
                }
            }
        }

        override fun onClosed() {
            synchronized(lock) {
                if (!closed) {
                    markFailedLocked(Signal.NETWORK)
                }
            }
        }

        override fun onFailure(httpStatus: Int?) {
            val signal = when (httpStatus) {
                451 -> Signal.REGION
                429 -> Signal.RATE_LIMIT
                else -> Signal.NETWORK
            }
            synchronized(lock) {
                if (!closed) {
                    markFailedLocked(signal)
                }
            }
        }
    }

    fun ensureStarted() {
        val shouldStart = synchronized(lock) {
            if (started || closed) false
            else {
                started = true
                true
            }
        }
        if (!shouldStart) return
        val opened = try {
            socketFactory.open(QrRequests.socket, listener)
        } catch (_: Exception) {
            synchronized(lock) { markFailedLocked(Signal.NETWORK) }
            return
        }
        var shouldClose = false
        var packet: ByteArray? = null
        synchronized(lock) {
            if (closed) {
                shouldClose = true
            } else {
                socket = opened
                if (wsOpened && !connectSent) {
                    connectSent = true
                    lastActivityMs = now()
                    packet = Mqtt5Wire.encodeConnect(clientId, subscription)
                }
            }
        }
        val sendBytes = packet
        if (shouldClose) {
            try { opened.close() } catch (_: Exception) { /* 忽略清理异常 */ }
        } else if (sendBytes != null) {
            sendPacket(opened, sendBytes)
        }
    }

    fun maybeKeepAlive() {
        var target: QrSocket? = null
        synchronized(lock) {
            if (closed || !subscribeSent || terminalFailure != null) return
            val current = socket ?: return
            val currentTime = now()
            if (currentTime - lastActivityMs < keepAliveIntervalMs) return
            lastActivityMs = currentTime
            target = current
        }
        val activeSocket = target ?: return
        sendPacket(activeSocket, Mqtt5Wire.encodePingReq())
    }

    fun drainNext(): QrEvent? {
        return synchronized(lock) {
            if (closed) return@synchronized null
            events.removeFirstOrNull() ?: terminalFailure?.also { terminalFailure = null }
        }
    }

    fun close() {
        val current = synchronized(lock) {
            if (closed) return
            closed = true
            events.clear()
            terminalFailure = null
            buffer = ByteArray(0)
            socket.also { socket = null }
        }
        if (current != null) {
            try { current.close() } catch (_: Exception) { /* 忽略清理异常 */ }
        }
    }

    private fun sendPacket(target: QrSocket, packet: ByteArray): Boolean {
        val ok = try {
            target.send(packet)
        } catch (_: Exception) {
            false
        }
        if (!ok) {
            synchronized(lock) {
                if (!closed) markFailedLocked(Signal.NETWORK)
            }
        }
        return ok
    }

    private fun markFailedLocked(signal: Signal) {
        if (terminalFailure == null) {
            terminalFailure = QrEvent(attemptId, "error", signals = setOf(signal))
        }
    }

    private fun processBufferLocked(outgoing: MutableList<ByteArray>) {
        var offset = 0
        while (offset < buffer.size) {
            when (val frame = Mqtt5Wire.tryDecodeFrame(buffer, offset)) {
                Mqtt5Wire.FrameResult.Incomplete -> break
                Mqtt5Wire.FrameResult.Malformed -> {
                    markFailedLocked(Signal.MALFORMED)
                    buffer = ByteArray(0)
                    return
                }
                is Mqtt5Wire.FrameResult.Complete -> {
                    offset = frame.nextOffset
                    handleFrameLocked(frame, outgoing)
                    if (terminalFailure != null) {
                        buffer = ByteArray(0)
                        return
                    }
                }
            }
        }
        buffer = if (offset == 0) buffer else if (offset >= buffer.size) ByteArray(0) else buffer.copyOfRange(offset, buffer.size)
    }

    private fun handleFrameLocked(frame: Mqtt5Wire.FrameResult.Complete, outgoing: MutableList<ByteArray>) {
        when (frame.packetType) {
            Mqtt5Wire.TYPE_CONNACK -> {
                val reason = Mqtt5Wire.parseConnAckReason(frame.flags, frame.body)
                if (reason == null) {
                    markFailedLocked(Signal.MALFORMED)
                } else if (reason != 0) {
                    markFailedLocked(Signal.NETWORK)
                } else if (!subscribeSent) {
                    subscribeSent = true
                    lastActivityMs = now()
                    outgoing.add(Mqtt5Wire.encodeSubscribe(1, subscription))
                }
            }
            Mqtt5Wire.TYPE_SUBACK -> {
                val granted = Mqtt5Wire.parseSubAckGranted(frame.flags, frame.body)
                if (granted == null) {
                    markFailedLocked(Signal.MALFORMED)
                } else if (!granted) {
                    markFailedLocked(Signal.NETWORK)
                }
            }
            Mqtt5Wire.TYPE_PUBLISH -> {
                val publish = Mqtt5Wire.parsePublish(frame.flags, frame.body)
                if (publish == null) {
                    markFailedLocked(Signal.MALFORMED)
                    return
                }
                if (publish.qos == 1 && publish.packetId != null) {
                    lastActivityMs = now()
                    outgoing.add(Mqtt5Wire.encodePubAck(publish.packetId))
                }
                if (publish.topic != subscription.topic) return
                val event = toQrEvent(publish)
                events.addLast(event)
            }
            Mqtt5Wire.TYPE_PINGRESP -> Unit
            Mqtt5Wire.TYPE_DISCONNECT -> markFailedLocked(Signal.NETWORK)
            else -> Unit
        }
    }

    private fun toQrEvent(publish: Mqtt5Wire.PublishPacket): QrEvent {
        val payloadText = if (publish.payload.isEmpty()) "" else publish.payload.decodeToString()
        val type = publish.userProperties["type"]?.takeIf { it.isNotBlank() }
            ?: payloadText.takeIf { it.isNotBlank() }?.let {
                try { wire.decodeFromString<QrProperties>(it).type.takeIf(String::isNotBlank) }
                catch (_: Exception) { null }
            }
            ?: return QrEvent(attemptId, "error", signals = setOf(Signal.MALFORMED))

        if (type == "cookies") {
            val payload = try {
                wire.decodeFromString<QrPayload>(payloadText)
            } catch (_: Exception) {
                return QrEvent(attemptId, "error", signals = setOf(Signal.MALFORMED))
            }
            if (payload.cookies == null) {
                return QrEvent(attemptId, "error", signals = setOf(Signal.MALFORMED))
            }
            return QrEvent(attemptId, "cookies", payload)
        }
        return QrEvent(attemptId, type)
    }

    private companion object {
        const val MAX_BUFFER_BYTES = 1024 * 1024
    }
}

/** 轻量 MQTT 5.0 帧编解码，仅覆盖扫码通道所需的 CONNECT/CONNACK/SUBSCRIBE/SUBACK/PUBLISH/PUBACK。 */
internal object Mqtt5Wire {
    const val TYPE_CONNECT = 1
    const val TYPE_CONNACK = 2
    const val TYPE_PUBLISH = 3
    const val TYPE_PUBACK = 4
    const val TYPE_SUBSCRIBE = 8
    const val TYPE_SUBACK = 9
    const val TYPE_PINGREQ = 12
    const val TYPE_PINGRESP = 13
    const val TYPE_DISCONNECT = 14

    private const val PROP_AUTH_METHOD = 0x15
    private const val PROP_USER_PROPERTY = 0x26
    private const val MAX_PACKET_BODY = 512 * 1024

    sealed interface FrameResult {
        data object Incomplete : FrameResult
        data object Malformed : FrameResult
        class Complete(
            val packetType: Int,
            val flags: Int,
            val body: ByteArray,
            val nextOffset: Int
        ) : FrameResult
    }

    class PublishPacket(
        val topic: String,
        val qos: Int,
        val packetId: Int?,
        val userProperties: Map<String, String>,
        val payload: ByteArray
    )

    fun encodeConnect(clientId: String, subscription: QrRequests.Subscription): ByteArray {
        val props = ByteArrayOutputStream()
        props.write(PROP_AUTH_METHOD)
        props.writeMqttString(subscription.authMethod)
        for ((key, value) in subscription.connect) {
            props.write(PROP_USER_PROPERTY)
            props.writeMqttString(key)
            props.writeMqttString(value)
        }
        val propBytes = props.toByteArray()

        val body = ByteArrayOutputStream()
        body.writeMqttString("MQTT")
        body.write(5) // MQTT 5.0
        body.write(0x02) // Clean Start
        body.write(0)
        body.write(60) // Keep Alive 60s
        body.writeVbi(propBytes.size)
        body.write(propBytes)
        body.writeMqttString(clientId)
        return wrapPacket((TYPE_CONNECT shl 4), body.toByteArray())
    }

    fun encodeSubscribe(packetId: Int, subscription: QrRequests.Subscription): ByteArray {
        val props = ByteArrayOutputStream()
        for ((key, value) in subscription.subscribe) {
            props.write(PROP_USER_PROPERTY)
            props.writeMqttString(key)
            props.writeMqttString(value)
        }
        val propBytes = props.toByteArray()

        val body = ByteArrayOutputStream()
        body.write((packetId ushr 8) and 0xFF)
        body.write(packetId and 0xFF)
        body.writeVbi(propBytes.size)
        body.write(propBytes)
        body.writeMqttString(subscription.topic)
        body.write(0x00) // QoS 0
        return wrapPacket((TYPE_SUBSCRIBE shl 4) or 0x02, body.toByteArray())
    }

    fun encodePubAck(packetId: Int): ByteArray = byteArrayOf(
        (TYPE_PUBACK shl 4).toByte(),
        2,
        ((packetId ushr 8) and 0xFF).toByte(),
        (packetId and 0xFF).toByte()
    )

    fun encodePingReq(): ByteArray = byteArrayOf(
        (TYPE_PINGREQ shl 4).toByte(),
        0
    )

    fun tryDecodeFrame(data: ByteArray, start: Int): FrameResult {
        if (start >= data.size) return FrameResult.Incomplete
        val header = data[start].toInt() and 0xFF
        val packetType = header ushr 4
        val flags = header and 0x0F
        val vbi = readVbi(data, start + 1, data.size) ?: return FrameResult.Incomplete
        if (vbi.value < 0 || vbi.value > MAX_PACKET_BODY) return FrameResult.Malformed
        val end = vbi.nextIndex + vbi.value
        if (end > data.size) return FrameResult.Incomplete
        return FrameResult.Complete(packetType, flags, data.copyOfRange(vbi.nextIndex, end), end)
    }

    fun parseConnAckReason(flags: Int, body: ByteArray): Int? {
        if (flags != 0 || body.size < 2) return null
        return body[1].toInt() and 0xFF
    }

    fun parseSubAckGranted(flags: Int, body: ByteArray): Boolean? {
        if (flags != 0 || body.size < 4) return null
        val propLen = readVbi(body, 2, body.size) ?: return null
        if (propLen.value < 0) return null
        val reasonIndex = propLen.nextIndex + propLen.value
        if (reasonIndex >= body.size) return null
        val reasonCode = body[reasonIndex].toInt() and 0xFF
        return reasonCode <= 0x02
    }

    fun parsePublish(flags: Int, body: ByteArray): PublishPacket? {
        val qos = (flags ushr 1) and 0x03
        if (qos == 3) return null
        var pos = 0
        val topic = readMqttString(body, pos, body.size) ?: return null
        pos = topic.nextIndex
        val packetId = if (qos > 0) {
            if (pos + 2 > body.size) return null
            val id = ((body[pos].toInt() and 0xFF) shl 8) or (body[pos + 1].toInt() and 0xFF)
            pos += 2
            id
        } else {
            null
        }
        val propLen = readVbi(body, pos, body.size) ?: return null
        if (propLen.value < 0) return null
        pos = propLen.nextIndex
        val propEnd = pos + propLen.value
        if (propEnd > body.size) return null

        val userProperties = mutableMapOf<String, String>()
        while (pos < propEnd) {
            val id = body[pos++].toInt() and 0xFF
            pos = when (id) {
                0x01, 0x17, 0x19, 0x24, 0x25, 0x28, 0x29, 0x2A -> pos + 1
                0x13, 0x21, 0x22, 0x23 -> pos + 2
                0x02, 0x11, 0x18, 0x27 -> pos + 4
                0x0B -> {
                    val v = readVbi(body, pos, propEnd) ?: return null
                    if (v.value < 0) return null
                    v.nextIndex
                }
                0x03, 0x08, 0x12, 0x15, 0x1A, 0x1C, 0x1F -> {
                    val s = readMqttString(body, pos, propEnd) ?: return null
                    s.nextIndex
                }
                0x09, 0x16 -> {
                    val b = readMqttBinaryLength(body, pos, propEnd) ?: return null
                    b
                }
                PROP_USER_PROPERTY -> {
                    val key = readMqttString(body, pos, propEnd) ?: return null
                    val value = readMqttString(body, key.nextIndex, propEnd) ?: return null
                    userProperties[key.value] = value.value
                    value.nextIndex
                }
                else -> return null
            }
            if (pos > propEnd) return null
        }

        val payload = if (propEnd < body.size) body.copyOfRange(propEnd, body.size) else ByteArray(0)
        return PublishPacket(topic.value, qos, packetId, userProperties, payload)
    }

    private fun wrapPacket(firstByte: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(body.size + 5)
        out.write(firstByte)
        out.writeVbi(body.size)
        out.write(body)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeVbi(value: Int) {
        require(value in 0..268_435_455)
        var x = value
        do {
            var encoded = x and 0x7F
            x = x ushr 7
            if (x > 0) encoded = encoded or 0x80
            write(encoded)
        } while (x > 0)
    }

    private fun ByteArrayOutputStream.writeMqttString(text: String) {
        val bytes = text.encodeToByteArray()
        require(bytes.size <= 0xFFFF)
        write((bytes.size ushr 8) and 0xFF)
        write(bytes.size and 0xFF)
        write(bytes)
    }

    private class VbiResult(val value: Int, val nextIndex: Int)
    private class StringResult(val value: String, val nextIndex: Int)

    private fun readVbi(data: ByteArray, start: Int, limit: Int): VbiResult? {
        var multiplier = 1
        var value = 0
        var pos = start
        for (i in 0 until 4) {
            if (pos >= limit) return null
            val b = data[pos++].toInt() and 0xFF
            value += (b and 0x7F) * multiplier
            if ((b and 0x80) == 0) return VbiResult(value, pos)
            if (i == 3) return VbiResult(-1, pos)
            multiplier *= 128
        }
        return VbiResult(-1, pos)
    }

    private fun readMqttString(data: ByteArray, start: Int, limit: Int): StringResult? {
        if (start + 2 > limit) return null
        val len = ((data[start].toInt() and 0xFF) shl 8) or (data[start + 1].toInt() and 0xFF)
        val end = start + 2 + len
        if (end > limit) return null
        return StringResult(String(data, start + 2, len, Charsets.UTF_8), end)
    }

    private fun readMqttBinaryLength(data: ByteArray, start: Int, limit: Int): Int? {
        if (start + 2 > limit) return null
        val len = ((data[start].toInt() and 0xFF) shl 8) or (data[start + 1].toInt() and 0xFF)
        val end = start + 2 + len
        return if (end <= limit) end else null
    }
}
