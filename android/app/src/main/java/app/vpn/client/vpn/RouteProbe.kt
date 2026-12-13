package app.vpn.client.vpn

import app.vpn.core.asObj

internal object RouteProbe {
    const val ANDROID_DEFAULT = "https://www.gstatic.com/generate_204"
    const val CLOUDFLARE = "https://cp.cloudflare.com/generate_204"
    private val googleChecks = setOf(
        ANDROID_DEFAULT,
        "https://www.google.com/generate_204",
        "https://connectivitycheck.gstatic.com/generate_204",
    )

    fun preferredUrl(url: String): String = if (url in googleChecks) CLOUDFLARE else url

    fun fallback(primary: String): String = if (primary == CLOUDFLARE) ANDROID_DEFAULT else CLOUDFLARE

    fun measure(primary: String, confirmLatency: Boolean, sample: (url: String, timeoutMs: Long) -> Long?): Long? {
        val first = sample(primary, 5_000)
        if (first == null) return sample(fallback(primary), 8_000)
        if (!confirmLatency) return first
        val second = sample(primary, 5_000)
        return second?.let { minOf(first, it) } ?: first
    }

    fun rustObservers(config: Map<String, Any?>, configuredUrl: String): Map<String, Any?> {
        val updated = config.toMutableMap()
        val endpoint = preferredUrl(configuredUrl)
        val observer = config["observatory"].asObj()
        if (observer.isNotEmpty()) {
            val url = (observer["probeURL"] as? String).orEmpty().trim()
            if (url.isEmpty() || url in googleChecks) updated["observatory"] = observer + ("probeURL" to endpoint)
        }
        val burst = config["burstObservatory"].asObj()
        val ping = burst["pingConfig"].asObj()
        if (burst["pingConfig"] is Map<*, *>) {
            val url = (ping["destination"] as? String).orEmpty().trim()
            if (url.isEmpty() || url in googleChecks) {
                updated["burstObservatory"] = burst + ("pingConfig" to (ping + ("destination" to endpoint)))
            }
        }
        return updated
    }
}
