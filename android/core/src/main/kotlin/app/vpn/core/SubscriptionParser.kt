package app.vpn.core

import java.net.URLDecoder
import java.util.Base64

data class ServerNode(
    val id: String,
    val name: String,
    val protocol: String,
    val address: String,
    val port: Int,
    val outbound: Map<String, Any?>,
    /** Весь профиль из JSON-подписки: из него берутся маршрутизация и DNS. У обычных ссылок его нет. */
    val profile: Map<String, Any?>? = null,
)

data class ParsedSubscription(val nodes: List<ServerNode>, val skipped: Int)

data class SubscriptionMeta(
    val title: String?,
    val uploadBytes: Long?,
    val downloadBytes: Long?,
    val totalBytes: Long?,
    val expireEpochSeconds: Long?,
    val updateIntervalHours: Int?,
    val supportUrl: String?,
    val announce: String?,
    val remnawaveUserId: String? = null,
) {
    fun remainingDays(nowEpochSeconds: Long): Long? {
        val expires = expireEpochSeconds?.takeIf { it > 0 } ?: return null
        val remaining = expires - nowEpochSeconds
        return if (remaining <= 0) 0 else (remaining - 1) / 86_400 + 1
    }
}

/** Разбирает ответ подписки: JSON-профили Xray, base64-список ссылок или обычный список ссылок. */
object SubscriptionParser {
    private val SUPPORTED_OUTBOUNDS = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria")
    private val SUPPORTED_NETWORKS = setOf("tcp", "raw", "ws", "grpc", "xhttp", "splithttp", "httpupgrade")

