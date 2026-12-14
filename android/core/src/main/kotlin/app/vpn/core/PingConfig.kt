package app.vpn.core

/** Настройки ядра для замера одного сервера: весь трафик идёт в него, без правил и DNS из приложения. */
object PingConfig {
    fun forDelay(config: Map<String, Any?>, outbound: Map<String, Any?>, profile: Map<String, Any?>? = null): Map<String, Any?> {
        val base = XrayConfigBuilder.build(config, outbound, profile)
        val outbounds = base["outbounds"].asList().map { it.asObj() }.toMutableList()
        val known = outbounds.mapTo(mutableSetOf()) { it.str("tag") }
        val candidates = profile?.get("outbounds").asList().map { it.asObj() }.associateBy { it.str("tag") }
        val pending = ArrayDeque(outbounds)
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            val references = listOf(
                current["proxySettings"].asObj().str("tag"),
                current["streamSettings"].asObj()["sockopt"].asObj().str("dialerProxy"),
            )
            for (tag in references) {
                val candidate = candidates[tag]?.takeIf { tag.isNotBlank() && known.add(tag) } ?: continue
                outbounds.add(candidate)
                pending.addLast(candidate)
            }
        }
        val complete = XrayHardening.apply(mapOf("outbounds" to outbounds))
        return linkedMapOf("log" to mapOf("loglevel" to "none"), "outbounds" to complete["outbounds"])
    }

    /** Вход для компьютера: запрос приходит на локальный HTTP-порт и уходит через проверяемый сервер. */
    fun withHttpInbound(config: Map<String, Any?>, port: Int): Map<String, Any?> =
        config + ("inbounds" to listOf(linkedMapOf("tag" to "ping-in", "listen" to "127.0.0.1", "port" to port.toLong(), "protocol" to "http")))
}
