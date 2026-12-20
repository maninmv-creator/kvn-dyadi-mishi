package app.vpn.core

val ServerNode.transportLabel: String get() {
    val stream = outbound["streamSettings"].asObj()
    val flow = outbound["settings"].asObj()["vnext"].asList().firstOrNull().asObj()["users"].asList().firstOrNull().asObj().str("flow")
    return listOfNotNull(protocol.uppercase(), when (stream.str("security")) {
        "reality" -> "Reality"
        "tls" -> "TLS"
        else -> null
    }, when (val network = stream.str("network")) {
        "ws" -> "WebSocket"
        "grpc" -> "gRPC"
        "", "tcp", "raw" -> if (flow.contains("vision")) "Vision" else if (protocol in setOf("vless","vmess","trojan")) "TCP" else null
        else -> network.uppercase()
    }).joinToString(" · ")
}

val ServerNode.descriptionText: String get() = profile.asObj().str("description").trim().take(180)
fun ServerNode.matchesSearch(query: String) = query.trim().split(' ').all {
    "$name $protocol $transportLabel $descriptionText".contains(it, ignoreCase = true)
}

object SubscriptionCompatibility {
    const val AGENT = "Happ/1.0/KVNUncleMisha"
    private fun ServerNode.auto() = profile.asObj()["routing"].asObj()["balancers"].asList().isNotEmpty()
    fun probe(host: String, nodes: List<ServerNode>): Boolean {
        val domain = host.lowercase().trimEnd('.')
        return domain != "unclemisha.ru" && !domain.endsWith(".unclemisha.ru") && nodes.isNotEmpty() &&
            (nodes.none { it.auto() } || nodes.none { it.descriptionText.isNotEmpty() })
    }

    fun improves(old: List<ServerNode>, fresh: List<ServerNode>): Boolean {
        if (old.isEmpty() || fresh.size < old.size) return false
        fun keys(nodes: List<ServerNode>) = nodes.groupingBy { Triple(it.protocol, it.address.lowercase(), it.port) }.eachCount()
        val available = keys(fresh)
        if (!keys(old).all { (k,n) -> (available[k] ?: 0) >= n }) return false
        val before = old.count { it.auto() }
        val after = fresh.count { it.auto() }
        val descriptions = fresh.count { it.descriptionText.isNotEmpty() } - old.count { it.descriptionText.isNotEmpty() }
        return after >= before && descriptions >= 0 && (after > before || descriptions > 0)
    }
}

// Import individual endpoints only. Do not reinterpret selectors, chains or sing-box routing as Xray rules.
internal fun singBoxProfile(o: Map<String, Any?>): Map<String, Any?>? {
    val type = o.str("type")
    val host = o.str("server")
    val port = o.int("server_port")
    if (host.isBlank() || port !in 1..65535 || o.str("detour").isNotBlank() || o.str("plugin").isNotBlank() ||
        o["multiplex"].asObj().bool("enabled")) return null
    val endpoint = mapOf("address" to host, "port" to port.toLong())
    val settings = when (type) {
        "vless","vmess" -> {
            if (o.str("uuid").isBlank()) return null
            val user = if (type == "vless") mapOf("id" to o.str("uuid"), "encryption" to "none", "flow" to o.str("flow"))
                else mapOf("id" to o.str("uuid"), "security" to o.str("security","auto"), "alterId" to o.long("alter_id"))
            mapOf("vnext" to listOf(endpoint + ("users" to listOf(user))))
        }
        "trojan","shadowsocks" -> {
            if (o.str("password").isEmpty() || type == "shadowsocks" && o.str("method").isBlank()) return null
            val method = if (type == "shadowsocks") mapOf("method" to o.str("method")) else emptyMap()
            mapOf("servers" to listOf(endpoint + method + ("password" to o.str("password"))))
        }
        else -> return null
    }
    val tls = o["tls"].asObj()
    val reality = tls["reality"].asObj()
    if (tls.bool("insecure") || tls.keys.any { it.contains("certificate") } || tls["ech"].asObj().bool("enabled") ||
        !tls.bool("enabled") && (type == "trojan" || reality.bool("enabled"))) return null
    val transport = o["transport"].asObj()
    val stream = linkedMapOf<String,Any?>("network" to transport.str("type","tcp"))
    when (stream["network"]) {
        "tcp" -> Unit
        "ws" -> {
            if (transport.int("max_early_data") > 0) return null
            stream["wsSettings"] = mapOf("path" to transport.str("path","/"), "headers" to transport["headers"].asObj())
        }
        "grpc" -> stream["grpcSettings"] = mapOf("serviceName" to transport.str("service_name"))
        else -> return null
    }
    if (tls.bool("enabled")) {
        val opts = linkedMapOf<String,Any?>("serverName" to tls.str("server_name").ifBlank { host })
        val utls = tls["utls"].asObj()
        if (utls.bool("enabled")) opts["fingerprint"] = utls.str("fingerprint","chrome")
        if (reality.bool("enabled")) {
            if (reality.str("public_key").isBlank()) return null
            opts["publicKey"] = reality.str("public_key")
            opts["shortId"] = reality.str("short_id")
            opts.putIfAbsent("fingerprint","chrome")
            stream["security"] = "reality"
            stream["realitySettings"] = opts
        } else {
            if (tls.strings("alpn").isNotEmpty()) opts["alpn"] = tls.strings("alpn")
            stream["security"] = "tls"
            stream["tlsSettings"] = opts
        }
    }
    return mapOf("remarks" to o.str("tag"), "outbounds" to listOf(mapOf("tag" to "proxy", "protocol" to type,
        "settings" to settings, "streamSettings" to stream)))
}
