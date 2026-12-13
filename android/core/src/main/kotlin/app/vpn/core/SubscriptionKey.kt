package app.vpn.core

import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

sealed interface SubscriptionImport {
    data class Remote(val url: String) : SubscriptionImport
    data class Local(val nodes: ParsedSubscription) : SubscriptionImport
}

/** Ключ для входа: ссылка подписки или её короткий код. */
object SubscriptionKey {
    private val CODE = Regex("^[A-Za-z0-9_-]{6,128}$")
    private val URL = Regex("^https?://[^\\s]+/[^\\s]+$")

    /** Возвращает ссылку для бота или null, если это не ключ подписки. */
    fun normalize(input: String): String? {
        val key = input.trim()
        return when {
            key.length > 2048 -> null
            URL.matches(key) -> key
            // Боту важен только код из ссылки, адрес здесь условный.
            CODE.matches(key) -> "https://subscription.invalid/sub/$key"
            else -> null
        }
    }

    private const val MAX_IMPORT_SIZE = 256 * 1024
    private val wrappers = setOf("happ", "incy", "rvc", "v2raytun")
    private val importActions = setOf("add", "import", "install-config", "install-sub")

    fun importSource(input: String): SubscriptionImport? {
        val key = input.trim().removePrefix("\uFEFF").trim()
        if (key.isEmpty() || key.length > MAX_IMPORT_SIZE) return null
        val scheme = key.substringBefore("://", "").lowercase()
        val path = key.substringAfter("://", "")
        if (scheme == "sub") return decode64(path)?.decodeToString()?.let(::remoteUrl)?.let { SubscriptionImport.Remote(it) }
        if (scheme in wrappers) {
            val action = path.substringBefore('/').substringBefore('?').lowercase()
            if (scheme == "incy" && action == "crypt1") {
                val url = decodeIncy(path.substringAfter('/', "")) ?: return null
                return remoteUrl(url)?.let { SubscriptionImport.Remote(it) }
            }
            if (action !in importActions) return null
            val rest = path.drop(action.length)
            val payload = if (rest.startsWith('/')) rest.drop(1) else {
                rest.removePrefix("?").split('&').firstOrNull {
                    it.startsWith("url=") || it.startsWith("data=")
                }?.substringAfter('=').orEmpty()
            }
            return parsePayload(payload) ?: parsePayload(decodePercent(payload))
                ?: decode64(payload)?.decodeToString()?.let(::parsePayload)
        }
        parsePayload(key)?.let { return it }
        if (CODE.matches(key)) return SubscriptionImport.Remote("https://sub.unclemisha.ru/$key")
        return null
    }

    private fun parsePayload(payload: String): SubscriptionImport? {
        remoteUrl(payload)?.let { return SubscriptionImport.Remote(it) }
        return SubscriptionParser.parse(payload).takeIf { it.nodes.isNotEmpty() }?.let { SubscriptionImport.Local(it) }
    }

    private fun remoteUrl(value: String): String? {
        val url = value.trim().takeIf { it.length <= 8192 && it.none(Char::isISOControl) } ?: return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty() || uri.rawUserInfo != null) return null
        return "https://" + url.substringAfter("://").substringBefore('#')
    }

    private fun decodePercent(value: String): String = runCatching {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(value)

    private fun decode64(value: String): ByteArray? {
        return runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull()
            ?: runCatching { Base64.getDecoder().decode(value) }.getOrNull()
    }

    // Public format and key published by INCY in @incy/link-encoder (MIT).
    private const val INCY_K1 = "f6d40ea0c8a8899d7c682d09ba0d4165dfe2b3dd45e6bb3e25cb233cf00c2462"

    private fun decodeIncy(payload: String): String? {
        val data = decode64(payload.substringBefore('?').substringBefore('#')) ?: return null
        if (data.size < 29) return null
        return runCatching {
            val key = INCY_K1.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data, 0, 12))
            val plain = cipher.doFinal(data, 12, data.size - 12).decodeToString()
            Json.parse(plain).asObj()["url"] as? String
        }.getOrNull()
    }
}
