package app.vpn.client.vpn

import app.vpn.core.asList
import app.vpn.core.asObj
import app.vpn.core.str

internal class RustProfile(config: Map<String, Any?>) {
    val config: Map<String, Any?>
    val usesManagedDns: Boolean
    val primaryTag: String?

    init {
        val dns = config["dns"].asObj().toMutableMap()
        if (dns["serveStale"] == true) {
            if (dns["disableCache"] == true) {
                dns.remove("serveStale")
                dns.remove("serveExpiredTTL")
            } else if (((dns["serveExpiredTTL"] as? Number)?.toLong() ?: 0L) !in 1L..86_400L) {
                dns["serveExpiredTTL"] = 86_400L
            }
        }
        usesManagedDns = dns["servers"].asList().isNotEmpty() || dns["fakeIp"].asObj()["enabled"] == true
        val outbounds = config["outbounds"].asList().map { entry ->
            val outbound = entry.asObj()
            val settings = outbound["settings"].asObj()
            val strategy = settings["domainStrategy"]
            if (outbound.str("protocol") != "freedom" || strategy == null) return@map entry
            val stream = outbound["streamSettings"].asObj()
            val socket = stream["sockopt"].asObj()
            outbound + mapOf(
                "settings" to (settings - "domainStrategy"),
                "streamSettings" to (stream + ("sockopt" to (mapOf("domainStrategy" to strategy) + socket))),
            )
        }
        primaryTag = outbounds.asSequence().map { it.asObj() }.firstOrNull {
            it.str("protocol").lowercase() !in ServiceProtocols && it.str("tag").isNotBlank()
        }?.str("tag")

        val inbounds = config["inbounds"].asList().map { entry ->
            val inbound = entry.asObj()
            if (inbound.str("protocol") != "tun") return@map entry
            inbound + ("settings" to (inbound["settings"].asObj() - setOf("name", "mtu")))
        }
        this.config = (config - setOf("stats", "api", "metrics")) + mapOf(
            "dns" to dns,
            "inbounds" to inbounds.ifEmpty { listOf(mapOf("tag" to "tun", "protocol" to "tun")) },
            "outbounds" to outbounds,
        )
    }

    private companion object {
        val ServiceProtocols = setOf("", "freedom", "direct", "blackhole", "block", "dns", "loopback")
    }
}
