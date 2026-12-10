package app.vpn.client.data

import app.vpn.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class SocialProvider(val wire: String, val title: String) {
    GOOGLE("google", "Google"), YANDEX("yandex", "Яндекс");
}

data class SocialLoginMethod(val provider: SocialProvider, val account: String?, val canLink: Boolean)

/** Direct RW client. Never exchanges a subscription URL for an account session. */
class RwBackend(private val api: ApiTransport, private val session: Session) : CabinetBackend {
    private var signupEmail: String? = null
    private var signupToken: String? = null
    private var totpChallenge: String? = null
    private var pendingAction: (suspend () -> String)? = null
    private var pendingToken: String? = null
    private var pendingEmail: String? = null
    private var promoCode: String? = null
    private var spinRequestId: String? = null
    private var lastSpinResult: RouletteResult? = null
    override fun lastRouletteResult() = lastSpinResult

    private fun confirmation(text: String, action: suspend () -> String): Nothing {
        pendingToken = session.access
        pendingAction = action
        throw UserConfirmationRequired(text)
    }
    override suspend fun confirmAction(): String {
        if (pendingToken == null || pendingToken != session.access || session.subscriptionOnly) {
            pendingAction = null
            throw ApiException(403, "Подтверждение устарело. Повторите действие.")
        }
        val action = pendingAction ?: throw ApiException(0, "Повторите действие.")
        val message = action()
        pendingAction = null
        return message
    }
    private suspend fun human(prompt: Map<String, Any?>, action: suspend (Map<String, Any?>) -> String): Nothing {
        val token = prompt.str("token")
        val check = prompt["check"].asObj()
        val kind = check.str("kind", "button")
        if (token.isBlank()) throw ApiException(0, "RW не вернула подтверждение.")
        if (kind !in setOf("button", "work")) throw ApiException(0, "RW запросила CAPTCHA. Выполните это действие в личном кабинете.")
        val shown = System.currentTimeMillis()
        confirmation(prompt.str("text", "Подтвердите действие")) {
            val answer = linkedMapOf<String, Any?>("confirm" to token)
            if (kind == "work") answer["proof"] = withContext(Dispatchers.Default) {
                val bits = check.int("bits")
                if (bits !in 0..24) throw ApiException(0, "Для этой проверки откройте личный кабинет.")
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                val deadline = System.currentTimeMillis() + 30_000
                var nonce = 0L
                while (true) {
                    if (nonce % 4096L == 0L) {
                        currentCoroutineContext().ensureActive()
                        if (System.currentTimeMillis() > deadline) throw ApiException(0, "Проверка заняла слишком много времени. Повторите в кабинете.")
                    }
                    val hash = digest.digest((token + ":" + nonce).toByteArray(Charsets.UTF_8))
                    var left = bits
                    val valid = hash.all { byte ->
                        val take = left.coerceIn(0, 8)
                        left -= take
                        take == 0 || ((byte.toInt() and 255) ushr (8 - take)) == 0
                    }
                    if (valid) break
                    nonce++
                }
                nonce.toString()
            }
            delay((2100 - (System.currentTimeMillis() - shown)).coerceAtLeast(0))
            action(answer)
        }
    }


    private suspend fun request(method: String, path: String, body: Map<String, Any?>? = null, auth: Boolean = true, query: Map<String, String> = emptyMap()): ApiResponse {
        val token = if (auth) {
            if (session.subscriptionOnly) throw ApiException(403, "Для управления аккаунтом войдите через почту или Telegram.")
            session.access ?: throw ApiException(401, "Войдите через почту или Telegram.")
        } else null
        val r = api.send(method, path, body, query = query, token = token)
        if (auth && session.access != token) throw ApiException(409, "Аккаунт изменился. Обновите данные.")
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
        pendingAction = null; pendingEmail = null; promoCode = null; spinRequestId = null; lastSpinResult = null
        session.signIn(token, null)
        totpChallenge = null
    }
    override suspend fun loginEmail(email: String, password: String) {
        saveAuth(request("POST", "/client/auth/email/password", mapOf("email" to email.trim(), "password" to password), false).body)
    }

    suspend fun socialProviders(): List<SocialProvider> {
        val ready = api.send("GET", "/client/auth/oauth/native")
        if (ready.status != 200 || !ready.body.asObj().bool("ready")) return emptyList()
        val oauth = miniProfileSite()["oauth"].asObj()
        return SocialProvider.entries.filter { oauth.bool(it.wire) }
    }

