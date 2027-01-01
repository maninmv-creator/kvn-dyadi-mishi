package app.vpn.core

/**
 * Xray-core 26.12.x удалил вложенные формы settings.vnext / settings.servers.
 * Внутри приложения парсер и профили по-прежнему используют привычную форму,
 * а перед отдачей ядру все outbound-ы переводятся в flat-настройки.
 */
object XrayCompat {
    /** Обратная операция: flat-ответ нового Xray/Remnawave приводим к внутреннему виду vnext/servers. */
    fun nestedOutbound(outbound: Map<String, Any?>): Map<String, Any?> {
        val protocol = outbound.str("protocol").lowercase()
        val settings = outbound["settings"].asObj()
        if (settings["vnext"] is List<*> || settings["servers"] is List<*>) return outbound
        if (!settings.containsKey("address")) return outbound
        val address = settings["address"]
        val port = settings["port"]
        if (address == null || port == null) return outbound
        val nested: Map<String, Any?> = when (protocol) {
            "vless" -> {
                val encryption: String = (settings["encryption"] as? String) ?: "none"
                val user = linkedMapOf<String, Any?>("id" to (settings["id"] as? String ?: ""), "encryption" to encryption)
                (settings["flow"] as? String)?.takeIf { it.isNotEmpty() }?.let { user["flow"] = it }
                mapOf("vnext" to listOf(linkedMapOf("address" to address, "port" to port, "users" to listOf(user))))
            }
            "vmess" -> {
                val security: String = (settings["security"] as? String) ?: "auto"
                val user = linkedMapOf<String, Any?>("id" to (settings["id"] as? String ?: ""),
                    "security" to security, "alterId" to 0L)
                mapOf("vnext" to listOf(linkedMapOf("address" to address, "port" to port, "users" to listOf(user))))
            }
            "trojan" -> {
                val server = linkedMapOf<String, Any?>("address" to address, "port" to port)
                settings["password"]?.let { server["password"] = it }
                mapOf("servers" to listOf(server))
            }
            "shadowsocks" -> {
                val server = linkedMapOf<String, Any?>("address" to address, "port" to port)
                settings["method"]?.let { server["method"] = it }
                settings["password"]?.let { server["password"] = it }
                mapOf("servers" to listOf(server))
            }
            "socks", "http" -> {
                val server = linkedMapOf<String, Any?>("address" to address, "port" to port)
                val user = settings["user"] as? String
                val pass = settings["pass"] as? String
                if (user != null || pass != null) {
                    server["users"] = listOf(linkedMapOf("user" to (user ?: ""), "pass" to (pass ?: "")))
                }
                mapOf("servers" to listOf(server))
            }
            else -> return outbound
        }
        return outbound + ("settings" to nested)
    }

    fun flatOutbound(outbound: Map<String, Any?>): Map<String, Any?> {
        val protocol = outbound.str("protocol").lowercase()
        val settings = outbound["settings"].asObj()
        if (settings.isEmpty()) return outbound
        val flat = when (protocol) {
            "vless", "vmess" -> flatVnext(protocol, settings)
            "trojan", "shadowsocks", "socks", "http" -> flatServers(protocol, settings)
            else -> null
        } ?: return outbound
        return outbound + ("settings" to flat)
    }

    private fun flatVnext(protocol: String, settings: Map<String, Any?>): Map<String, Any?>? {
        val vnext = settings["vnext"].asList().firstOrNull()?.asObj() ?: return null
        val user = vnext["users"].asList().firstOrNull()?.asObj() ?: return null
        val flat = linkedMapOf<String, Any?>()
        vnext["address"]?.let { flat["address"] = it }
        vnext["port"]?.let { flat["port"] = it }
        user["id"]?.let { flat["id"] = it }
        if (protocol == "vless") {
            flat["encryption"] = user.str("encryption").ifEmpty { "none" }
            user.str("flow").takeIf { it.isNotEmpty() }?.let { flat["flow"] = it }
        } else {
            flat["security"] = user.str("security").ifEmpty { "auto" }
        }
        return flat
    }

    private fun flatServers(protocol: String, settings: Map<String, Any?>): Map<String, Any?>? {
        val server = settings["servers"].asList().firstOrNull()?.asObj() ?: return null
        val flat = linkedMapOf<String, Any?>()
        server["address"]?.let { flat["address"] = it }
        server["port"]?.let { flat["port"] = it }
        when (protocol) {
            "trojan", "shadowsocks" -> {
                server["method"]?.let { flat["method"] = it }
                server["password"]?.let { flat["password"] = it }
            }
            "socks", "http" -> {
                val account = server["users"].asList().firstOrNull()?.asObj().orEmpty()
                (account["user"] ?: server["user"])?.let { flat["user"] = it }
                (account["pass"] ?: server["pass"])?.let { flat["pass"] = it }
            }
        }
        return flat
    }
}
