package app.vpn.client.data

import app.vpn.core.RemoteConfig
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient

/** Выбирает адаптер по настройке из редактора. При смене бота старый вход сбрасывается. */
class Cabinet(http: OkHttpClient, store: SecureStore, private val config: () -> RemoteConfig) : CabinetBackend {
    private val session = Session(store)
    private val api = ApiTransport(http) { RemoteConfig.OFFICIAL_CABINET_API }
    private val bedolaga = BedolagaBackend(api, session)
    private val stealthnet = StealthnetBackend(api, session)
    private val rw = RwBackend(api, session)
    val profileApi get() = rw
    private fun usesRw() = config().botType == "rw" ||
        (config().botType == "stealthnet" && runCatching { java.net.URI(config().cabinetBaseUrl).host }.getOrNull() == "unclemisha.ru")
    val loggedIn: StateFlow<Boolean> = session.loggedIn

    val subscriptionOnly: Boolean get() = session.subscriptionOnly

    fun logout() = session.clear()

    fun syncBackend() {
        val type = if (usesRw()) "rw" else config().botType
        if (session.botType != type) {
            if (session.botType != null && !subscriptionOnly) session.clear()
            session.botType = type
        }
    }

    private val active: CabinetBackend
        get() {
            syncBackend()
            return if (usesRw()) rw else if (config().botType == "stealthnet") stealthnet else bedolaga
        }

    override suspend fun loginEmail(email: String, password: String) = active.loginEmail(email, password)
    suspend fun requestPasswordReset(email: String) = rw.requestPasswordReset(email)
    suspend fun resetPassword(email: String, code: String, password: String) = rw.resetPassword(email, code, password)
    override suspend fun confirmAction() = active.confirmAction()
    override fun lastRouletteResult() = active.lastRouletteResult()
    override suspend fun confirmEmail(code: String) = active.confirmEmail(code)
    override suspend fun register(email: String, password: String) = active.register(email, password)
    override suspend fun verifyRegistration(link: String) = active.verifyRegistration(link)
    override suspend fun loginKey(key: String) {
        syncBackend()
        rw.loginKey(key)
    }
    override suspend fun news() = active.news()
    override suspend fun newsBody(slug: String) = active.newsBody(slug)
    override suspend fun requestTelegramLogin() = active.requestTelegramLogin()
    override suspend fun awaitTelegramLogin(login: TelegramLogin) = active.awaitTelegramLogin(login)
    override suspend fun subscriptions() = if (subscriptionOnly) rw.subscriptions() else active.subscriptions()
    override suspend fun connectionUrl(subscription: app.vpn.core.Subscription) = active.connectionUrl(subscription)
    override suspend fun accountProfile() = active.accountProfile()
    override suspend fun extraOptions() = active.extraOptions()
    override suspend fun buyExtraOption(subscription: app.vpn.core.Subscription, option: app.vpn.core.ExtraOption) = active.buyExtraOption(subscription, option)
    override suspend fun requestLinkEmail(email: String) = active.requestLinkEmail(email)
    override suspend fun updatePassword(current: String, fresh: String) = active.updatePassword(current, fresh)
    override suspend fun telegramLinked() = active.telegramLinked()
    override suspend fun requestTelegramLink() = active.requestTelegramLink()
    override suspend fun balance() = active.balance()
    override suspend fun purchaseOptions() = active.purchaseOptions()
    override suspend fun purchaseTariff(tariff: app.vpn.core.Tariff, period: app.vpn.core.TariffPeriod, subscription: app.vpn.core.Subscription?) =
        active.purchaseTariff(tariff, period, subscription)
    override suspend fun paymentMethods() = active.paymentMethods()
    override suspend fun createTopUp(amount: Long, method: app.vpn.core.PaymentMethod) = active.createTopUp(amount, method)
    override suspend fun activatePromo(code: String) = active.activatePromo(code)
    override suspend fun trialInfo() = active.trialInfo()
    override suspend fun activateTrial(trial: app.vpn.core.TrialInfo) = active.activateTrial(trial)
    override suspend fun devices(subscription: app.vpn.core.Subscription) = active.devices(subscription)
    override suspend fun deleteDevice(subscription: app.vpn.core.Subscription, hwid: String) = active.deleteDevice(subscription, hwid)
    override suspend fun deviceOffers(subscription: app.vpn.core.Subscription) = active.deviceOffers(subscription)
    override suspend fun buyDevices(subscription: app.vpn.core.Subscription, offer: app.vpn.core.DeviceOffer) = active.buyDevices(subscription, offer)
    override suspend fun legalDocs() = active.legalDocs()
    override suspend fun referralInfo() = active.referralInfo()
    override suspend fun rouletteInfo() = active.rouletteInfo()
    override suspend fun spinRoulette(subscriptionId: String?) = active.spinRoulette(subscriptionId)
    override suspend fun rouletteEnabled() = active.rouletteEnabled()

    /** Рабочий токен для кабинета панели. У других ботов такой страницы нет. */
    suspend fun webSessionToken(): String? = if (usesRw()) null else if (config().botType == "stealthnet") stealthnet.freshToken() else null
    override suspend fun tickets() = active.tickets()
    override suspend fun ticket(id: String) = active.ticket(id)
    override suspend fun createTicket(title: String, message: String) = active.createTicket(title, message)
    override suspend fun sendTicketMessage(id: String, message: String) = active.sendTicketMessage(id, message)
}