    fun parse(body: String): ParsedSubscription {
        val text = body.trim().removePrefix("\uFEFF")
        if (text.isEmpty()) return ParsedSubscription(emptyList(), 0)
        if (text.startsWith("[") || text.startsWith("{")) {
            runCatching { return parseJsonProfiles(Json.parse(text)) }
        }
        val decoded = if ("://" in text) text else decodeBase64(text) ?: return ParsedSubscription(emptyList(), 1)
        var skipped = 0
        val nodes = ArrayList<ServerNode>()
        for (line in decoded.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }) {
            val node = runCatching { parseLink(line) }.getOrNull()
            if (node == null) skipped++ else nodes.add(node)
        }
        return ParsedSubscription(uniqueIds(nodes), skipped)
    }

    private fun parseJsonProfiles(root: Any?): ParsedSubscription {
        val profiles = if (root is List<*>) root else listOf(root)
        var skipped = 0
        val nodes = ArrayList<ServerNode>()
        for (p in profiles) {
            val profile = p.asObj()
            val outbounds = profile["outbounds"].asList().map { it.asObj() }
            val out = outbounds.firstOrNull { it.str("tag") == "proxy" && it.str("protocol") in SUPPORTED_OUTBOUNDS }
                ?: outbounds.firstOrNull { it.str("protocol") in SUPPORTED_OUTBOUNDS }
            val dialer = out?.get("streamSettings").asObj()["sockopt"].asObj().str("dialerProxy")
            // Цепочка работает, только если промежуточный сервер есть в этом же профиле.
            if (out == null || (dialer.isNotEmpty() && outbounds.none { it.str("tag") == dialer })) {
                skipped++
                continue
            }
            val server = out["settings"].asObj().let { s -> (s["vnext"].asList() + s["servers"].asList()).firstOrNull().asObj() }
            val address = server.str("address").ifEmpty { out["settings"].asObj().str("address") }
            val port = if (server.containsKey("port")) server.int("port") else out["settings"].asObj().int("port")
            if (address.isEmpty() || port !in 1..65535) {
                skipped++
                continue
            }
            val name = profile.str("remarks").ifEmpty { "$address:$port" }
            nodes.add(ServerNode(nodeId(name, address, port), name, out.str("protocol"), address, port, out, profile))
        }
        return ParsedSubscription(uniqueIds(nodes), skipped)
    }

    private fun uniqueIds(nodes: List<ServerNode>): List<ServerNode> {
        val seen = HashMap<String, Int>()
        return nodes.map { n ->
            val c = seen.getOrDefault(n.id, 0)
            seen[n.id] = c + 1
            if (c == 0) n else n.copy(id = "${n.id}-$c")
        }
    }

    private fun nodeId(name: String, address: String, port: Int) = "$name|$address|$port".hashCode().toUInt().toString(16)

    fun parseLink(link: String): ServerNode? {
        val scheme = link.substringBefore("://", "").lowercase()
        return when (scheme) {
            "vless" -> parseVless(link)
            "trojan" -> parseTrojan(link)
            "vmess" -> parseVmess(link)
            "ss" -> parseShadowsocks(link)
            else -> null
        }
    }

    private class Url(val user: String, val host: String, val port: Int, val query: Map<String, String>, val fragment: String)

    private fun parseUrl(link: String): Url? {
        var rest = link.substringAfter("://")
        val fragment = if ('#' in rest) decode(rest.substringAfter('#')) else ""
        rest = rest.substringBefore('#')
        val query = if ('?' in rest) parseQuery(rest.substringAfter('?')) else emptyMap()
        rest = rest.substringBefore('?').trimEnd('/')
        val at = rest.lastIndexOf('@')
        if (at < 0) return null
        val user = decode(rest.substring(0, at))
        val hp = rest.substring(at + 1)
        val host: String
        val portText: String
        if (hp.startsWith("[")) {
            val end = hp.indexOf(']')
            if (end < 0) return null
            host = hp.substring(1, end)
            portText = hp.substring(end + 1).removePrefix(":")
        } else {
            host = hp.substringBeforeLast(':')
            portText = hp.substringAfterLast(':', "")
        }
        val port = portText.toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return Url(user, host, port, query, fragment)
    }

    private fun parseQuery(q: String): Map<String, String> = q.split('&').filter { it.isNotEmpty() }.associate {
        decode(it.substringBefore('=')) to decode(it.substringAfter('=', ""))
    }

    private fun decode(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun decodeBase64(s: String): String? {
        val clean = s.filterNot { it.isWhitespace() }.replace('-', '+').replace('_', '/').trimEnd('=')
        return runCatching { String(Base64.getDecoder().decode(clean + "=".repeat((4 - clean.length % 4) % 4)), Charsets.UTF_8) }.getOrNull()
    }

    private fun node(u: Url, protocol: String, outbound: Map<String, Any?>): ServerNode {
        val name = u.fragment.ifEmpty { "${u.host}:${u.port}" }
        return ServerNode(nodeId(name, u.host, u.port), name, protocol, u.host, u.port, outbound)
    }

    private fun parseVless(link: String): ServerNode? {
        val u = parseUrl(link) ?: return null
        if (u.user.isEmpty()) return null
        val stream = streamSettings(u.query, "none") ?: return null
        val user = linkedMapOf<String, Any?>("id" to u.user, "encryption" to (u.query["encryption"] ?: "none"))
        u.query["flow"]?.takeIf { it.isNotEmpty() }?.let { user["flow"] = it }
        return node(u, "vless", linkedMapOf(
            "protocol" to "vless",
            "settings" to mapOf("vnext" to listOf(linkedMapOf("address" to u.host, "port" to u.port.toLong(), "users" to listOf(user)))),
            "streamSettings" to stream,
        ))
    }

    private fun parseTrojan(link: String): ServerNode? {
        val u = parseUrl(link) ?: return null
        if (u.user.isEmpty()) return null
        val stream = streamSettings(u.query, "tls") ?: return null
        return node(u, "trojan", linkedMapOf(
            "protocol" to "trojan",
            "settings" to mapOf("servers" to listOf(linkedMapOf("address" to u.host, "port" to u.port.toLong(), "password" to u.user))),
            "streamSettings" to stream,
        ))
    }

    private fun parseVmess(link: String): ServerNode? {
        val json = decodeBase64(link.substringAfter("://").substringBefore('#')) ?: return null
        val v = Json.parse(json).asObj()
        val host = v.str("add")
        val port = v["port"].let { (it as? Number)?.toInt() ?: (it as? String)?.toIntOrNull() } ?: return null
        val id = v.str("id")
        if (host.isEmpty() || id.isEmpty() || port !in 1..65535) return null
        val q = linkedMapOf(
            "type" to v.str("net", "tcp"), "security" to v.str("tls"), "sni" to v.str("sni"), "host" to v.str("host"),
            "path" to v.str("path"), "headerType" to v.str("type"), "alpn" to v.str("alpn"), "fp" to v.str("fp"),
        )
        if (q["type"] == "grpc") q["serviceName"] = v.str("path")
        val stream = streamSettings(q, "none") ?: return null
        val name = v.str("ps").ifEmpty { "$host:$port" }
        val alterId = v["aid"].let { (it as? Number)?.toLong() ?: (it as? String)?.toLongOrNull() } ?: 0L
        val user = linkedMapOf<String, Any?>("id" to id, "alterId" to alterId, "security" to v.str("scy", "auto").ifEmpty { "auto" })
        return ServerNode(nodeId(name, host, port), name, "vmess", host, port, linkedMapOf(
            "protocol" to "vmess",
            "settings" to mapOf("vnext" to listOf(linkedMapOf("address" to host, "port" to port.toLong(), "users" to listOf(user)))),
            "streamSettings" to stream,
        ))
    }

    private fun parseShadowsocks(link: String): ServerNode? {
        val raw = link.substringAfter("://")
        val normalized = if ('@' in raw.substringBefore('#').substringBefore('?')) {
            link
        } else {
            val decoded = decodeBase64(raw.substringBefore('#').substringBefore('?')) ?: return null
            "ss://$decoded" + if ('#' in raw) "#${raw.substringAfter('#')}" else ""
        }
        val rest = normalized.substringAfter("://")
        val at = rest.substringBefore('#').substringBefore('?').lastIndexOf('@')
        if (at < 0) return null
        // Часть до @ — это method:password, причём необязательно в base64 (SIP002).
        val encodedUser = rest.substring(0, at)
        val u = parseUrl("ss://user@" + rest.substring(at + 1)) ?: return null
        val plain = decode(encodedUser)
        val cred = if (':' in plain) plain else decodeBase64(plain) ?: return null
        val method = cred.substringBefore(':')
        val password = cred.substringAfter(':', "")
        if (method.isEmpty() || password.isEmpty()) return null
        if (u.query["plugin"]?.isNotEmpty() == true) return null
        return node(u, "shadowsocks", linkedMapOf(
            "protocol" to "shadowsocks",
            "settings" to mapOf("servers" to listOf(linkedMapOf("address" to u.host, "port" to u.port.toLong(), "method" to method, "password" to password))),
            "streamSettings" to linkedMapOf("network" to "tcp", "security" to "none"),
        ))
    }

    /** null означает транспорт или шифрование, которые приложение не поддерживает. */
    private fun streamSettings(q: Map<String, String>, defaultSecurity: String): Map<String, Any?>? {
        val network = (q["type"] ?: "tcp").ifEmpty { "tcp" }.lowercase()
        if (network !in SUPPORTED_NETWORKS) return null
        val security = (q["security"] ?: defaultSecurity).ifEmpty { defaultSecurity }.lowercase()
        val path = q["path"].orEmpty()
        val host = q["host"].orEmpty()
        val out = linkedMapOf<String, Any?>("network" to network, "security" to security)
        when (security) {
            "none" -> Unit
            "tls" -> {
                val tls = linkedMapOf<String, Any?>()
                q["sni"]?.takeIf { it.isNotEmpty() }?.let { tls["serverName"] = it }
                q["fp"]?.takeIf { it.isNotEmpty() }?.let { tls["fingerprint"] = it }
                q["alpn"]?.takeIf { it.isNotEmpty() }?.let { tls["alpn"] = it.split(',') }
                out["tlsSettings"] = tls
            }
            "reality" -> {
                val publicKey = q["pbk"].orEmpty()
                if (publicKey.isEmpty()) return null
                val reality = linkedMapOf<String, Any?>("publicKey" to publicKey, "fingerprint" to (q["fp"] ?: "chrome").ifEmpty { "chrome" })
                q["sni"]?.takeIf { it.isNotEmpty() }?.let { reality["serverName"] = it }
                q["sid"]?.let { reality["shortId"] = it }
                q["spx"]?.takeIf { it.isNotEmpty() }?.let { reality["spiderX"] = it }
                q["pqv"]?.takeIf { it.isNotEmpty() }?.let { reality["mldsa65Verify"] = it }
                out["realitySettings"] = reality
            }
            else -> return null
        }
        when (network) {
            "ws" -> out["wsSettings"] = nonEmpty("path" to path, "host" to host)
            "httpupgrade" -> out["httpupgradeSettings"] = nonEmpty("path" to path, "host" to host)
            "grpc" -> {
                val grpc = nonEmpty("serviceName" to q["serviceName"].orEmpty(), "authority" to q["authority"].orEmpty())
                out["grpcSettings"] = if (q["mode"] == "multi") grpc + ("multiMode" to true) else grpc
            }
            "xhttp", "splithttp" -> {
                out["network"] = "xhttp"
                val xhttp = LinkedHashMap(nonEmpty("path" to path, "host" to host, "mode" to q["mode"].orEmpty()))
                q["extra"]?.takeIf { it.isNotEmpty() }?.let { extra -> runCatching { Json.parse(extra) }.getOrNull()?.let { xhttp["extra"] = it } }
                out["xhttpSettings"] = xhttp
            }
            else -> if (q["headerType"] == "http") {
                out["tcpSettings"] = mapOf("header" to linkedMapOf(
                    "type" to "http",
                    "request" to linkedMapOf(
                        "path" to path.ifEmpty { "/" }.split(','),
                        "headers" to mapOf("Host" to host.split(',').filter { it.isNotEmpty() }),
                    ),
                ))
            }
        }
        return out
    }

    private fun nonEmpty(vararg pairs: Pair<String, String>): Map<String, Any?> =
        pairs.filter { it.second.isNotEmpty() }.toMap(LinkedHashMap())

    /** Заголовки ответа панели. Имена заголовков передавайте в нижнем регистре. */
    fun parseMeta(headers: Map<String, String>): SubscriptionMeta {
        val info = headers["subscription-userinfo"].orEmpty().split(';').mapNotNull {
            val k = it.substringBefore('=', "").trim().lowercase()
            val v = it.substringAfter('=', "").trim().toLongOrNull()
            if (k.isEmpty() || v == null) null else k to v
        }.toMap()
        return SubscriptionMeta(
            title = headers["profile-title"]?.let(::decodeHeaderText),
            uploadBytes = info["upload"],
            downloadBytes = info["download"],
            totalBytes = info["total"],
            expireEpochSeconds = info["expire"],
            updateIntervalHours = headers["profile-update-interval"]?.trim()?.toIntOrNull(),
            supportUrl = headers["support-url"],
            announce = headers["announce"]?.let(::decodeHeaderText),
            remnawaveUserId = headers["x-remnawave-user-id"]?.trim()
                ?.takeIf { id -> id.all { it in '0'..'9' } }
                ?.toLongOrNull()?.takeIf { it > 0 }?.toString(),
        )
    }

    fun encodeMetaHeaders(headers: Map<String, String>): String = Json.write(headers.filterKeys {
        it in setOf("subscription-userinfo", "profile-title", "profile-update-interval", "support-url", "announce", "x-remnawave-user-id")
    })

    fun decodeMetaHeaders(raw: String?): SubscriptionMeta {
        val headers = raw?.let { runCatching { Json.parse(it).asObj() }.getOrNull() }.orEmpty()
        return parseMeta(headers.mapNotNull { (name, value) -> (value as? String)?.let { name to it } }.toMap())
    }

    private fun decodeHeaderText(v: String): String =
        if (v.startsWith("base64:")) decodeBase64(v.removePrefix("base64:")) ?: v else v
}
