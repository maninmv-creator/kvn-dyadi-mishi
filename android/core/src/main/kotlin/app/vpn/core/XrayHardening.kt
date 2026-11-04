package app.vpn.core

/**
 * Обязательные настройки защиты. Применяются в самом конце, поэтому их не отменит ни подписка, ни редактор.
 * Не хранить на устройстве журнал посещений, не проверять чужие сертификаты вслепую,
 * соединяться с отпечатком браузера, а не с узнаваемым отпечатком программы на Go.
 */
object XrayHardening {
    fun apply(config: Map<String, Any?>): Map<String, Any?> {
        val log = LinkedHashMap(config["log"].asObj())
        log["access"] = "none"
        log["dnsLog"] = false
        return config + mapOf(
            "log" to log,
            "outbounds" to config["outbounds"].asList().map { outbound(it.asObj()) },
        )
    }

    private fun outbound(o: Map<String, Any?>): Map<String, Any?> {
        val stream = o["streamSettings"] as? Map<*, *> ?: return o
        val settings = LinkedHashMap(stream.asObj())
        val tls = settings["tlsSettings"]
        if (settings.str("security") == "tls" || tls is Map<*, *>) {
            val hardened = LinkedHashMap(tls.asObj())
            hardened["allowInsecure"] = false
            if (hardened.str("fingerprint").isEmpty()) hardened["fingerprint"] = "chrome"
            settings["tlsSettings"] = hardened
        }
        return o + ("streamSettings" to settings)
    }
}
