package app.vpn.core

/** Конфиг ядра для компьютера: заменяет вход Android на системный прокси или TUN для Windows. */
object DesktopXrayConfig {
    private val IP = Regex("^[0-9a-fA-F:.]+$")

    /** Счётчики трафика доступны только с этого компьютера, по ним считается скорость на главном экране. */
    fun withMetrics(config: Map<String, Any?>, port: Int): Map<String, Any?> {
        val policy = LinkedHashMap(config["policy"].asObj())
        policy["system"] = LinkedHashMap(policy["system"].asObj()).apply {
            put("statsOutboundUplink", true)
            put("statsOutboundDownlink", true)
        }
        return config + mapOf(
            "stats" to emptyMap<String, Any?>(),
            "policy" to policy,
            "metrics" to linkedMapOf("tag" to "metrics_out", "listen" to "127.0.0.1:$port"),
        )
    }

    /** Первое правило: трафик выбранных программ идёт напрямую, что бы ни говорили правила подписки. */
    fun withBypass(config: Map<String, Any?>, processes: Collection<String>): Map<String, Any?> {
        if (processes.isEmpty()) return config
        val routing = LinkedHashMap(config["routing"].asObj())
        val rule = linkedMapOf("type" to "field", "process" to processes.toList(), "outboundTag" to "direct")
        routing["rules"] = listOf<Any?>(rule) + routing["rules"].asList()
        return config + ("routing" to routing)
    }

    /** Only selected processes use subscription routes. Keep TUN DNS handling ahead of process rules. */
    fun forSelected(config: Map<String, Any?>, processes: Collection<String>): Map<String, Any?> {
        require(processes.isNotEmpty()) { "Выберите приложения для VPN." }
        val routing = config["routing"].asObj()
        val rules = routing["rules"].asList().map { it.asObj() }
        val selected = processes.toList()
        val first = config["outbounds"].asList().first().asObj().str("tag")
        require(first.isNotBlank())
        val scoped = rules.mapNotNull { rule ->
            if (rule.str("outboundTag") == "dns-out" && rule.str("port") == "53" &&
                rule.strings("inboundTag") == listOf("tun")) return@mapNotNull rule
            val allowed = if ("process" in rule) rule.strings("process").filter { it in selected } else selected
            if (allowed.isEmpty()) null else rule + ("process" to allowed)
        } + listOf(
            mapOf("type" to "field", "process" to selected, "outboundTag" to first),
            mapOf("type" to "field", "network" to "tcp,udp", "outboundTag" to "direct"),
        )
        return config + ("routing" to (routing + ("rules" to scoped)))
    }

    fun forProxy(config: Map<String, Any?>, outbound: Map<String, Any?>, httpPort: Int, socksPort: Int, profile: Map<String, Any?>? = null): Map<String, Any?> {
        val base = XrayHardening.apply(XrayConfigBuilder.build(config, outbound, profile))
        val sniffing = base["inbounds"].asList().first().asObj()["sniffing"]
        return base + ("inbounds" to listOf(
            linkedMapOf("tag" to "proxy-http", "listen" to "127.0.0.1", "port" to httpPort.toLong(), "protocol" to "http", "sniffing" to sniffing),
            linkedMapOf(
                "tag" to "proxy-socks", "listen" to "127.0.0.1", "port" to socksPort.toLong(), "protocol" to "socks",
                "settings" to mapOf("udp" to true), "sniffing" to sniffing,
            ),
        ))
    }

    fun forTun(config: Map<String, Any?>, outbound: Map<String, Any?>, profile: Map<String, Any?>? = null): Map<String, Any?> {
        val base = XrayHardening.apply(XrayConfigBuilder.build(config, outbound, profile))
        val inbound = LinkedHashMap(base["inbounds"].asList().first().asObj())
        val dns = base["dns"].asObj()["servers"].asList().filterIsInstance<String>().filter { IP.matches(it) }.ifEmpty { listOf("1.1.1.1") }
        inbound["settings"] = linkedMapOf(
            "name" to "xray0",
            "mtu" to config["xray"].asObj().long("tunMtu", 1500),
            "gateway" to listOf("10.10.14.1/30", "fd00:10:14::1/126"),
            "dns" to dns,
            "autoSystemRoutingTable" to listOf("0.0.0.0/0", "::/0"),
            "autoSystemWfpBlockLeak" to listOf("dns"),
        )
        return base + ("inbounds" to listOf(inbound))
    }
}
