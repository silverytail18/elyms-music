package my.elyms.music.data.protocol

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import my.elyms.music.data.catalog.CatalogFailure
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType

internal fun interface Post {
    suspend fun send(body: String): String
}

internal object AnonymousPost : Post {
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    override suspend fun send(body: String): String = withContext(Dispatchers.IO) {
        val request = okhttp3.Request.Builder().url(Gateway.STANDARD.url)
            .header("User-Agent", "Mozilla/5.0").header("Referer", "https://y.qq.com/")
            .post(body.toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            when (response.code) {
                429 -> throw CatalogFailure(ResultKind.ChallengeStopped)
                451 -> throw CatalogFailure(ResultKind.RegionDenied)
                200 -> Unit
                else -> throw IOException()
            }
            val source = response.body?.source() ?: throw IOException()
            if (source.request(8L * 1024 * 1024 + 1)) throw CatalogFailure(ResultKind.SchemaChanged)
            source.readUtf8()
        }
    }
}

internal inline fun <reified T> Call<T>.body(ct: Int = 24) =
    wire.encodeToString(Request(Common(ct = ct, cv = 0, format = "json"), this))

internal fun checkCode(op: Operation, layer: Layer, code: Int?) {
    val kind = classify(op, layer, code)
    if (kind.stopAutomatic) throw CatalogFailure(kind)
}

internal fun invalid(): Nothing = throw CatalogFailure(ResultKind.SchemaChanged)

internal suspend fun <T> checked(block: suspend () -> T): T = try {
    block()
} catch (_: IOException) {
    throw CatalogFailure(ResultKind.Network)
} catch (_: SerializationException) {
    invalid()
} catch (e: IllegalStateException) {
    if (e is java.util.concurrent.CancellationException) throw e
    invalid()
}

internal suspend fun Post.data(body: String, op: Operation): JsonObject {
    val response = wire.decodeFromString<Response<JsonElement>>(send(body))
    checkCode(op, Layer.ENVELOPE, response.code)
    checkCode(op, Layer.CALL, response.req_0?.code)
    val data = response.req_0?.data as? JsonObject ?: invalid()
    if ("code" in data) checkCode(op, Layer.DATA, (data["code"] as? JsonPrimitive)?.intOrNull)
    return data
}
