package app.vpn.core

import java.net.URLDecoder
import java.util.Base64
import java.util.zip.InflaterInputStream

internal object WireImport {
    private fun decode(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    private fun bytes(s: String) = Base64.getDecoder().decode(s.replace('-', '+').replace('_', '/'))
    private fun key(s: String) = bytes(s).also { require(it.size == 32 && it.any { b -> b.toInt() != 0 }) }
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    fun link(raw: String): List<ServerNode> {
        val label = decode(raw.substringAfter('#', ""))
        val data = raw.substringAfter("://").substringBefore('#')
        if ('@' in data) {
            val q = data.substringAfter('?', "").split('&').associate {
                it.substringBefore('=').lowercase() to decode(it.substringAfter('=', ""))
            }
            require(q.values.none { it.any(Char::isISOControl) })
            val endpoint = data.substringAfter('@').substringBefore('?').trimEnd('/')
            val privateKey = decode(data.substringBefore('@'))
            key(privateKey)
            val conf = buildString {
                appendLine("[Interface]")
                appendLine("PrivateKey=$privateKey")
                appendLine("Address=" + q.getValue("address"))
                for ((k,v) in q) if (k in extras || k in setOf("dns","mtu")) appendLine("$k=$v")
                appendLine("[Peer]")
                appendLine("PublicKey=" + q.getValue("publickey"))
                appendLine("Endpoint=$endpoint")
                appendLine("AllowedIPs=" + (q["allowedips"] ?: "0.0.0.0/0,::/0"))
                q["presharedkey"]?.let { appendLine("PresharedKey=$it") }
                (q["keepalive"] ?: q["persistentkeepalive"])?.let { appendLine("PersistentKeepalive=$it") }
            }
            val n = config(conf, label)
            if (q["reserved"].isNullOrEmpty()) return listOf(n)
            require(n.protocol == "wireguard")
            val reserved = q.getValue("reserved").split(',').map { it.toInt().also { b -> require(b in 0..255) } }
            require(reserved.size == 3)
            val settings = mapOf("secretKey" to privateKey, "address" to n.outbound["addresses"],
                "reserved" to reserved, "mtu" to n.outbound["mtu"], "peers" to listOf(mapOf(
                    "endpoint" to endpoint, "publicKey" to q.getValue("publickey"), "allowedIPs" to n.outbound["routes"],
                    "preSharedKey" to q["presharedkey"].orEmpty(), "keepAlive" to (q["keepalive"] ?: q["persistentkeepalive"] ?: "0").toInt())))
            return listOf(n.copy(outbound = mapOf("protocol" to "wireguard", "settings" to settings)))
        }
        val payload = bytes(data)
        if (!raw.startsWith("vpn://", true)) return listOf(config(payload.decodeToString(), label))
        val json = if (payload.firstOrNull()?.toInt() == 123) payload.decodeToString() else {
            val offset = if (payload.firstOrNull()?.toInt() == 120) 0 else 4
            InflaterInputStream(payload.inputStream(offset, payload.size-offset)).use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (true) {
                    val count = stream.read(buf)
                    if (count < 0) break
                    require(out.size() + count <= 524288)
                    out.write(buf, 0, count)
                }
                out.toString("UTF-8")
            }
        }
        val root = Json.parse(json).asObj()
        return root["containers"].asList().map { it.asObj() }.sortedBy { it.str("container") != root.str("defaultContainer") }
            .flatMap { item ->
                runCatching {
                    val name = label.ifBlank { root.str("description") }
                    val xray = item["xray"].asObj().str("last_config")
                    if (xray.isNotBlank()) SubscriptionParser.parseJsonProfiles(Json.parse(xray)).nodes
                    else {
                        val last = (item["awg"] ?: item["wireguard"]).asObj().str("last_config")
                        val conf = if (last.trimStart().startsWith("{")) Json.parse(last).asObj().str("config") else last
                        listOf(config(conf.replace("\$PRIMARY_DNS", root.str("dns1","1.1.1.1"))
                            .replace("\$SECONDARY_DNS", root.str("dns2","1.0.0.1")), name))
                    }
                }.getOrDefault(emptyList())
            }
    }

    private val extras = setOf("jc","jmin","jmax","s1","s2","s3","s4","h1","h2","h3","h4","i1","i2","i3","i4","i5")
    fun config(text: String, label: String = ""): ServerNode {
        val sections = mutableListOf<MutableMap<String,String>>()
        for (raw in text.lines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isBlank() || line.startsWith(';')) continue
            if (line.startsWith('[')) {
                require(line.equals(if (sections.isEmpty()) "[Interface]" else "[Peer]", true))
                sections.add(mutableMapOf())
            } else {
                val k = line.substringBefore('=').trim().lowercase()
                val v = line.substringAfter('=', "").trim()
                require(v.isNotEmpty() && v.none(Char::isISOControl))
                val m = sections.last()
                if (k in setOf("address","dns","allowedips") && k in m) m[k] = m[k] + "," + v else m[k] = v
            }
        }
        require(sections.size in 2..65)
        val local = sections.first()
        fun cidrs(value: String) = value.split(',').map {
            val ip = it.trim().substringBefore('/')
            require(ip.matches(Regex("[0-9a-fA-F:.]+")) && (':' in ip || '.' in ip))
            val max = if (':' in ip) 128 else 32
            val prefix = it.trim().substringAfter('/', max.toString()).toInt()
            require(prefix in 0..max)
            "$ip/$prefix"
        }
        val addresses = cidrs(local.getValue("address"))
        val routes = mutableListOf<String>()
        val awg = local.keys.any { it in extras }
        val endpoint = sections[1].getValue("endpoint")
        val host = endpoint.substringBeforeLast(':').removeSurrounding("[","]")
        val port = endpoint.substringAfterLast(':').toInt()
        val name = label.ifBlank { host }
        val ipc = buildString {
            appendLine("private_key=" + key(local.getValue("privatekey")))
            local["listenport"]?.let { appendLine("listen_port=" + it.toInt()) }
            for ((k,v) in local) if (k in extras) appendLine("$k=$v")
            for (peer in sections.drop(1)) {
                appendLine("public_key=" + key(peer.getValue("publickey")))
                peer["presharedkey"]?.let { appendLine("preshared_key=" + key(it)) }
                val ep = peer.getValue("endpoint")
                require(ep.matches(Regex("""(?:\[[0-9a-fA-F:]+]|[a-zA-Z0-9._-]+):\d+""")) && ep.substringAfterLast(':').toInt() in 1..65535)
                appendLine("endpoint=$ep")
                for (route in cidrs(peer.getValue("allowedips"))) {
                    routes.add(route)
                    appendLine("allowed_ip=$route")
                }
                peer["persistentkeepalive"]?.takeUnless { it.equals("off",true) }?.let {
                    appendLine("persistent_keepalive_interval=" + it.toInt())
                }
            }
        }
        val mtu = local["mtu"]?.toInt() ?: 1280
        require(mtu in 576..9000)
        return ServerNode("$name|$host|$port".hashCode().toUInt().toString(16), name, if (awg) "amneziawg" else "wireguard",
            host, port, mapOf("ipc" to ipc, "addresses" to addresses, "routes" to routes.distinct(), "mtu" to mtu,
                "dns" to local["dns"].orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }))
    }
}
