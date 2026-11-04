package app.vpn.core

/** Настройки ядра для замера одного сервера: весь трафик идёт в него, без правил и DNS из приложения. */
object PingConfig {
    fun forDelay(config: Map<String, Any?>, outbound: Map<String, Any?>, profile: Map<String, Any?>? = null): Map<String, Any?> {
        val base = XrayHardening.apply(XrayConfigBuilder.build(config, outbound, profile))
        return linkedMapOf("log" to mapOf("loglevel" to "none"), "outbounds" to base["outbounds"])
    }

    /** Вход для компьютера: запрос приходит на локальный HTTP-порт и уходит через проверяемый сервер. */
    fun withHttpInbound(config: Map<String, Any?>, port: Int): Map<String, Any?> =
        config + ("inbounds" to listOf(linkedMapOf("tag" to "ping-in", "listen" to "127.0.0.1", "port" to port.toLong(), "protocol" to "http")))
}
