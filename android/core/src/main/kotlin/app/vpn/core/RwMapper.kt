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
    fun profile(body: Any?, linked: Boolean?): AccountProfile {
        val o = body.asObj(); val c = o["client"].asObj()
        return AccountProfile(id(c["id"]), o.strOrNull("email"), null, linked,
            o.str("locale", c.str("locale", "ru")), o.str("currency", "RUB"), c.strOrNull("created_at"),
            o["has_password"] as? Boolean, null, null)
    }
    fun subscriptions(body: Any?): List<Subscription> = body.asList().map { raw ->
        val view = raw.asObj(); val s = view["subscription"].asObj(); val m = s["mirror"].asObj()
        val tariff = view["tariff"].asObj()
        val status = view.str("status", m.str("status", "disabled"))
        Subscription(id(s["id"]), if (status == "expiring") "active" else status,
            id(s["tariff_id"]).takeIf { it.isNotBlank() }, tariff.strOrNull("name"),
            m.dbl("traffic_limit_bytes") / GB, m.dbl("traffic_used_bytes") / GB,
            (s["device_limit"] as? Number)?.toInt() ?: m.int("hwid_limit"),
            m.strOrNull("expire_at"), view.strOrNull("subscription_url"), s.str("kind") == "trial")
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
        DeviceInfo(it.str("hwid"), it.str("title", "Устройство"), it.str("platform"), it.strOrNull("added_at"))
    } }
}
