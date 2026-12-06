package app.vpn.core

import java.util.Locale

/** RW 0.1.x contracts. Monetary values are minor units, not rubles. */
object RwMapper {
    private const val GB = 1073741824.0
    fun id(value: Any?): String = when (value) { is Number -> value.toLong().toString(); is String -> value; else -> "" }
    fun money(value: Any?): String {
        val o = value.asObj()
        return String.format(Locale.forLanguageTag("ru"), "%.2f %s", o.long("minor") / 100.0, StealthnetMapper.symbol(o.str("currency", "RUB")))
    }
    fun balance(body: Any?): Balance = body.asObj().let {
        Balance(money(it["balance"]), StealthnetMapper.symbol(it.str("currency", "RUB")))
    }
    fun profile(body: Any?, linked: Boolean?, telegramAccount: String? = null): AccountProfile {
        val o = body.asObj(); val c = o["client"].asObj()
        return AccountProfile(id(c["id"]), o.strOrNull("email"), telegramAccount, linked,
            o.str("locale", c.str("locale", "ru")), o.str("currency", "RUB"), c.strOrNull("created_at"),
            o["has_password"] as? Boolean, o["two_factor"] as? Boolean ?: (o["two_factor"].asObj()["enabled"] as? Boolean), null,
            rwDetails = RwProfileDetails(
                o.strOrNull("photo"), o.bool("email_change"), o.bool("email_unconfirmed"),
                o["balance_enabled"] != false,
                o["balance_held"]?.takeIf { it.asObj().long("minor") > 0 }?.let(::money),
                c.str("status") == "blocked", o.int("support_unread"),
            ))
    }
    fun subscriptions(body: Any?): List<Subscription> = body.asList().map { raw ->
        val view = raw.asObj(); val s = view["subscription"].asObj(); val m = s["mirror"].asObj()
        val tariff = view["tariff"].asObj()
        val status = view.str("status", m.str("status", "disabled"))
        Subscription(id(s["id"]), if (status == "expiring") "active" else status,
            id(s["tariff_id"]).takeIf { it.isNotBlank() }, tariff.strOrNull("name"),
            m.dbl("traffic_limit_bytes") / GB, m.dbl("traffic_used_bytes") / GB,
            (m["hwid_limit"] as? Number)?.toInt() ?: s.int("device_limit"),
            m.strOrNull("expire_at"), view.strOrNull("subscription_url"), s.str("kind") == "trial",
            periodDays = view["progress"].asObj().int("days_total").takeIf { it > 0 },
            remnawaveId = (s["remna"].asObj()["user_id"] as? Long)?.takeIf { it > 0 }?.toString())
    }
    fun tariffs(body: Any?): PurchaseOptions {
        val items = body.asObj()["tariffs"].asList().map { raw ->
            val offer = raw.asObj(); val t = offer["tariff"].asObj()
            val limit = t["traffic"].asObj()["limit_bytes"] as? Number
            Tariff(id(t["id"]), t.str("name"), t.strOrNull("description"),
                if (limit == null) "Безлимит" else "${limit.toLong() / 1073741824L} ГБ",
                t["devices"].asObj().int("included"), offer["periods"].asList().map { p ->
                    val o = p.asObj(); TariffPeriod(o.int("days"), "${o.int("days")} дней", money(o["price"]), id(o["period_id"]))
                })
        }
        return PurchaseOptions(true, items)
    }
    fun devices(body: Any?) = body.asList().map { raw -> raw.asObj().let {
        DeviceInfo(it.str("hwid"), it.str("title", "Устройство"), it.str("platform"), it.strOrNull("added_at"), it.strOrNull("app"))
    } }
    fun ticket(body: Any?): SupportTicket = body.asObj().let {
        SupportTicket(id(it["id"]), it.strOrNull("subject")?.takeIf(String::isNotBlank) ?: "Обращение №${id(it["id"])}", it.str("status"), it.strOrNull("updated_at"))
    }
    fun thread(body: Any?): SupportTicketDetail {
        val o = body.asObj(); val ticket = ticket(o["ticket"])
        return SupportTicketDetail(ticket, o["messages"].asList().mapIndexed { index, raw -> raw.asObj().let {
            SupportMessage(index.toString(), it.str("body"), it.str("author") != "client", it.strOrNull("created_at"), it["attachments"].asList().isNotEmpty())
        } }, !ticket.isClosed)
    }
    fun roulette(body: Any?, subscriptions: List<Subscription>): RouletteInfo {
        val o = body.asObj(); val spins = o["spins"].asObj()
        val next = parseIsoEpochSeconds(spins.strOrNull("free_next_at")) ?: 0
        val longSubscription = rouletteBlocked(subscriptions)
        return RouletteInfo(o.bool("ready"), !longSubscription && spins.long("total") > 0, false, (next - System.currentTimeMillis() / 1000).coerceAtLeast(0),
            o["sectors"].asList().map { it.asObj() }.mapIndexed { index, s -> RouletteSector(id(s["index"]), s.str("title"), listOf("#d6a363", "#26a69a", "#8e6ec4", "#b88755")[index % 4]) },
            subscriptions.filter { it.isUsable }.map { RouletteSubscription(it.id, it.displayName) },
            o["history"].asList().map { it.asObj().let { h -> h.str("title") + (h.strOrNull("code")?.takeIf(String::isNotBlank)?.let { " · Промокод: $it" } ?: "") } }, if (longSubscription) "Извините, вы не можете пользоваться рулеткой: срок подписки превышает 365 дней." else spins.strOrNull("free_blocked"))
    }
    fun rouletteBlocked(subscriptions: List<Subscription>, now: Long = System.currentTimeMillis() / 1000): Boolean =
        subscriptions.any { it.isUsable && (parseIsoEpochSeconds(it.endDate)?.let { end -> end > now + 365L * 86400 } ?: it.endDate.isNullOrBlank()) }
    fun rouletteResult(body: Any?): RouletteResult = body.asObj()["spin"].asObj().let {
        require(id(it["id"]).isNotBlank()) { "RW не вернула результат вращения." }
        val code = it.strOrNull("code")?.takeIf(String::isNotBlank)
        RouletteResult(id(it["id"]), id(it["sector"]), it.str("title") + (code?.let { " · Промокод: $it" } ?: ""))
    }
}
