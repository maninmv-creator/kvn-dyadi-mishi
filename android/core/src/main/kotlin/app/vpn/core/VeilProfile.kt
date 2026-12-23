package app.vpn.core

import java.net.URI
import java.util.Base64

/** Staging model for an embedded Veil runtime. Never pass the share link to Xray or logs. */
internal class VeilProfile private constructor(
    private val config: Map<String, Any?>,
    val nodeId: String?,
    val name: String,
    val endpoints: List<URI>,
) {
    fun bridgeOutbound(tag: String, port: Int, username: String, password: String): Map<String, Any?> {
        require(tag.isNotBlank() && port in 1..65535)
        require(username.isNotBlank() && password.isNotBlank())
        return mapOf(
            "tag" to tag,
            "protocol" to "socks",
            "settings" to mapOf("servers" to listOf(mapOf(
                "address" to "127.0.0.1",
                "port" to port.toLong(),
                "users" to listOf(mapOf("user" to username, "pass" to password)),
            ))),
        )
    }

    /** Serialized only for the native Veil runtime. Contains subscription credentials. */
    fun nativeConfigJson(): String = Json.write(config)

    companion object {
        private fun Map<String, Any?>.field(pascal: String, snake: String = pascal.lowercase()) =
            this[pascal] ?: this[snake]

        fun parse(input: String): List<VeilProfile> {
            if (input.length > 65_536) return emptyList()
            val link = input.trim()
            if (!link.startsWith("veil://", ignoreCase = true)) return emptyList()
            val payload = link.substring(7).substringBefore('#').trimEnd('/')
            if (payload.isEmpty() || '?' in payload) return emptyList()
            val root = runCatching { Json.parse(Base64.getUrlDecoder().decode(payload).decodeToString(throwOnInvalidSequence = true)).asObj() }
                .getOrElse { return emptyList() }
            val key = root.field("StaticKeyInlineB64", "static_key_inline_b64") as? String
            if (key.isNullOrBlank()) return emptyList()
            val title = link.substringAfter('#', "").substringBefore('?').filterNot(Char::isISOControl).take(100)

            fun profile(item: Map<String, Any?>, id: String?): VeilProfile? {
                val serverKey = item.field("ServerStaticKeyB64", "server_static_key_b64") as? String
                if (serverKey.isNullOrBlank()) return null
                val endpoints = item.field("Servers").asList().mapNotNull { entry ->
                    val server = entry.asObj()
                    val address = server.field("Addr") as? String ?: return@mapNotNull null
                    if ((server.field("Type") as? String).isNullOrBlank()) return@mapNotNull null
                    val uri = runCatching { URI("veil://$address") }.getOrNull() ?: return@mapNotNull null
                    uri.takeIf { it.host != null && it.port in 1..65535 && it.userInfo == null &&
                        it.path.isNullOrEmpty() && it.query == null && it.fragment == null }
                }
                val endpoint = endpoints.firstOrNull() ?: return null
                val name = (item.field("Name") as? String).orEmpty().filterNot(Char::isISOControl).trim().take(100)
                    .ifBlank { title }.ifBlank { endpoint.authority }
                return VeilProfile(root, id, name, endpoints)
            }

            val nodes = root.field("Nodes").asList()
            if (nodes.isEmpty()) return listOfNotNull(profile(root, null))
            return nodes.mapIndexedNotNull { index, node ->
                val item = node.asObj()
                val id = (item.field("ID") as? String)?.takeIf(String::isNotBlank) ?: "#${index + 1}"
                profile(item, id)
            }
        }
    }
}
