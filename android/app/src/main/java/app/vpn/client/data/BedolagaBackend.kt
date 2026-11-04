package app.vpn.client.data

import app.vpn.core.Balance
import app.vpn.core.BedolagaMapper
import app.vpn.core.LegalDocs
import app.vpn.core.NewsMapper
import app.vpn.core.DeviceInfo
import app.vpn.core.DeviceMapper
import app.vpn.core.DeviceOffer
import app.vpn.core.PaymentMethod
import app.vpn.core.PurchaseOptions
import app.vpn.core.Subscription
import app.vpn.core.SupportMapper
import app.vpn.core.Tariff
import app.vpn.core.TariffPeriod
import app.vpn.core.TrialInfo
import app.vpn.core.asObj
import app.vpn.core.bool
import app.vpn.core.int
import app.vpn.core.long
import app.vpn.core.str
import app.vpn.core.strOrNull
import java.net.URLEncoder
import java.security.SecureRandom
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Cabinet API бота Bedolaga. */
class BedolagaBackend(private val api: ApiTransport, private val session: Session) : CabinetBackend {
    private val refreshLock = Mutex()
    private val csrf: String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val csrfHeaders = mapOf("X-CSRF-Token" to csrf, "Cookie" to "csrf_token=$csrf")

    override suspend fun loginEmail(email: String, password: String) {
        saveTokens(call("POST", "/cabinet/auth/email/login", mapOf("email" to email, "password" to password), auth = false).body.asObj())
    }

    override suspend fun register(email: String, password: String): Boolean {
        val o = call("POST", "/cabinet/auth/email/register/standalone", mapOf("email" to email, "password" to password, "language" to "ru"), auth = false).body.asObj()
        if (o.bool("requires_verification", true)) return false
        loginEmail(email, password)
        return true
    }

    override suspend fun news() = NewsMapper.bedolagaList(call("GET", "/cabinet/news", query = mapOf("limit" to "50")).body)

    override suspend fun newsBody(slug: String) = NewsMapper.bedolagaBody(call("GET", "/cabinet/news/$slug").body)

    override suspend fun requestTelegramLogin(): TelegramLogin {
        val o = call("POST", "/cabinet/auth/deeplink/request", emptyMap<String, Any?>(), auth = false).body.asObj()
        return TelegramLogin(o.str("token"), "https://t.me/${o.str("bot_username")}?start=webauth_${o.str("token")}", o.int("expires_in", 300))
    }

    /** Сервер отвечает 202, пока пользователь не подтвердил вход в боте. */
    override suspend fun awaitTelegramLogin(login: TelegramLogin) {
        val deadline = System.currentTimeMillis() + login.expiresInSeconds * 1000L
        while (System.currentTimeMillis() < deadline) {
            val r = call("POST", "/cabinet/auth/deeplink/poll", mapOf("token" to login.token), auth = false)
            if (r.status == 200) {
                saveTokens(r.body.asObj())
                return
            }
            delay(POLL_MS)
        }
        throw ApiException(410, "Время ожидания истекло. Попробуйте ещё раз.")
    }

    override suspend fun subscriptions() = BedolagaMapper.subscriptions(call("GET", "/cabinet/subscriptions").body)

    override suspend fun connectionUrl(subscription: Subscription): String? =
        call("GET", "/cabinet/subscription/connection-link", query = mapOf("subscription_id" to subscription.id)).body.asObj().strOrNull("subscription_url")

    override suspend fun balance(): Balance = BedolagaMapper.balance(call("GET", "/cabinet/balance").body)

    override suspend fun purchaseOptions(): PurchaseOptions = BedolagaMapper.purchaseOptions(call("GET", "/cabinet/subscription/purchase-options").body)

    override suspend fun purchaseTariff(tariff: Tariff, period: TariffPeriod, subscription: Subscription?): String {
        val body = linkedMapOf<String, Any?>("tariff_id" to tariff.id.toLong(), "period_days" to period.days.toLong())
        subscription?.takeIf { it.tariffId == tariff.id }?.let { body["subscription_id"] = it.id.toLong() }
        return call("POST", "/cabinet/subscription/purchase-tariff", body).body.asObj().str("message", "Готово")
    }

    override suspend fun paymentMethods(): List<PaymentMethod> = BedolagaMapper.paymentMethods(call("GET", "/cabinet/balance/payment-methods").body)

    override suspend fun createTopUp(amount: Long, method: PaymentMethod): String {
        val body = mapOf("amount_kopeks" to amount * 100, "payment_method" to method.id, "language" to "ru")
        val url = call("POST", "/cabinet/balance/topup", body).body.asObj().str("payment_url")
        if (url.isEmpty()) throw ApiException(0, "Этот способ оплаты недоступен в приложении.")
        return url
    }

    override suspend fun activatePromo(code: String): String {
        val o = call("POST", "/cabinet/promocode/activate", mapOf("code" to code)).body.asObj()
        if (!o.bool("success", true)) throw ApiException(400, o.str("message").ifEmpty { "Промокод не подошёл" })
        return o.strOrNull("bonus_description") ?: o.str("message", "Промокод применён")
    }

