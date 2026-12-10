package app.vpn.client.data

import app.vpn.core.Balance
import app.vpn.core.DeviceInfo
import app.vpn.core.DeviceOffer
import app.vpn.core.Json
import app.vpn.core.LegalDocs
import app.vpn.core.NewsItem
import app.vpn.core.PaymentMethod
import app.vpn.core.PurchaseOptions
import app.vpn.core.Subscription
import app.vpn.core.SupportTicket
import app.vpn.core.SupportTicketDetail
import app.vpn.core.Tariff
import app.vpn.core.TariffPeriod
import app.vpn.core.TrialInfo
import app.vpn.core.asObj
import app.vpn.core.str
import app.vpn.core.strOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class DeviceLimitReached : Exception("Нет свободных мест для нового устройства.")
class AuthCodeRequired : Exception("Введите код двухфакторной защиты.")
class UserConfirmationRequired(val text: String) : Exception(text)
class EmailCodeRequired : Exception("Введите код из письма.")

class ApiException(val status: Int, message: String, cause: Throwable? = null) : Exception(message, cause)

data class TelegramLogin(val token: String, val url: String, val expiresInSeconds: Int)

/** Всё, что приложению нужно от бота продаж. Чтобы подключить новый бот, достаточно реализовать этот интерфейс. */
interface CabinetBackend {
    fun lastRouletteResult(): app.vpn.core.RouletteResult? = null
    suspend fun confirmAction(): String = throw ApiException(0, "Подтверждение устарело. Повторите действие.")
    suspend fun confirmEmail(code: String): String = throw ApiException(0, "Подтверждение почты недоступно.")
    suspend fun loginEmail(email: String, password: String)
    /** Возвращает true, если пользователь сразу вошёл, и false, если нужно подтвердить email. */
    suspend fun register(email: String, password: String): Boolean
    suspend fun verifyRegistration(link: String) {
        throw ApiException(0, "Подтверждение регистрации в приложении недоступно.")
    }
    suspend fun loginKey(key: String)
    suspend fun news(): List<NewsItem>
    suspend fun newsBody(slug: String): String
    suspend fun requestTelegramLogin(): TelegramLogin
    suspend fun awaitTelegramLogin(login: TelegramLogin)
    suspend fun subscriptions(): List<Subscription>
    suspend fun connectionUrl(subscription: Subscription): String?
    suspend fun accountProfile(): app.vpn.core.AccountProfile? = null
    suspend fun extraOptions(): app.vpn.core.ExtraOptionCatalog? = null
    suspend fun buyExtraOption(subscription: Subscription, option: app.vpn.core.ExtraOption): String = throw ApiException(0, "Опции недоступны.")
    suspend fun requestLinkEmail(email: String): String = throw ApiException(0, "Привязка email недоступна.")
    suspend fun updatePassword(current: String, fresh: String): String = throw ApiException(0, "Изменение пароля недоступно.")
    suspend fun telegramLinked(): Boolean? = null
    suspend fun requestTelegramLink(): String? = null
    suspend fun balance(): Balance
    suspend fun purchaseOptions(): PurchaseOptions
    suspend fun purchaseTariff(tariff: Tariff, period: TariffPeriod, subscription: Subscription?): String
    suspend fun paymentMethods(): List<PaymentMethod>
    suspend fun createTopUp(amount: Long, method: PaymentMethod): String
    suspend fun activatePromo(code: String): String
    suspend fun trialInfo(): TrialInfo
    suspend fun activateTrial(trial: TrialInfo)
    suspend fun devices(subscription: Subscription): List<DeviceInfo>
    suspend fun deleteDevice(subscription: Subscription, hwid: String)
    suspend fun deviceOffers(subscription: Subscription): List<DeviceOffer>
    suspend fun buyDevices(subscription: Subscription, offer: DeviceOffer): String
    suspend fun legalDocs(): LegalDocs
    suspend fun referralInfo(): app.vpn.core.ReferralInfo? = null
    suspend fun rouletteInfo(): app.vpn.core.RouletteInfo? = null
    suspend fun spinRoulette(subscriptionId: String?): app.vpn.core.RouletteResult = throw ApiException(0, "Рулетка недоступна.")
    suspend fun rouletteEnabled(): Boolean
    suspend fun tickets(): List<SupportTicket>
    suspend fun ticket(id: String): SupportTicketDetail
    suspend fun createTicket(title: String, message: String): String
    suspend fun sendTicketMessage(id: String, message: String)
}

/** Токены пользователя. Общие для адаптеров, но при смене бота сбрасываются. */
interface SessionStorage {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class Session(private val store: SessionStorage) {
    private val _loggedIn = MutableStateFlow(store.get(KEY_ACCESS) != null || store.get(KEY_REFRESH) != null || store.get("rw_subscription_only") == "true")
    val loggedIn: StateFlow<Boolean> = _loggedIn
    val subscriptionOnly: Boolean get() = store.get("rw_subscription_only") == "true"

