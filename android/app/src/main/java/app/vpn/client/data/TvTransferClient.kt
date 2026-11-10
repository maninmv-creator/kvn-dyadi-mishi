package app.vpn.client.data

import app.vpn.core.Json
import app.vpn.core.TvPairing
import app.vpn.core.TvTarget
import app.vpn.core.asObj
import app.vpn.core.bool
import app.vpn.core.int
import app.vpn.core.str
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class TvTransferClient {
    private val http = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(12, TimeUnit.SECONDS).build()
    private val json = "application/json".toMediaType()

    suspend fun send(target: TvTarget, input: String, subscription: String, name: String) {
        val url = TvPairing.subscriptionUrl(subscription) ?: throw ApiException(400, "Ссылка подписки недоступна.")
        val code = TvPairing.code(input, target) ?: throw ApiException(400, "Проверьте код на экране телевизора.")
        if (target == TvTarget.HAPP) {
            exchange("https://check.happ.su/sendtv/$code", mapOf("data" to Base64.getEncoder().encodeToString(url.toByteArray())))
            return
        }
        val endpoint = if (target == TvTarget.INCY) "https://check.incytv.com/pair" else KVN_PAIR
        val params = exchange("$endpoint/$code").asObj()
        val sid = decode(params.str("sid"), 16)
        val peer = decode(params.str("ya"), 32)
        val pair = TvPairing.keyPair(code, sid, target)
        val payload = Json.write(mapOf("v" to 1, "type" to "subscription", "url" to url, "name" to name.take(100))).toByteArray()
        val encrypted = pair.encrypt(peer, payload)
        exchange("$endpoint/$code/send", mapOf("yb" to encode(pair.point), "ct" to encode(encrypted)))
    }

    data class Receiver(val code: String, val token: String, val keyPair: TvPairing.KeyPair) {
        val qr: String get() = "kvn-tv://pair/$code"
    }

    suspend fun createReceiver(): Receiver {
        repeat(3) {
            val code = TvPairing.newCode()
            val sid = TvPairing.randomBytes(16)
            val token = encode(TvPairing.randomBytes(32))
            val pair = TvPairing.keyPair(code, sid, TvTarget.KVN)
            try {
                exchange("$KVN_PAIR/init", mapOf("code" to code, "sid" to encode(sid), "ya" to encode(pair.point), "token" to token))
                return Receiver(code, token, pair)
            } catch (error: ApiException) {
                if (error.status != 409) throw error
            }
        }
        throw ApiException(409, "Не удалось получить код. Попробуйте ещё раз.")
    }

    suspend fun receive(receiver: Receiver): String {
        repeat(145) {
            val reply = exchange("$KVN_PAIR/${receiver.code}/result", receiverToken = receiver.token).asObj()
            if (!reply.bool("pending")) {
                val peer = decode(reply.str("yb"), 32)
                val ciphertext = decode(reply.str("ct"), max = 4096)
                val payload = Json.parse(receiver.keyPair.decrypt(peer, ciphertext).decodeToString()).asObj()
                if (payload.int("v") == 1 && payload.str("type") == "subscription") {
                    TvPairing.subscriptionUrl(payload.str("url"))?.let { return it }
                }
                throw ApiException(400, "Телевизор получил неподдерживаемую подписку.")
            }
            delay(2000)
        }
        throw ApiException(404, "Срок действия кода истёк.")
    }

    private suspend fun exchange(url: String, payload: Map<String, String>? = null, receiverToken: String? = null): Any? =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url)
            if (payload != null) builder.post(Json.write(payload).toRequestBody(json))
            if (receiverToken != null) builder.header("Authorization", "Bearer $receiverToken")
            try {
                http.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) throw ApiException(response.code, when (response.code) {
                        400, 404 -> "Проверьте код или получите новый на телевизоре."
                        409 -> "Код уже использован. Получите новый на телевизоре."
                        429 -> "Слишком много попыток. Получите новый код на телевизоре."
                        else -> "Сервис передачи недоступен. Попробуйте позже."
                    })
                    if (url.startsWith("https://check.happ.su/") || response.code == 204) return@use null
                    val body = response.body ?: return@use null
                    val stream = body.source()
                    if (stream.request(8193)) throw ApiException(400, "Телевизор вернул слишком большой ответ.")
                    val raw = stream.readUtf8()
                    if (raw.isEmpty()) null else Json.parse(raw)
                }
            } catch (error: java.io.IOException) {
                throw ApiException(0, "Не удалось связаться с сервисом передачи. Проверьте интернет.")
            }
        }

    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun decode(encoded: String, size: Int? = null, max: Int = size ?: 4096): ByteArray {
        require(encoded.length <= (max * 4 + 2) / 3)
        val bytes = Base64.getUrlDecoder().decode(encoded)
        require(bytes.size <= max && (size == null || bytes.size == size))
        return bytes
    }

    companion object {
        private const val KVN_PAIR = "https://app.unclemisha.ru/v1/tv/pair"
    }
}
