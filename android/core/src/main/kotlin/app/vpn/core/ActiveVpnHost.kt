package app.vpn.core

/** Actual proxy destinations in the effective configuration, indexed by Xray outbound tag. */
object ActiveVpnHost {
    private val proxyProtocols = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria", "socks", "http", "wireguard")

    fun isAutomatic(name: String): Boolean {
        val normalized = name.lowercase().filter { it.isLetterOrDigit() }
        return normalized.contains("vpnавтовыбор") || normalized.contains("vpnautoselect")
    }

    fun targets(config: Map<String, Any?>): Map<String, String> {
        val routing = config["routing"].asObj()
        val usedBalancers = routing["rules"].asList().map { it.asObj().str("balancerTag") }.toSet()
        if (routing["balancers"].asList().none { it.asObj().str("tag") in usedBalancers }) return emptyMap()
        return config["outbounds"].asList().mapNotNull { value ->
            val outbound = value.asObj()
            if (outbound.str("protocol") !in proxyProtocols) return@mapNotNull null
            val tag = outbound.str("tag")
            val settings = outbound["settings"].asObj()
            val server = (settings["vnext"].asList() + settings["servers"].asList()).firstOrNull().asObj()
            val address = server.str("address").ifBlank { settings.str("address") }
            if (tag.isBlank() || address.isBlank()) null else tag to address
        }.toMap()
    }

    fun latest(targets: Map<String, String>, routeAt: (String) -> Long): String? =
        targets.entries.map { it.value to routeAt(it.key) }
            .filter { it.second > 0L }.maxByOrNull { it.second }?.first
}