    fun signInSubscription(url: String) {
        clear()
        subscriptionUrl = url
        store.put("rw_subscription_only", "true")
        _loggedIn.value = true
    }

    var access: String?
        get() = store.get(KEY_ACCESS)
        set(value) = store.put(KEY_ACCESS, value)
    var refresh: String?
        get() = store.get(KEY_REFRESH)
        set(value) = store.put(KEY_REFRESH, value)
    var botType: String?
        get() = store.get(KEY_BOT)
        set(value) = store.put(KEY_BOT, value)
    /** Ссылка подписки нужна STEALTHNET для продления входа: токены там живут 7 дней и не обновляются. */
    var subscriptionUrl: String?
        get() = store.get(KEY_SUB_URL)
        set(value) = store.put(KEY_SUB_URL, value)

    fun signIn(accessToken: String, refreshToken: String?) {
        store.put("rw_subscription_only", null)
        access = accessToken
        refresh = refreshToken
        _loggedIn.value = true
    }

    fun clear() {
        store.put("rw_subscription_only", null)
        access = null
        refresh = null
        subscriptionUrl = null
        _loggedIn.value = false
    }

    private companion object {
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
        const val KEY_BOT = "session_bot"
        const val KEY_SUB_URL = "session_subscription_url"
    }
}

class ApiResponse(val status: Int, val body: Any?)

class ApiTransport(http: OkHttpClient, private val baseUrl: () -> String) {
    private val http = http.newBuilder().followRedirects(false).build()
    fun socialBrowserUrl(path: String): String? {
        val allowed = Regex("/api/client/auth/oauth/native/open/[0-9a-f]{64}")
        val base = runCatching { baseUrl().toHttpUrl() }.getOrNull() ?: return null
        if (!base.isHttps || !allowed.matches(path)) return null
        return base.newBuilder().encodedPath(path).query(null).fragment(null).build().toString()
    }
    suspend fun profilePhoto(version: String, token: String): ByteArray? = withContext(Dispatchers.IO) {
        val url = (baseUrl() + "/client/photo").toHttpUrl().newBuilder()
            .addQueryParameter("v", version).build()
        if (!url.isHttps) return@withContext null
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        http.newCall(request).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null || body.contentType()?.type != "image") return@use null
            val limit = 2 * 1024 * 1024L
            val source = body.source()
            if (source.request(limit + 1)) null else source.readByteArray()
        }
    }
    fun referralSiteUrl(code: String): String = baseUrl().toHttpUrl().newBuilder()
        .encodedPath("/").query(null).fragment(null).addQueryParameter("ref", code).build().toString()
    fun registrationToken(link: String): String? {
        val origin = runCatching { baseUrl().toHttpUrl() }.getOrNull() ?: return null
        val url = runCatching { link.trim().toHttpUrl() }.getOrNull() ?: return null
        if (!url.isHttps || url.host != origin.host || url.port != origin.port ||
            url.encodedPath != "/cabinet/verify-email" || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return url.queryParameter("token")?.takeIf { Regex("(?:app_)?[0-9a-fA-F]{64}").matches(it) }
    }
    suspend fun send(
        method: String,
        path: String,
        body: Map<String, Any?>? = null,
        query: Map<String, String> = emptyMap(),
        token: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): ApiResponse = withContext(Dispatchers.IO) {
        val base = baseUrl()
        if (!base.startsWith("https://")) throw ApiException(0, "Адрес кабинета не настроен.")
        val url = (base + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (method != "GET") builder.method(method, Json.write(body ?: emptyMap<String, Any?>()).toRequestBody(JSON))
        try {
            http.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                ApiResponse(response.code, runCatching { Json.parse(text) }.getOrNull())
            }
        } catch (e: java.io.IOException) {
            throw ApiException(0, "Нет связи с сервером. Проверьте интернет.", e)
        }
    }

    fun errorMessage(r: ApiResponse): String {
        val o = r.body.asObj()
        val detail = o["detail"]
        return when {
            detail is String && detail.isNotBlank() -> detail
            detail.asObj().strOrNull("message") != null -> detail.asObj().str("message")
            !o.strOrNull("message").isNullOrBlank() -> o.str("message")
            !o.strOrNull("error").isNullOrBlank() -> o.str("error")
            !o["error"].asObj().strOrNull("message").isNullOrBlank() -> o["error"].asObj().str("message")
            r.status == 429 -> "Слишком много запросов. Попробуйте позже."
            r.status >= 500 -> "Сервер временно недоступен."
            else -> "Ошибка запроса (${r.status})"
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
