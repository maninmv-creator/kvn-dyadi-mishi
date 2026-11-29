package app.vpn.client.data

import app.vpn.core.*
import kotlinx.coroutines.delay

/** Direct RW client. Never exchanges a subscription URL for an account session. */
class RwBackend(private val api: ApiTransport, private val session: Session) : CabinetBackend {
    private var signupEmail: String? = null
    private var signupToken: String? = null
    private var totpChallenge: String? = null

    private suspend fun request(method: String, path: String, body: Map<String, Any?>? = null, auth: Boolean = true): ApiResponse {
        val token = if (auth) {
            if (session.subscriptionOnly) throw ApiException(403, "Для управления аккаунтом войдите через почту или Telegram.")
            session.access ?: throw ApiException(401, "Войдите через почту или Telegram.")
        } else null
        val r = api.send(method, path, body, token = token)
        if (auth && r.status == 401) {
            session.clear()
            throw ApiException(401, "Сессия RW завершилась. Войдите снова через почту или Telegram.")
        }
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        return r
    }
    private fun saveAuth(body: Any?) {
        val o = body.asObj()
        if (o.str("status") == "totp_required") {
            totpChallenge = o.str("challenge").takeIf { it.isNotBlank() }
                ?: throw ApiException(0, "RW не вернула запрос двухфакторной защиты.")
            throw AuthCodeRequired()
        }
        val token = o.str("token")
        if (token.isBlank() || o["principal"] !is Map<*, *>) throw ApiException(0, "RW не вернула действительную сессию.")
        session.signIn(token, null)
        totpChallenge = null
    }
    override suspend fun loginEmail(email: String, password: String) {
        saveAuth(request("POST", "/client/auth/email/password", mapOf("email" to email.trim(), "password" to password), false).body)
    }
    override suspend fun register(email: String, password: String): Boolean {
        val o = request("POST", "/client/auth/email/register", mapOf("email" to email.trim(), "password" to password), false).body.asObj()
        if (o.str("signup_token").isNotBlank()) {
            signupEmail = email.trim(); signupToken = o.str("signup_token"); return false
        }
        saveAuth(o); return true
    }
    override suspend fun verifyRegistration(link: String) {
        val code = link.trim()
        if (!Regex("[0-9]{6}").matches(code)) throw ApiException(0, "Введите шестизначный код из письма RW.")
        totpChallenge?.let {
            saveAuth(request("POST", "/client/auth/totp", mapOf("challenge" to it, "code" to code), false).body)
            return
        }
        val email = signupEmail ?: throw ApiException(0, "Сначала начните регистрацию заново.")
        val token = signupToken ?: throw ApiException(0, "Сначала начните регистрацию заново.")
        saveAuth(request("POST", "/client/auth/email/register/confirm", mapOf("email" to email, "signup_token" to token, "code" to code), false).body)
        signupEmail = null; signupToken = null
    }
    override suspend fun loginKey(key: String) {
        val url = SubscriptionKey.normalize(key)?.takeIf { it.startsWith("https://") }
            ?: throw ApiException(0, "Вставьте HTTPS-ссылку подписки.")
        session.signInSubscription(url)
    }
    override suspend fun requestTelegramLogin(): TelegramLogin {
        val o = request("POST", "/client/auth/telegram", emptyMap(), false).body.asObj()
        val token = o.str("poll_token"); val url = o.str("link")
        if (token.isBlank() || !url.startsWith("https://t.me/")) throw ApiException(0, "RW не вернула ссылку входа Telegram.")
        val seconds = ((parseIsoEpochSeconds(o.str("expires_at")) ?: 0) - System.currentTimeMillis() / 1000).coerceIn(1, 600).toInt()
        return TelegramLogin(token, url, seconds)
    }
    override suspend fun awaitTelegramLogin(login: TelegramLogin) {
        val deadline = System.currentTimeMillis() + login.expiresInSeconds * 1000L
        while (System.currentTimeMillis() < deadline) {
            val o = request("POST", "/client/auth/telegram/status", mapOf("poll_token" to login.token), false).body.asObj()
            when (o.str("status")) {
                "confirmed" -> { saveAuth(o["login"]); return }
                "totp_required" -> saveAuth(o)
                "rejected" -> throw ApiException(403, "Вход отклонён в Telegram.")
                "expired" -> break
                "pending" -> Unit
                else -> throw ApiException(0, "Неизвестный ответ входа RW.")
            }
            delay(2500)
        }
        throw ApiException(410, "Время ожидания истекло. Попробуйте снова.")
    }
    override suspend fun subscriptions(): List<Subscription> {
        if (session.subscriptionOnly) return listOf(Subscription("imported", "active", null, "Подписка по ссылке", 0.0, 0.0, 0, null, session.subscriptionUrl, false))
        return RwMapper.subscriptions(request("GET", "/client/subscriptions").body)
    }
    override suspend fun connectionUrl(subscription: Subscription) = subscription.subscriptionUrl
    private suspend fun me() = request("GET", "/client/me").body
    override suspend fun accountProfile(): AccountProfile? = if (session.subscriptionOnly) null else RwMapper.profile(me(), telegramLinked())
    override suspend fun balance() = if (session.subscriptionOnly) Balance("—", "₽") else RwMapper.balance(me())
    override suspend fun purchaseOptions() = RwMapper.tariffs(request("GET", if (session.access != null) "/client/catalog" else "/public/catalog", auth = session.access != null).body)
    override suspend fun purchaseTariff(tariff: Tariff, period: TariffPeriod, subscription: Subscription?): String {
        val cart = linkedMapOf<String, Any?>("tariff_id" to tariff.id.toLong(), "period_id" to (period.optionId?.toLongOrNull() ?: throw ApiException(0, "Обновите список тарифов.")))
        subscription?.takeIf { it.id != "imported" }?.let { cart["subscription_id"] = it.id.toLong() }
        // RW computes and checks the price and available methods; the app never supplies its own price.
        val quote = request("POST", "/client/quote", cart).body.asObj()
        val balance = quote["methods"].asList().map { it.asObj() }.firstOrNull { it.str("provider") == "balance" && it["unavailable"] == null }
            ?: throw ApiException(0, "Оплата с баланса недоступна. Пополните баланс или оплатите в личном кабинете.")
        val result = request("POST", "/client/checkout", mapOf("cart" to cart, "provider" to balance.str("provider"))).body.asObj()
        if (result.str("type") != "completed") throw ApiException(0, "RW ожидает подтверждение оплаты. Проверьте заказ в личном кабинете.")
        return "Подписка оформлена"
    }
    override suspend fun paymentMethods(): List<PaymentMethod> {
        val o = request("GET", "/client/topup").body.asObj()
        return o["methods"].asList().map { raw -> raw.asObj().let {
            PaymentMethod(it.str("provider") + ":" + it.str("method"), it.str("title"), o["min"].asObj().long("minor"), o["max"].asObj().long("minor"))
        } }
    }
    override suspend fun createTopUp(amount: Long, method: PaymentMethod): String {
        val parts = method.id.split(":", limit = 2)
        val body = linkedMapOf<String, Any?>("amount" to amount.toString(), "provider" to parts[0])
        parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { body["method"] = it }
        val o = request("POST", "/client/topup", body).body.asObj()
        return o.str("pay_url").takeIf { it.startsWith("https://") } ?: throw ApiException(0, "RW не вернула ссылку оплаты.")
    }
    override suspend fun devices(subscription: Subscription) = RwMapper.devices(request("GET", "/client/subscriptions/${subscription.id}/devices").body)
    override suspend fun deleteDevice(subscription: Subscription, hwid: String) {
        val segment = java.net.URLEncoder.encode(hwid, "UTF-8").replace("+", "%20")
        request("DELETE", "/client/subscriptions/${subscription.id}/devices/$segment")
    }
    override suspend fun updatePassword(current: String, fresh: String): String {
        request("POST", "/client/security/password", mapOf("current" to current.takeIf { it.isNotBlank() }, "password" to fresh))
        return "Пароль сохранён"
    }
    override suspend fun telegramLinked(): Boolean? {
        if (session.subscriptionOnly) return null
        val o = request("GET", "/client/security/logins").body.asObj()
        return o["methods"].asList().any { it.asObj().str("kind") == "telegram" }
    }
    override suspend fun requestTelegramLink(): String? = request("POST", "/client/security/logins/telegram", emptyMap()).body.asObj().strOrNull("link")
    override suspend fun extraOptions() = ExtraOptionCatalog(false, emptyList())
    override suspend fun referralInfo(): ReferralInfo? {
        val o = request("GET", "/client/m/referral/me").body.asObj()
        val code = o.str("code").takeIf { Regex("[A-Z0-9]{4,16}").matches(it) }
            ?: throw ApiException(0, "RW не вернула реферальную ссылку.")
        val levels = o["levels"].asList().mapIndexedNotNull { index, raw ->
            (raw as? Number)?.toInt()?.takeIf { it > 0 }?.let { "${index + 1}-й уровень: $it%" }
        }.joinToString("; ")
        return ReferralInfo(api.referralSiteUrl(code), o.strOrNull("bot_link")?.takeIf { it.startsWith("https://t.me/") },
            "Приглашайте друзей по своей ссылке или QR-коду на сайт либо в Telegram-бота. " +
                "Друг должен зарегистрироваться по вашей ссылке. " + if (levels.isBlank()) "Условия начислений определяются реферальной программой." else "Вознаграждение с оплат: $levels.",
            o.int("invited"), -1, RwMapper.money(o["earned"]), 0)
    }
    override suspend fun deviceOffers(subscription: Subscription) = emptyList<DeviceOffer>()
    override suspend fun buyDevices(subscription: Subscription, offer: DeviceOffer): String = unavailable()
    override suspend fun activatePromo(code: String): String = unavailable()
    override suspend fun trialInfo() = TrialInfo(false, 0, false)
    override suspend fun activateTrial(trial: TrialInfo) { unavailable() }
    override suspend fun rouletteEnabled() = false
    override suspend fun news() = emptyList<NewsItem>()
    override suspend fun newsBody(slug: String): String = unavailable()
    override suspend fun tickets() = emptyList<SupportTicket>()
    override suspend fun ticket(id: String): SupportTicketDetail = unavailable()
    override suspend fun createTicket(title: String, message: String): String = unavailable()
    override suspend fun sendTicketMessage(id: String, message: String) { unavailable() }
    override suspend fun legalDocs() = LegalDocs.stealthnet(emptyMap<String, Any?>())
    private fun unavailable(): Nothing = throw ApiException(0, "Эта функция RW пока доступна в личном кабинете.")
}
