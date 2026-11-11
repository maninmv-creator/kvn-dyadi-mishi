package app.vpn.client.data

import app.vpn.core.Balance
import app.vpn.core.LegalDocs
import app.vpn.core.NewsItem
import app.vpn.core.NewsMapper
import app.vpn.core.DeviceMapper
import app.vpn.core.DeviceOffer
import app.vpn.core.PaymentMethod
import app.vpn.core.PurchaseOptions
import app.vpn.core.StealthnetMapper
import app.vpn.core.SubscriptionKey
import app.vpn.core.Subscription
import app.vpn.core.SupportMapper
import app.vpn.core.Tariff
import app.vpn.core.TariffPeriod
import app.vpn.core.TrialInfo
import app.vpn.core.asObj
import app.vpn.core.bool
import app.vpn.core.int
import app.vpn.core.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Клиентский API панели STEALTHNET (адрес вида https://домен/api).
 * Токен живёт 7 дней и обновить его нельзя, поэтому вход продлевается по ссылке подписки.
 */
class StealthnetBackend(private val api: ApiTransport, private val session: Session) : CabinetBackend {
    private val reloginLock = Mutex()

    override suspend fun loginEmail(email: String, password: String) {
        val r = api.send("POST", "/client/auth/login", mapOf("email" to email, "password" to password))
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        saveAuth(r.body.asObj())
    }

    /** Ключ работает и как способ продлевать вход, поэтому сохраняется вместе с токеном. */
    override suspend fun loginKey(key: String) {
        val url = SubscriptionKey.normalize(key) ?: throw ApiException(0, "Это не похоже на ключ подписки.")
        val r = api.send("POST", "/client/auth/by-subscription", mapOf("subscriptionUrl" to url))
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        saveAuth(r.body.asObj())
        session.subscriptionUrl = url
    }

    override suspend fun register(email: String, password: String): Boolean {
        val config = publicConfig().asObj()
        val body = mapOf(
            "email" to email.trim().lowercase(java.util.Locale.ROOT),
            "preferredLang" to config.str("defaultLanguage", "ru"),
            "preferredCurrency" to config.str("defaultCurrency", "rub"),
        )
        val r = api.send("POST", "/client/auth/register-app", body)
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        val o = r.body.asObj()
        if (o.bool("requiresVerification")) return false
        saveAuth(o)
        return true
    }

    override suspend fun verifyRegistration(link: String) {
        val token = api.registrationToken(link)
            ?: throw ApiException(0, "Вставьте ссылку подтверждения регистрации из письма STEALTHNET.")
        val result = api.send("POST", "/client/auth/verify-email", mapOf("token" to token))
        val auth = result.body.asObj()
        if (result.status !in 200..299 || auth.bool("alreadyVerified")) {
            throw ApiException(result.status, api.errorMessage(result))
        }
        saveAuth(auth)
    }

    /** В старых версиях панели новостей нет: тогда вкладку наполняют записи из редактора. */
    override suspend fun news(): List<NewsItem> {
        val r = api.send("GET", "/public/news", query = mapOf("limit" to "50"))
        return if (r.status in 200..299) NewsMapper.stealthnetList(r.body) else emptyList()
    }

    override suspend fun newsBody(slug: String): String {
        val r = api.send("GET", "/public/news/$slug")
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        return NewsMapper.stealthnetBody(r.body)
    }

    override suspend fun requestTelegramLogin(): TelegramLogin {
        val bot = publicConfig().asObj().str("telegramBotUsername")
        if (bot.isEmpty()) throw ApiException(0, "В панели не указан бот Telegram.")
        val r = api.send("POST", "/client/auth/telegram-login-token", emptyMap())
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        val token = r.body.asObj().str("token")
        return TelegramLogin(token, "https://t.me/$bot?start=auth_$token", 300)
    }

    override suspend fun awaitTelegramLogin(login: TelegramLogin) {
        val deadline = System.currentTimeMillis() + login.expiresInSeconds * 1000L
        while (System.currentTimeMillis() < deadline) {
            val r = api.send("GET", "/client/auth/telegram-login-check", query = mapOf("token" to login.token))
            if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
            val o = r.body.asObj()
            if (o.bool("confirmed")) {
                saveAuth(o)
                return
            }
            delay(POLL_MS)
        }
        throw ApiException(410, "Время ожидания истекло. Попробуйте ещё раз.")
    }

    override suspend fun subscriptions(): List<Subscription> {
        val list = StealthnetMapper.subscriptions(call("GET", "/client/subscription/all").body)
        list.mapNotNull { it.subscriptionUrl }.firstOrNull { it.startsWith("https://") }?.let { session.subscriptionUrl = it }
        return list
    }

    override suspend fun connectionUrl(subscription: Subscription): String? = subscription.subscriptionUrl

    override suspend fun accountProfile() = StealthnetMapper.profile(me())
    override suspend fun extraOptions() = StealthnetMapper.extraOptions(publicConfig())
    override suspend fun buyExtraOption(subscription: Subscription, option: app.vpn.core.ExtraOption): String {
        val body = linkedMapOf<String, Any?>("extraOption" to mapOf("kind" to option.kind, "productId" to option.id))
        if (subscription.isSecondary) body["targetSubscriptionId"] = subscription.id
        return call("POST", "/client/payments/balance/option", body).body.asObj().str("message", "Опция подключена")
    }
    override suspend fun requestLinkEmail(email: String): String = call("POST", "/client/link-email-request", mapOf("email" to email.trim())).body.asObj().str("message", "Письмо для подтверждения отправлено.")
    override suspend fun updatePassword(current: String, fresh: String): String {
        val hasPassword = me().asObj()["hasPassword"] as? Boolean ?: throw ApiException(0, "Обновите профиль и повторите попытку.")
        val body = linkedMapOf("newPassword" to fresh)
        if (hasPassword) body["currentPassword"] = current
        return call("POST", if (hasPassword) "/client/change-password" else "/client/set-password", body).body.asObj().str("message", "Пароль сохранён.")
    }

    override suspend fun telegramLinked(): Boolean? = StealthnetMapper.telegramLinked(me())

    override suspend fun requestTelegramLink(): String {
        val o = call("POST", "/client/link-telegram-request", emptyMap()).body.asObj()
        val username = o.str("botUsername").ifBlank { publicConfig().asObj().str("telegramBotUsername") }.removePrefix("@")
        val code = o.str("code")
        if (!Regex("[A-Za-z0-9_]{5,32}").matches(username) || code.isBlank()) throw ApiException(0, "Не удалось получить ссылку привязки Telegram.")
        return "https://t.me/$username?start=link_" + java.net.URLEncoder.encode(code, "UTF-8")
    }

    override suspend fun balance(): Balance = StealthnetMapper.balance(me())

    override suspend fun purchaseOptions(): PurchaseOptions {
        val r = api.send("GET", "/public/tariffs")
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        return StealthnetMapper.tariffs(r.body)
    }

    override suspend fun purchaseTariff(tariff: Tariff, period: TariffPeriod, subscription: Subscription?): String {
        val body = linkedMapOf<String, Any?>("tariffId" to tariff.id)
        period.optionId?.let { body["tariffPriceOptionId"] = it }
        // Для основной подписки продление определяет сервер, дополнительную нужно указать явно.
        subscription?.takeIf { it.isSecondary && it.tariffId == tariff.id }?.let { body["extendsSecondarySubId"] = it.id }
        return call("POST", "/client/payments/balance", body).body.asObj().str("message", "Готово")
    }

    override suspend fun paymentMethods(): List<PaymentMethod> =
        StealthnetMapper.paymentMethods(publicConfig(), me().asObj().str("preferredCurrency", "rub"))

    override suspend fun createTopUp(amount: Long, method: PaymentMethod): String {
        val currency = me().asObj().str("preferredCurrency", "rub")
        val r = if (method.id == "yookassa") {
            call("POST", "/client/yookassa/create-payment", mapOf("amount" to amount, "currency" to "RUB"))
        } else {
            val id = method.id.removePrefix("platega:").toLong()
            call("POST", "/client/payments/platega", mapOf("amount" to amount, "currency" to currency, "paymentMethod" to id))
        }
        val o = r.body.asObj()
        val url = o.str("paymentUrl").ifEmpty { o.str("confirmationUrl") }
        if (url.isEmpty()) throw ApiException(0, "Этот способ оплаты недоступен в приложении.")
        return url
    }

    override suspend fun activatePromo(code: String): String =
        call("POST", "/client/promo-code/activate", mapOf("code" to code)).body.asObj().str("message", "Промокод применён")

    override suspend fun trialInfo(): TrialInfo {
        val offer = call("GET", "/client/app-trial").body.asObj()
        if (offer.bool("appRegistration")) {
            if (!offer.bool("available")) return TrialInfo(false, 0, false)
            val id = offer.str("id")
            val days = offer.int("durationDays")
            val traffic = offer.int("trafficLimitGb")
            return if (id.isNotBlank() && days > 0 && traffic > 0) TrialInfo(true, days, false, id, traffic)
                else TrialInfo(false, 0, false)
        }
        return StealthnetMapper.trial(call("GET", "/client/trials/available").body, publicConfig(), me())
    }

    override suspend fun activateTrial(trial: TrialInfo) {
        if (trial.id != null) {
            call("POST", "/client/trials/${trial.id}/activate", mapOf("expectedPrice" to 0L))
        } else {
            call("POST", "/client/trial", emptyMap<String, Any?>())
        }
    }

    private suspend fun subscriptionDevices(subscription: Subscription) =
        DeviceMapper.stealthnet(call("GET", "/client/devices/by-subscription/${subscription.id}").body)

    suspend fun resetSubscriptionDevices(subscription: Subscription) {
        for (device in subscriptionDevices(subscription).distinctBy { it.hwid }) {
            try {
                deleteDevice(subscription, device.hwid)
            } catch (e: ApiException) {
                // Another client can remove the same registration after we list it.
                if (e.status != 404 || subscriptionDevices(subscription).any { it.hwid == device.hwid }) throw e
            }
        }
    }

    /** В более старых версиях панели нет списка по подписке, там работает общий список клиента. */
    override suspend fun devices(subscription: Subscription) = try {
        subscriptionDevices(subscription)
    } catch (e: ApiException) {
        if (e.status != 404) throw e
        DeviceMapper.stealthnet(call("GET", "/client/devices").body)
    }

    override suspend fun deleteDevice(subscription: Subscription, hwid: String) {
        call("POST", "/client/devices/delete", mapOf("hwid" to hwid, "subscriptionId" to subscription.id, "subscriptionType" to if (subscription.isSecondary) "secondary" else "root"))
    }

    override suspend fun deviceOffers(subscription: Subscription) = DeviceMapper.stealthnetOffers(publicConfig())

    override suspend fun buyDevices(subscription: Subscription, offer: DeviceOffer): String {
        val body = linkedMapOf<String, Any?>("extraOption" to mapOf("kind" to "devices", "productId" to offer.id))
        // Для основной подписки сервер сам применяет покупку к ней, дополнительную нужно указать.
        if (subscription.isSecondary) body["targetSubscriptionId"] = subscription.id
        return call("POST", "/client/payments/balance/option", body).body.asObj().str("message", "Устройства добавлены")
    }

    override suspend fun legalDocs() = LegalDocs.stealthnet(publicConfig())

    override suspend fun referralInfo() = app.vpn.core.CommunityMapper.referrals(call("GET", "/client/referral-stats").body, publicConfig())
    override suspend fun rouletteInfo() = app.vpn.core.CommunityMapper.roulette(call("GET", "/client/roulette").body)
    override suspend fun spinRoulette(subscriptionId: String?) = app.vpn.core.CommunityMapper.result(call("POST", "/client/roulette/spin", if (subscriptionId == null) emptyMap() else mapOf("subscriptionId" to subscriptionId)).body)
    override suspend fun rouletteEnabled() = call("GET", "/client/roulette").body.asObj().bool("enabled")

    /** Запрос продлевает вход, если срок токена уже закончился. */
    suspend fun freshToken(): String? {
        me()
        return session.access
    }

    override suspend fun tickets() = SupportMapper.stealthnetList(call("GET", "/client/tickets").body)

    override suspend fun ticket(id: String) = SupportMapper.stealthnetDetail(call("GET", "/client/tickets/$id").body)

    override suspend fun createTicket(title: String, message: String): String =
        call("POST", "/client/tickets", mapOf("subject" to title.trim().take(500), "message" to message.take(10000))).body.asObj().str("id")

    override suspend fun sendTicketMessage(id: String, message: String) {
        call("POST", "/client/tickets/$id/messages", mapOf("content" to message.take(10000)))
    }

    private suspend fun me(): Any? = call("GET", "/client/auth/me").body

    private suspend fun publicConfig(): Any? {
        val r = api.send("GET", "/public/config")
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        return r.body
    }

    private suspend fun call(method: String, path: String, body: Map<String, Any?>? = null): ApiResponse {
        val token = session.access ?: relogin(null)
        var r = api.send(method, path, body, token = token)
        if (r.status == 401) r = api.send(method, path, body, token = relogin(token))
        if (r.status == 401) {
            session.clear()
            throw ApiException(401, "Сессия завершилась. Войдите снова.")
        }
        if (r.status !in 200..299) throw ApiException(r.status, api.errorMessage(r))
        return r
    }

    private suspend fun relogin(staleToken: String?): String = reloginLock.withLock {
        val current = session.access
        if (current != null && current != staleToken) return@withLock current
        val url = session.subscriptionUrl
        if (url == null) {
            session.clear()
            throw ApiException(401, "Войдите в аккаунт.")
        }
        val r = api.send("POST", "/client/auth/by-subscription", mapOf("subscriptionUrl" to url))
        when {
            r.status in 200..299 -> saveAuth(r.body.asObj())
            r.status in 400..499 && r.status != 429 -> {
                session.clear()
                throw ApiException(401, "Сессия завершилась. Войдите снова.")
            }
            else -> throw ApiException(r.status, api.errorMessage(r))
        }
        session.access ?: throw ApiException(401, "Войдите в аккаунт.")
    }

    private fun saveAuth(o: Map<String, Any?>) {
        if (o.bool("requires2FA")) throw ApiException(403, "В аккаунте включена двухфакторная защита. Отключите её в кабинете, чтобы войти в приложении.")
        val token = o.str("token")
        if (token.isEmpty()) throw ApiException(0, "Сервер не вернул токен.")
        session.signIn(token, null)
    }

    private companion object {
        const val POLL_MS = 2500L
    }
}
