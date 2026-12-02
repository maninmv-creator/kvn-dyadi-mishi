package app.vpn.core

/** Настройки из редактора. Неизвестные поля игнорируются, отсутствующие берутся из значений по умолчанию. */
class RemoteConfig(val raw: Map<String, Any?>) {
    val version: Long = raw.long("version")

    private val brand = raw["brand"].asObj()
    private val colors = brand["colors"].asObj()
    private val texts = brand["texts"].asObj()

    val appName = brand.str("appName", "КВН от дяди Миши")
    val logoUrl = brand.str("logoUrl")
    val backgroundUrl = brand.str("backgroundUrl")
    val backgroundDim = brand.int("backgroundDim", 40).coerceIn(0, 90)
    val supportUrl = brand.str("supportUrl")
    val cornerRadius = brand.int("cornerRadius", 18)
    val connectButton = brand.str("connectButton", "circle")
    val cabinetBaseUrl = raw["api"].asObj().str("cabinetBaseUrl").trim().trimEnd('/')
    val registrationEnabled = raw["login"].asObj().bool("registration", true)
    val botType = raw["api"].asObj().str("botType", "bedolaga")
    val subscriptionUserAgent = raw["subscription"].asObj().str("userAgent").trim()
    /** Вход по ключу подписки есть только у STEALTHNET, в редакторе его можно выключить. */
    val keyLogin get() = botType == "stealthnet" && raw["login"].asObj().let { !it.containsKey("subscriptionKey") || it.bool("subscriptionKey") }
    /** Автопроверка соединяется сразу со всеми серверами, это заметный признак. По умолчанию выключена. */
    val pingAuto = raw["ping"].asObj().bool("auto", false)
    /** "get": запрос через сервер, "tcp": только соединение с ним. */
    val pingMethod = raw["ping"].asObj().str("method", "get").takeIf { it == "get" || it == "tcp" } ?: "get"
    val pingUrl = raw["ping"].asObj().str("url").trim().takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: "https://www.gstatic.com/generate_204"
    val telegramLogin = raw["login"].asObj().bool("telegram", true)
    val emailLogin = raw["login"].asObj().bool("email", true)
    val homeBlocks: List<String> = raw["screens"].asObj().strings("homeBlocks")
        .ifEmpty { listOf("status", "connect", "server", "traffic", "expiry", "buy", "support") }

    private val apps = raw["routing"].asObj()["apps"].asObj()
    val appsMode = apps.str("mode", "all")
    val appsPackages: List<String> = apps.strings("packages")

    private val xray = raw["xray"].asObj()
    val tunMtu = xray.int("tunMtu", 1500)
    val dnsServers: List<String> = xray["dns"].asObj().strings("servers")

    private val notifications = raw["notifications"].asObj()
    val notificationsEnabled = notifications.bool("enabled", true)
    val expirySettings = ExpirySettings(
        daysBefore = notifications["daysBefore"].asList().filterIsInstance<Number>().map { it.toInt() }.ifEmpty { listOf(7, 3, 1) },
        notifyExpired = notifications.bool("notifyExpired", true),
    )
    val notificationTitle = notifications.str("title", "Подписка заканчивается")
    val notificationExpiring = notifications.str("expiring", "«{name}»: осталось дней: {days}. Продлите подписку, чтобы VPN не отключился.")
    val notificationExpired = notifications.str("expired", "«{name}»: срок закончился. Продлите подписку, чтобы снова подключиться.")

    val supportTickets = raw["support"].asObj().bool("tickets", true)

    private val about = raw["about"].asObj()
    val aboutDescription = about.str("description")
    val aboutSiteUrl = about.str("siteUrl")
    val aboutContactUrl = about.str("contactUrl")
    val privacyUrl = about.str("privacyUrl")
    val privacyText = about.str("privacyText")
    val offerUrl = about.str("offerUrl")
    val offerText = about.str("offerText")

    fun color(key: String): String = colors.str(key, DEFAULT_COLORS.getValue(key))
    fun text(key: String): String = texts.str(key, DEFAULT_TEXTS[key] ?: key)

    companion object {
        const val OFFICIAL_CABINET_API = "https://unclemisha.ru/api"
        private val DEFAULT_COLORS = mapOf(
            "primary" to "#d6a363", "accent" to "#e0b47c", "onPrimary" to "#160e07", "background" to "#100d0a", "surface" to "#1b140e",
            "text" to "#f4eadc", "muted" to "#baa58b", "success" to "#8ED0A1", "danger" to "#FF897B",
        )
        private val DEFAULT_TEXTS = mapOf(
            "connect" to "Подключить", "disconnect" to "Отключить", "connecting" to "Подключаемся…",
            "connected" to "Защищено", "disconnected" to "Не подключено", "loginTitle" to "Вход в аккаунт",
            "buy" to "Купить или продлить", "support" to "Поддержка",
        )

        fun parse(json: String): RemoteConfig = RemoteConfig(Json.parse(json).asObj())

        fun parseForApp(json: String): RemoteConfig {
            val raw = Json.parse(json).asObj()
            val api = raw["api"].asObj() + mapOf("botType" to "stealthnet", "cabinetBaseUrl" to OFFICIAL_CABINET_API)
            return RemoteConfig(raw + ("api" to api))
        }
    }
}
