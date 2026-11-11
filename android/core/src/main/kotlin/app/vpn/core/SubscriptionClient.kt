package app.vpn.core

import java.net.URI

object SubscriptionClient {
    /** The owned panel recognizes this prefix and records the release in subscription history. */
    fun userAgent(url: String, version: String, configured: String, fallback: String): String {
        val host = runCatching { URI(url).host?.trimEnd('.')?.lowercase() }.getOrNull()
        return if (host == "unclemisha.ru" || host?.endsWith(".unclemisha.ru") == true) {
            "KVNUncleMisha/$version"
        } else {
            configured.ifEmpty { fallback }
        }
    }
}