    override suspend fun trialInfo(): TrialInfo = BedolagaMapper.trial(call("GET", "/cabinet/subscription/trial").body)

    override suspend fun activateTrial(trial: TrialInfo) {
        call("POST", "/cabinet/subscription/trial", emptyMap<String, Any?>())
    }

    override suspend fun devices(subscription: Subscription) =
        DeviceMapper.bedolaga(call("GET", "/cabinet/subscription/devices", query = mapOf("subscription_id" to subscription.id)).body)

    override suspend fun deleteDevice(subscription: Subscription, hwid: String) {
        call("DELETE", "/cabinet/subscription/devices/" + URLEncoder.encode(hwid, "UTF-8").replace("+", "%20"), query = mapOf("subscription_id" to subscription.id))
    }

    override suspend fun deviceOffers(subscription: Subscription): List<DeviceOffer> = (1..3).mapNotNull { count ->
        val query = mapOf("devices" to count.toString(), "subscription_id" to subscription.id)
        runCatching { DeviceMapper.bedolagaOffer(count, call("GET", "/cabinet/subscription/devices/price", query = query).body) }.getOrNull()
    }

    override suspend fun buyDevices(subscription: Subscription, offer: DeviceOffer): String {
        val body = mapOf("devices" to offer.count.toLong(), "subscription_id" to subscription.id.toLong())
        return call("POST", "/cabinet/subscription/devices/purchase", body).body.asObj().str("message", "Устройства добавлены")
    }

    override suspend fun rouletteEnabled() = false

    override suspend fun loginKey(key: String) = throw ApiException(0, "Этот бот не поддерживает вход по ключу.")

    override suspend fun legalDocs(): LegalDocs {
        val privacy = runCatching { call("GET", "/cabinet/info/privacy-policy").body }.getOrNull()
        val offer = runCatching { call("GET", "/cabinet/info/public-offer").body }.getOrNull()
        return LegalDocs.bedolaga(privacy, offer)
    }

    override suspend fun tickets() = SupportMapper.bedolagaList(call("GET", "/cabinet/tickets", query = mapOf("per_page" to "50")).body)

    override suspend fun ticket(id: String) = SupportMapper.bedolagaDetail(call("GET", "/cabinet/tickets/$id").body)

    override suspend fun createTicket(title: String, message: String): String {
        if (title.trim().length < 3) throw ApiException(400, "Тема должна быть не короче 3 символов.")
        return try {
            call("POST", "/cabinet/tickets", mapOf("title" to title.trim().take(255), "message" to message.take(4000))).body.asObj().long("id").toString()
        } catch (e: ApiException) {
            throw if (e.status == 400 || e.status == 409 || e.status == 429) ApiException(e.status, supportError(e.message)) else e
        }
    }

    override suspend fun sendTicketMessage(id: String, message: String) {
        call("POST", "/cabinet/tickets/$id/messages", mapOf("message" to message.take(4000)))
    }

    private fun supportError(detail: String?) =
        if (detail?.contains("open ticket", true) == true) "У вас уже есть открытое обращение. Напишите в него." else detail ?: "Не удалось создать обращение."

    private suspend fun call(
        method: String,
        path: String,
        body: Map<String, Any?>? = null,
        query: Map<String, String> = emptyMap(),
        auth: Boolean = true,
    ): ApiResponse {
        val headers = if (method == "GET") emptyMap() else csrfHeaders
        var token = if (auth) session.access ?: refresh(null) else null
        var r = api.send(method, path, body, query, token, headers)
        if (auth && r.status == 401) {
            token = refresh(token)
            r = api.send(method, path, body, query, token, headers)
            if (r.status == 401) {
                session.clear()
                throw ApiException(401, "Сессия завершилась. Войдите снова.")
            }
        }
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        return r
    }

    private suspend fun refresh(staleToken: String?): String = refreshLock.withLock {
        val current = session.access
        if (current != null && current != staleToken) return@withLock current
        val refresh = session.refresh
        if (refresh == null) {
            session.clear()
            throw ApiException(401, "Войдите в аккаунт.")
        }
        val r = api.send("POST", "/cabinet/auth/refresh", mapOf("refresh_token" to refresh), headers = csrfHeaders)
        when {
            r.status == 200 -> saveTokens(r.body.asObj())
            r.status == 401 || r.status == 403 -> {
                session.clear()
                throw ApiException(401, "Сессия завершилась. Войдите снова.")
            }
            else -> throw ApiException(r.status, api.errorMessage(r))
        }
        session.access ?: throw ApiException(401, "Войдите в аккаунт.")
    }

    private fun saveTokens(o: Map<String, Any?>) {
        val access = o.str("access_token")
        if (access.isEmpty()) throw ApiException(0, "Сервер не вернул токен.")
        session.signIn(access, o.strOrNull("refresh_token"))
    }

    private companion object {
        const val POLL_MS = 2500L
    }
}
