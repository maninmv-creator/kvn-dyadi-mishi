package app.vpn.core

/** Actual proxy destinations in the effective configuration, indexed by Xray outbound tag. */
object ActiveVpnHost {
    private val proxyProtocols = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria", "socks", "http", "wireguard")

    fun isAutomatic(name: String): Boolean {
        val normalized = name.lowercase().filter { it.isLetterOrDigit() }
        return normalized.contains("vpnавтовыбор") || normalized.contains("vpnautoselect")
    }

    fun nameFor(outbound: Map<String, Any?>, nodes: List<ServerNode>): String? {
        val settings = outbound["settings"].asObj()
        val server = (settings["vnext"].asList() + settings["servers"].asList()).firstOrNull().asObj()
        val address = server.str("address").ifBlank { settings.str("address") }
        val port = server.int("port", settings.int("port"))
        val protocol = outbound.str("protocol")
        val transport = outbound["streamSettings"].asObj().str("network", "tcp")
        val candidates = nodes.filter {
            !isAutomatic(it.name) && it.address.equals(address, ignoreCase = true) &&
                it.port == port && it.protocol == protocol && it.name != "${it.address}:${it.port}"
        }
        val sameTransport = candidates.filter {
            it.outbound["streamSettings"].asObj().str("network", "tcp") == transport
        }
        val transportMatches = sameTransport.ifEmpty { candidates }
        val sameSettings = transportMatches.filter {
            it.outbound["settings"] == outbound["settings"] && it.outbound["streamSettings"] == outbound["streamSettings"]
        }
        val matches = sameSettings.ifEmpty { transportMatches }
        val remark = outbound.str("remarks").takeIf { it.isNotBlank() && it != address && it != "$address:$port" }
        return matches.firstOrNull { it.name == remark }?.name
            ?: matches.map { it.name }.distinct().singleOrNull()
            ?: remark
    }

    fun targets(config: Map<String, Any?>, nodes: List<ServerNode>): Map<String, String> {
        val routing = config["routing"].asObj()
        val usedBalancers = routing["rules"].asList().map { it.asObj().str("balancerTag") }.toSet()
        if (routing["balancers"].asList().none { it.asObj().str("tag") in usedBalancers }) return emptyMap()
        return config["outbounds"].asList().mapNotNull { value ->
            val outbound = value.asObj()
            if (outbound.str("protocol") !in proxyProtocols) return@mapNotNull null
            val tag = outbound.str("tag")
            if (tag.isBlank()) null else tag to (nameFor(outbound, nodes) ?: "Название недоступно")
        }.toMap()
    }

    fun latest(targets: Map<String, String>, routeAt: (String) -> Long): String? =
        targets.entries.map { it.value to routeAt(it.key) }
            .filter { it.second > 0L }.maxByOrNull { it.second }?.first
}