    suspend fun socialMethods(): List<SocialLoginMethod> {
        val providers = socialProviders()
        if (providers.isEmpty()) return emptyList()
        val logins = request("GET", "/client/security/logins").body.asObj()
        val accounts = logins["methods"].asList().map { it.asObj() }.associate { it.str("kind") to it.str("account") }
        val canLink = logins["can_link"].asList()
        return providers.map { SocialLoginMethod(it, accounts[it.wire], it.wire in canLink) }
    }

    suspend fun authorizeSocial(
        provider: SocialProvider,
        link: Boolean,
        showCode: (String) -> Unit = {},
        openLink: (String) -> Unit,
    ) {
        val originalAccess = session.access
        val originalSubscription = session.subscriptionUrl
        val action = if (link) "link" else "start"
        val start = request("POST", "/client/auth/oauth/native/$action/${provider.wire}", auth = link).body.asObj()
        val url = api.socialBrowserUrl(start.str("path"))
            ?: throw ApiException(0, "RW не вернула корректную ссылку входа.")
        val poll = start.str("poll_token")
        if (!Regex("[0-9a-f]{64}").matches(poll)) throw ApiException(0, "RW не вернула код ожидания входа.")
        val code = start.str("verification_code")
        if (!Regex("[0-9]{8}").matches(code)) throw ApiException(0, "RW не вернула код для браузера.")
        val expiresAt = parseIsoEpochSeconds(start.str("expires_at"))
            ?: throw ApiException(0, "RW не вернула срок входа.")
        val deadline = minOf(expiresAt * 1000, System.currentTimeMillis() + 600_000)
        try {
            showCode(code)
            openLink(url)
            while (System.currentTimeMillis() < deadline) {
                currentCoroutineContext().ensureActive()
                if (session.access != originalAccess || session.subscriptionUrl != originalSubscription)
                    throw ApiException(409, "Аккаунт изменился. Начните заново.")
                val result = request("POST", "/client/auth/oauth/native/poll", mapOf("poll_token" to poll), auth = false).body.asObj()
                currentCoroutineContext().ensureActive()
                if (session.access != originalAccess || session.subscriptionUrl != originalSubscription)
                    throw ApiException(409, "Аккаунт изменился. Начните заново.")
                when (result.str("status")) {
                    "pending" -> delay(2500)
                    "linked" -> if (link && result.str("provider") == provider.wire) return else break
                    "confirmed" -> if (!link) { saveAuth(result["login"]); return } else break
                    "totp_required" -> if (!link) saveAuth(result) else break
                    else -> break
                }
            }
            if (System.currentTimeMillis() >= deadline) throw ApiException(410, "Время ожидания истекло. Попробуйте снова.")
            throw ApiException(0, "RW вернула неизвестный результат входа.")
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                runCatching { request("POST", "/client/auth/oauth/native/cancel", mapOf("poll_token" to poll), auth = false) }
            }
            throw e
        }
    }
    suspend fun requestPasswordReset(email: String) {
        request("POST", "/client/auth/email/reset", mapOf("email" to email.trim()), auth = false)
    }

    suspend fun resetPassword(email: String, code: String, password: String) {
        if (!Regex("[0-9]{6}").matches(code)) throw ApiException(0, "Введите шестизначный код из письма.")
        val body = mapOf("email" to email.trim(), "code" to code, "password" to password)
        saveAuth(request("POST", "/client/auth/email/reset/confirm", body, auth = false).body)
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
        pendingAction = null; pendingEmail = null; promoCode = null; spinRequestId = null; lastSpinResult = null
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
    override suspend fun connectionUrl(subscription: Subscription): String? {
        if (session.subscriptionOnly) return session.subscriptionUrl
        val id = subscription.id.toLongOrNull()?.takeIf { it > 0 } ?: return null
        // The list endpoint returns a cached summary. Only the detail endpoint supplies the live URL.
        return request("GET", "/client/subscriptions/$id").body.asObj()
            .strOrNull("subscription_url")?.trim()?.takeIf { it.isNotEmpty() }
    }
    private suspend fun me() = request("GET", "/client/me").body
    override suspend fun accountProfile(): AccountProfile? {
        if (session.subscriptionOnly) return null
        val token = session.access
        val body = me()
        val telegram = telegramMethod()
        val account = telegram.strOrNull("account")?.removePrefix("@")?.takeIf { it.matches(Regex("[A-Za-z][A-Za-z0-9_]{3,31}")) }
        val profile = RwMapper.profile(body, telegram.isNotEmpty(), account)
        if (token != session.access) throw ApiException(409, "Аккаунт изменился. Обновите профиль.")
        return profile
    }
    override suspend fun balance() = if (session.subscriptionOnly) Balance("—", "₽") else RwMapper.balance(me())
    override suspend fun purchaseOptions() = RwMapper.tariffs(request("GET", if (session.access != null) "/client/catalog" else "/public/catalog", auth = session.access != null).body)
    override suspend fun purchaseTariff(tariff: Tariff, period: TariffPeriod, subscription: Subscription?): String {
        val cart = linkedMapOf<String, Any?>("tariff_id" to tariff.id.toLong(), "period_id" to (period.optionId?.toLongOrNull() ?: throw ApiException(0, "Обновите список тарифов.")))
        subscription?.takeIf { it.id != "imported" }?.let { cart["subscription_id"] = it.id.toLong() }
        promoCode?.let { cart["promo_code"] = it }
        return preparePurchase("/client/quote", "/client/checkout", "cart", cart, tariff.name)
    }
    private suspend fun preparePurchase(quotePath: String, checkoutPath: String, key: String, item: Map<String, Any?>, title: String): String {
        val quoted = request("POST", quotePath, item).body.asObj()
        val balance = quoted["methods"].asList().map { it.asObj() }.firstOrNull { it.str("provider") == "balance" && it["unavailable"] == null }
            ?: throw ApiException(0, "Оплата с баланса недоступна. Пополните баланс или выберите оплату в личном кабинете.")
        val total = quoted["quote"].asObj()["total"].asObj()
        if (total["minor"] !is Number) throw ApiException(0, "RW не вернула стоимость. Обновите данные.")
        val transition = if (quoted.str("kind") == "change") "\nТекущая подписка будет заменена новой. Оставшиеся дни не переносятся, ссылка остаётся прежней." else ""
        confirmation("$title\nК оплате с баланса: ${RwMapper.money(total)}.$transition") {
            val latest = request("POST", quotePath, item).body.asObj()
            if (latest["quote"].asObj()["total"].asObj() != total || latest.str("kind") != quoted.str("kind")) {
                preparePurchase(quotePath, checkoutPath, key, item, title)
            } else {
                val result = request("POST", checkoutPath, mapOf(key to item, "provider" to balance.str("provider"))).body.asObj()
                if (result.str("type") != "completed") throw ApiException(0, "RW ожидает подтверждение оплаты. Проверьте заказ в личном кабинете.")
                promoCode = null
                "Покупка оформлена"
            }
        }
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
    private suspend fun telegramMethod() = request("GET", "/client/security/logins").body.asObj()["methods"]
        .asList().map { it.asObj() }.firstOrNull { it.str("kind") == "telegram" }.orEmpty()
    override suspend fun telegramLinked(): Boolean? = if (session.subscriptionOnly) null else telegramMethod().isNotEmpty()
    override suspend fun requestTelegramLink(): String? = request("POST", "/client/security/logins/telegram", emptyMap()).body.asObj().strOrNull("link")
    override suspend fun extraOptions(): ExtraOptionCatalog {
        if (session.subscriptionOnly) return ExtraOptionCatalog(false, emptyList())
        val options = mutableListOf<ExtraOption>()
        for (sub in subscriptions().filter { it.isUsable }) {
            val r = try { request("GET", "/client/m/options/offer/${sub.id}") } catch (e: ApiException) { if (e.status == 404) continue else throw e }
            val o = r.body.asObj()
            val devices = o["devices"].asObj()["offer"].asObj()
            if (devices.int("can_add") > 0) {
                val price = devices["per_device"].asObj()
                options += ExtraOption("rw:${sub.id}:devices:1", "devices", "Ещё одно устройство", "Дополнительное устройство до окончания подписки.", price.long("minor") / 100.0, price.str("currency", "RUB"), sub.id, true)
            }
            val traffic = o["traffic"].asObj()["offer"].asObj()
            for (pack in traffic["packs"].asList().map { it.asObj() }) {
                val gb = pack.int("gb"); val price = pack["price"].asObj()
                if (gb > 0) options += ExtraOption("rw:${sub.id}:traffic:$gb", "traffic", "Дополнительный трафик: $gb ГБ", "Пакет трафика для выбранной подписки.", price.long("minor") / 100.0, price.str("currency", "RUB"), sub.id, true)
            }
        }
        return ExtraOptionCatalog(options.isNotEmpty(), options)
    }
    override suspend fun buyExtraOption(subscription: Subscription, option: ExtraOption): String {
        val parts = option.id.split(":")
        if (parts.size != 4 || parts[0] != "rw" || parts[1] != subscription.id || parts[2] !in setOf("devices", "traffic")) throw ApiException(0, "Обновите список опций.")
        val count = parts[3].toIntOrNull()?.takeIf { it > 0 } ?: throw ApiException(0, "Некорректная опция.")
        val payload = mapOf("subscription_id" to subscription.id.toLong(), (if (parts[2] == "devices") "count" else "gb") to count)
        val item = mapOf("module" to "options", "kind" to parts[2], "payload" to payload, "subscription_id" to subscription.id.toLong())
        return preparePurchase("/client/items/quote", "/client/items/checkout", "item", item, option.title)
    }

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
    override suspend fun deviceOffers(subscription: Subscription) = extraOptions().items.filter { it.subscriptionId == subscription.id && it.kind == "devices" }.map { DeviceOffer(it.id, 1, it.basePriceLabel) }
    override suspend fun buyDevices(subscription: Subscription, offer: DeviceOffer): String {
        val option = extraOptions().items.firstOrNull { it.id == offer.id && it.subscriptionId == subscription.id } ?: throw ApiException(0, "Обновите опции устройств.")
        return buyExtraOption(subscription, option)
    }
    override suspend fun activatePromo(code: String): String {
        val checked = request("POST", "/client/m/promo/check", mapOf("code" to code.trim())).body.asObj()
        if (checked.bool("discount")) {
            promoCode = checked.str("code").ifBlank { code.trim() }
            return "Промокод будет применён к следующей покупке подписки в приложении. Проверьте скидку в подтверждении оплаты."
        }
        val sub = subscriptions().firstOrNull { it.isUsable } ?: throw ApiException(0, "Для этого промокода выберите действующую подписку в кабинете.")
        request("POST", "/client/m/promo/activate", mapOf("code" to code.trim(), "subscription_id" to sub.id.toLong()))
        return "Промокод активирован"
    }
    override suspend fun trialInfo(): TrialInfo {
        if (session.subscriptionOnly) return TrialInfo(false, 0, false)
        val o = request("GET", "/client/trial").body.asObj()
        val v = o["variants"].asList().firstOrNull().asObj()
        return TrialInfo(o.bool("available") && v.isNotEmpty(), v.int("days"), false, RwMapper.id(v["id"]).takeIf { it.isNotBlank() },
            (v["traffic"].asObj()["limit_bytes"] as? Number)?.toLong()?.div(1073741824)?.toInt())
    }
    override suspend fun activateTrial(trial: TrialInfo) {
        startTrial(mapOf("variant" to (trial.id?.toIntOrNull() ?: throw ApiException(0, "Обновите пробное предложение."))))
    }
    private suspend fun startTrial(body: Map<String, Any?>): String {
        val o = request("POST", "/client/trial", body).body.asObj()
        if (o["confirm"] is Map<*, *>) human(o["confirm"].asObj()) { startTrial(body + it) }
        if (o["order_id"] == null) throw ApiException(0, "RW не подтвердила выдачу пробной подписки.")
        return "Пробная подписка подключена"
    }
    override suspend fun rouletteEnabled(): Boolean {
        if (session.subscriptionOnly) return false
        return try { request("GET", "/client/m/roulette/state").body.asObj().bool("ready") } catch (e: ApiException) { if (e.status == 404) false else throw e }
    }
    override suspend fun rouletteInfo(): RouletteInfo {
        val token = session.access
        val info = RwMapper.roulette(request("GET", "/client/m/roulette/state").body, subscriptions())
        if (token != session.access) throw ApiException(409, "Аккаунт изменился. Обновите рулетку.")
        return info
    }
    override suspend fun spinRoulette(subscriptionId: String?): RouletteResult = startSpin(subscriptionId, emptyMap())
    private suspend fun startSpin(subscriptionId: String?, answer: Map<String, Any?>): RouletteResult {
        val id = spinRequestId ?: java.util.UUID.randomUUID().toString().also { spinRequestId = it }
        val body = linkedMapOf<String, Any?>("request_id" to id)
        subscriptionId?.let { body["subscription_id"] = it.toLong() }
        body.putAll(answer)
        val o = request("POST", "/client/m/roulette/spin", body).body.asObj()
        if (o["confirm"] is Map<*, *>) human(o["confirm"].asObj()) { startSpin(subscriptionId, it).label }
        val result = RwMapper.rouletteResult(o)
        lastSpinResult = result
        spinRequestId = null
        return result
    }
    override suspend fun news() = emptyList<NewsItem>() // News is delivered by the existing editor relay.
    override suspend fun newsBody(slug: String): String = throw ApiException(404, "Новость недоступна.")
    override suspend fun tickets() = request("GET", "/client/support/tickets").body.asList().map { RwMapper.ticket(it) }
    override suspend fun ticket(id: String) = RwMapper.thread(request("GET", "/client/support/tickets/${id.toLong()}").body)
    override suspend fun createTicket(title: String, message: String): String = RwMapper.id(request("POST", "/client/support/tickets", mapOf("subject" to title.trim().take(200), "body" to message.take(4000))).body.asObj()["ticket_id"])
    override suspend fun sendTicketMessage(id: String, message: String) { request("POST", "/client/support/tickets/${id.toLong()}", mapOf("body" to message.take(4000))) }
    suspend fun miniProfileSite(): Map<String, Any?> = request("GET", "/public/site", auth = false).body.asObj()

    suspend fun miniProfilePhoto(version: String): ByteArray? {
        val token = session.access ?: return null
        val data = api.profilePhoto(version, token)
        return data.takeIf { token == session.access }
    }

    suspend fun paymentHistory(before: String?) = request(
        "GET", "/client/payments", query = mapOf("limit" to "20") + if (before == null) emptyMap() else mapOf("before" to before),
    ).body.asObj()

    suspend fun emailSettings() = request("GET", "/client/security/email").body.asObj()
    suspend fun requestEmailProof() { request("POST", "/client/security/email/proof") }
    suspend fun changeEmail(address: String, proof: String, settings: Map<String, Any?>): String? {
        val body = mutableMapOf<String, Any?>("email" to address.trim())
        when {
            settings.str("proof") == "password" -> body["password"] = proof
            settings.str("proof") == "totp" || settings.bool("confirm_current") -> body["code"] = proof
        }
        val withoutCode = settings.bool("without_code")
        val result = request("POST", if (withoutCode) "/client/security/email/link" else "/client/security/email/start", body).body.asObj()
        return if (withoutCode) null else result.strOrNull("email") ?: address.trim()
    }

    suspend fun confirmProfileEmail(email: String, code: String) {
        request("POST", "/client/security/email/confirm", mapOf("email" to email, "code" to code))
    }

    suspend fun setupProfileTotp() = request("POST", "/client/security/totp/setup").body.asObj()
    suspend fun enableProfileTotp(secret: String, code: String) {
        request("POST", "/client/security/totp/enable", mapOf("secret" to secret, "code" to code))
    }
    suspend fun disableProfileTotp(code: String) {
        request("POST", "/client/security/totp/disable", mapOf("code" to code))
    }
    suspend fun setProfileLocale(locale: String) { request("PUT", "/client/locale", mapOf("locale" to locale)) }

    override suspend fun legalDocs(): LegalDocs {
        val o = miniProfileSite()
        val docs = o["documents"].asList().map { it.asObj() }
        return LegalDocs(supportUrl = o.str("support_url"), privacyUrl = docs.firstOrNull { it.str("title").contains("конфиденциальности", true) }?.str("url").orEmpty(),
            offerUrl = docs.firstOrNull { it.str("title").contains("оферт", true) }?.str("url").orEmpty())
    }
    override suspend fun requestLinkEmail(email: String): String {
        val state = request("GET", "/client/security/email").body.asObj()
        if (state["proof"] != null) throw ApiException(403, "Для смены почты RW требует подтверждение паролем или 2FA. Измените адрес в разделе безопасности личного кабинета.")
        if (state.bool("without_code")) {
            request("POST", "/client/security/email/link", mapOf("email" to email.trim()))
            return "Почта добавлена по настройкам RW."
        }
        if (!state.bool("available")) throw ApiException(403, "Отправка подтверждения почты недоступна по настройкам RW.")
        request("POST", "/client/security/email/start", mapOf("email" to email.trim()))
        pendingEmail = email.trim()
        throw EmailCodeRequired()
    }
    override suspend fun confirmEmail(code: String): String {
        val email = pendingEmail ?: throw ApiException(0, "Сначала запросите письмо подтверждения.")
        if (!Regex("[0-9]{6}").matches(code.trim())) throw ApiException(0, "Введите шестизначный код из письма.")
        request("POST", "/client/security/email/confirm", mapOf("email" to email, "code" to code.trim()))
        pendingEmail = null
        return "Почта подтверждена"
    }
}
