package app.vpn.core

/** Собирает конфиг ядра. Логика совпадает с backend/public/xray-builder.js и проверяется общими эталонами. */
object XrayConfigBuilder {
    private val PREFIXED = Regex("^(domain|full|keyword|regexp):.*")

    /**
     * Если в настройках выбран источник «подписка» и в профиле есть правила, работают они.
     * Иначе, например для подписки из обычных ссылок, работают правила из редактора.
     */
    fun build(config: Map<String, Any?>, proxyOutbound: Map<String, Any?>, profile: Map<String, Any?>? = null): Map<String, Any?> {
        val x = config["xray"].asObj()
        val r = config["routing"].asObj()
        val mux = x["mux"].asObj()
        val fragment = x["fragment"].asObj()

        val profileRouting = profile?.get("routing").asObj()
        val profileRules = profileRouting["rules"].asList()
        val profileBalancerTags = profileRouting["balancers"].asList().map { it.asObj().str("tag") }.filter { it.isNotEmpty() }.toSet()
        // «Автовыбор» — профиль с балансировщиком: в правилах редактора можно указать только один сервер,
        // поэтому такой профиль всегда работает по своим правилам, даже если выбран источник «редактор».
        val autoProfile = profileBalancerTags.isNotEmpty() && profileRules.any { rule ->
            val balancer = rule.asObj().str("balancerTag")
            balancer.isNotEmpty() && balancer in profileBalancerTags
        }
        val useProfile = profileRules.isNotEmpty() && (r.str("source", "subscription") == "subscription" || autoProfile)

        // В режиме подписки тег сервера не меняем: на него ссылаются правила и балансировщики профиля.
        val proxy = LinkedHashMap(proxyOutbound)
        val mainTag = if (useProfile) proxyOutbound.str("tag").ifEmpty { "proxy" } else "proxy"
        proxy["tag"] = mainTag

        val flow = proxy["settings"].asObj()["vnext"].asList().firstOrNull().asObj()["users"].asList()
            .firstOrNull().asObj().str("flow")
        if (mux.bool("enabled") && flow.isEmpty()) {
            proxy["mux"] = linkedMapOf("enabled" to true, "concurrency" to mux.long("concurrency", 8))
        }

        val outbounds = arrayListOf<Any?>(
            proxy,
            linkedMapOf("tag" to "direct", "protocol" to "freedom", "settings" to emptyMap<String, Any?>()),
            linkedMapOf("tag" to "block", "protocol" to "blackhole", "settings" to emptyMap<String, Any?>()),
            linkedMapOf("tag" to "dns-out", "protocol" to "dns", "settings" to emptyMap<String, Any?>()),
        )
        if (fragment.bool("enabled")) {
            outbounds.add(
                linkedMapOf(
                    "tag" to "fragment",
                    "protocol" to "freedom",
                    "settings" to mapOf(
                        "fragment" to linkedMapOf(
                            "packets" to fragment.str("packets"),
                            "length" to fragment.str("length"),
                            "interval" to fragment.str("interval"),
                        ),
                    ),
                ),
            )
            val stream = LinkedHashMap(proxy["streamSettings"].asObj())
            val sockopt = LinkedHashMap(stream["sockopt"].asObj())
            sockopt["dialerProxy"] = "fragment"
            stream["sockopt"] = sockopt
            proxy["streamSettings"] = stream
        }

        val rules = arrayListOf<Any?>(
            linkedMapOf("type" to "field", "inboundTag" to listOf("tun"), "port" to "53", "outboundTag" to "dns-out"),
        )
        var balancers: List<Map<String, Any?>> = emptyList()
        if (useProfile) {
            val known = outbounds.map { it.asObj().str("tag") }.toMutableSet()
            for (extra in profile?.get("outbounds").asList().map { it.asObj() }) {
                if (extra.str("tag").isNotEmpty() && known.add(extra.str("tag"))) outbounds.add(extra)
            }
            balancers = profileRouting["balancers"].asList().map { it.asObj() }
            val balancerTags = balancers.map { it.str("tag") }.toSet()
            for (rule in profileRouting["rules"].asList().map { it.asObj() }) {
                // Входов профиля в этом клиенте нет, такие правила не сработали бы.
                if (rule.containsKey("inboundTag")) continue
                val target = rule.str("outboundTag")
                val balancer = rule.str("balancerTag")
                if ((target.isNotEmpty() && target in known) || (balancer.isNotEmpty() && balancer in balancerTags)) rules.add(rule)
            }
        } else {
            for (rule in r["rules"].asList().map { it.asObj() }) {
                if (rule.bool("enabled")) rules.add(ruleToXray(rule))
            }
            val defaultAction = r.str("defaultAction", "proxy")
            if (defaultAction != "proxy") {
                rules.add(linkedMapOf("type" to "field", "network" to "tcp,udp", "outboundTag" to defaultAction))
            }
        }

        val sniff = x["sniffing"].asObj()
        val dns = x["dns"].asObj()
        val profileDns = profile?.get("dns").asObj().takeIf { useProfile && it["servers"].asList().isNotEmpty() }
        val result = linkedMapOf<String, Any?>(
            "log" to mapOf("loglevel" to x.str("logLevel", "warning")),
            "dns" to (profileDns ?: linkedMapOf("servers" to dns.strings("servers"), "queryStrategy" to dns.str("queryStrategy", "UseIP"))),
            "inbounds" to listOf(
                linkedMapOf(
                    "tag" to "tun",
                    "protocol" to "tun",
                    "settings" to linkedMapOf("name" to "xray0", "mtu" to x.long("tunMtu", 1500)),
                    "sniffing" to linkedMapOf(
                        "enabled" to sniff.bool("enabled"),
                        "destOverride" to sniff.strings("destOverride"),
                        "routeOnly" to sniff.bool("routeOnly"),
                    ),
                ),
            ),
            "outbounds" to outbounds,
            "routing" to linkedMapOf<String, Any?>(
                "domainStrategy" to if (useProfile) profileRouting.str("domainStrategy", "AsIs") else r.str("domainStrategy", "IPIfNonMatch"),
                "rules" to rules,
            ).apply { if (balancers.isNotEmpty()) put("balancers", balancers) },
        )
        // Балансировщику нужны данные о доступности серверов.
        if (useProfile) {
            for (key in listOf("observatory", "burstObservatory")) profile?.get(key)?.let { result[key] = it }
        }
        val merged = deepMerge(result, x["advancedOverlay"].asObj())
        val out = LinkedHashMap(merged)
        out["outbounds"] = merged["outbounds"].asList().map { entry -> XrayCompat.flatOutbound(entry.asObj()) }
        return out
    }

    private fun ruleToXray(rule: Map<String, Any?>): Map<String, Any?> {
        val values = rule.strings("values")
        val out = linkedMapOf<String, Any?>("type" to "field")
        when (val type = rule.str("type")) {
            "domain" -> out["domain"] = values.map { if (PREFIXED.matches(it)) it else "domain:$it" }
            "geosite" -> out["domain"] = values.map { "geosite:$it" }
            "ip" -> out["ip"] = values
            "geoip" -> out["ip"] = values.map { "geoip:$it" }
            "port" -> out["port"] = values.joinToString(",")
            "protocol" -> out["protocol"] = values
            else -> throw IllegalArgumentException("Неизвестный тип правила: $type")
        }
        out["outboundTag"] = rule.str("action", "proxy")
        return out
    }

    fun deepMerge(base: Map<String, Any?>, overlay: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap(base)
        for ((k, v) in overlay) {
            val cur = out[k]
            out[k] = if (v is Map<*, *> && cur is Map<*, *>) deepMerge(cur.asObj(), v.asObj()) else v
        }
        return out
    }
}
