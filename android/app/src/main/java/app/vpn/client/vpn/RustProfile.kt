package app.vpn.client.vpn

import app.vpn.core.asList
import app.vpn.core.asObj
import app.vpn.core.str

internal class RustProfile(config: Map<String, Any?>) {
    val config: Map<String, Any?>
    val usesManagedDns: Boolean
    val primaryTag: String?
    /** Профиль выбирает узлы через routing.balancers, а не через один outbound. */
    val hasBalancer: Boolean = config["routing"].asObj()["balancers"].asList().isNotEmpty()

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
            val outbound = entry.asObj().toMutableMap()
            val protocol = outbound.str("protocol").lowercase()
            if (outbound["sendThrough"] == null) outbound.remove("sendThrough")
            val stream = outbound["streamSettings"].asObj().toMutableMap()
            val socket = stream["sockopt"].asObj().toMutableMap()
            if (protocol in NonTransportProtocols) {
                outbound.remove("proxySettings")
                if (socket.remove("dialerProxy") != null) {
                    if (socket.isEmpty()) stream.remove("sockopt") else stream["sockopt"] = socket
                    if (stream.isEmpty()) outbound.remove("streamSettings") else outbound["streamSettings"] = stream
                }
            }
            if (protocol == "freedom") {
                val settings = outbound["settings"].asObj()
                val strategy = settings["domainStrategy"] ?: settings["targetStrategy"]
                if (strategy != null) {
                    socket.putIfAbsent("domainStrategy", strategy)
                    stream["sockopt"] = socket
                    outbound["settings"] = settings - setOf("domainStrategy", "targetStrategy")
                    outbound["streamSettings"] = stream
                }
            }
            if (outbound["streamSettings"] is Map<*, *>) {
                outbound["streamSettings"] = adaptTransport(outbound["streamSettings"].asObj())
            }
            outbound
        }
        primaryTag = outbounds.asSequence().map { it.asObj() }.firstOrNull {
            it.str("protocol").lowercase() !in ServiceProtocols && it.str("tag").isNotBlank()
        }?.str("tag")

        val inbounds = config["inbounds"].asList().map { entry ->
            val inbound = entry.asObj()
            if (inbound.str("protocol") != "tun") return@map entry
            inbound + ("settings" to (inbound["settings"].asObj() - setOf("name", "mtu")))
        }
        val adjusted = (config - setOf("stats", "api", "metrics")) + mapOf(
            "dns" to dns,
            "inbounds" to inbounds.ifEmpty { listOf(mapOf("tag" to "tun", "protocol" to "tun")) },
            "outbounds" to outbounds,
        )
        val routing = config["routing"].asObj()
        if (routing["rules"] is List<*>) {
            val rules = routing["rules"].asList().map { entry ->
                val rule = entry.asObj()
                if (rule.isNotEmpty() && MatchFields.none { rule[it] != null }) rule + ("network" to "tcp,udp") else entry
            }
            this.config = adjusted + ("routing" to (routing + ("rules" to rules)))
        } else this.config = adjusted
    }

    private fun adaptTransport(raw: Map<String, Any?>): Map<String, Any?> = raw.toMutableMap().apply {
        if (get("realitySettings") is Map<*, *>) {
            val reality = get("realitySettings").asObj().toMutableMap()
            if (reality["shortId"] == null) reality["shortId"] = ""
            for (key in listOf("publicKey", "mldsa65Verify")) {
                val value = reality[key] as? String ?: continue
                reality[key] = value.trim().trimEnd('=').replace('+', '-').replace('/', '_')
            }
            val path = reality["spiderX"] as? String
            if (!path.isNullOrEmpty() && !path.startsWith('/')) reality["spiderX"] = "/$path"
            else if (path == null) reality.remove("spiderX")
            put("realitySettings", reality)
        }
        if (get("tlsSettings") is Map<*, *>) {
            put("tlsSettings", get("tlsSettings").asObj() - "allowInsecure")
        }
        for (alias in listOf("xhttpSettings", "splithttpSettings")) {
            if (get(alias) !is Map<*, *>) continue
            val options = get(alias).asObj().toMutableMap()
            if (options["xmux"] is Map<*, *>) {
                options["xmux"] = options["xmux"].asObj() - "cMaxLifetimeMs"
            }
            if (options["downloadSettings"] is Map<*, *>) {
                options["downloadSettings"] = adaptTransport(options["downloadSettings"].asObj())
            }
            val extra = options["extra"].asObj()
            if (extra["downloadSettings"] is Map<*, *>) {
                options["extra"] = extra + ("downloadSettings" to adaptTransport(extra["downloadSettings"].asObj()))
            }
            if (extra["xmux"] is Map<*, *>) {
                options["extra"] = options["extra"].asObj() + ("xmux" to (extra["xmux"].asObj() - "cMaxLifetimeMs"))
            }
            put(alias, options)
        }
    }

    private companion object {
        val MatchFields = setOf("inboundTag", "network", "port", "domain", "domains", "ip", "sourceIP",
            "source", "sourcePort", "localIP", "localPort", "user", "protocol", "attrs", "localOS")
        val NonTransportProtocols = setOf("dns", "blackhole", "block", "loopback")
        val ServiceProtocols = setOf("", "freedom", "direct", "blackhole", "block", "dns", "loopback")
    }
}
