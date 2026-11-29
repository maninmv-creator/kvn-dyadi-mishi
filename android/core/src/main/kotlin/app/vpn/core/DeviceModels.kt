package app.vpn.core

data class DeviceInfo(val hwid: String, val name: String, val platform: String, val createdAt: String?, val app: String? = null)
data class DeviceOffer(val id: String, val count: Int, val priceLabel: String)

object DeviceMapper {
    fun bedolaga(body: Any?): List<DeviceInfo> = body.asObj()["devices"].asList().map { it.asObj() }.map { o ->
        DeviceInfo(o.str("hwid"), o.str("local_name").ifBlank { o.str("device_model") }.ifBlank { "Устройство" }, o.str("platform"), o.strOrNull("created_at"))
    }

    /** Цена запрашивается для каждого количества. Предложение без доступной покупки не показываем. */
    fun bedolagaOffer(count: Int, body: Any?): DeviceOffer? {
        val o = body.asObj()
        return if (o.bool("available")) DeviceOffer(count.toString(), count, o.str("total_price_label")) else null
    }

    fun stealthnet(body: Any?): List<DeviceInfo> {
        val root = body.asObj()
        val data = if (root["response"] is Map<*, *>) root["response"].asObj() else root
        return data["devices"].asList().map { it.asObj() }.map { o ->
            DeviceInfo(o.str("hwid"), o.str("deviceModel").ifBlank { "Устройство" }, o.str("platform"), o.strOrNull("createdAt"))
        }
    }

    fun stealthnetOffers(config: Any?): List<DeviceOffer> =
        config.asObj()["sellOptions"].asList().map { it.asObj() }.filter { it.str("kind") == "devices" }.map { o ->
            DeviceOffer(o.str("id"), o.int("deviceCount"), "от " + "%.2f".format(java.util.Locale.forLanguageTag("ru"), o.dbl("price")) + " " + StealthnetMapper.symbol(o.str("currency", "rub")))
        }
}
