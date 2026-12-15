package app.vpn.client.vpn

import app.vpn.client.VpnApp
import app.vpn.client.data.LoadedSubscription
import app.vpn.client.data.NetworkRestrictions
import app.vpn.core.PingConfig
import app.vpn.core.ServerNode
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xrayrust.mobile.XrayCore
import libv2ray.CoreCallbackHandler
import libv2ray.Libv2ray

/** A loopback-only, authenticated route for one HTTPS subscription request. */
internal object SubscriptionRoute {
    fun fetch(app: VpnApp, node: ServerNode, request: Request, http: OkHttpClient,
              fetch: (OkHttpClient) -> LoadedSubscription): LoadedSubscription? {
        val state = Tunnel.state.value
        if (state == TunnelState.Connecting || (state is TunnelState.Failed && state.blocksTraffic)) return null
        val protector = Tunnel.service
        if (state is TunnelState.Connected && protector == null) return null
        val config = PingConfig.forDelay(app.config.current.value.raw, node.outbound, node.profile)
        val assets = CoreAssets.prepare(app)
        val rust = RustProfile(config)
        val tag = rust.primaryTag ?: return null
        fun <T : AutoCloseable> startSafely(core: T, start: () -> Unit): T {
            try { start(); return core } catch (e: Exception) { core.close(); throw e }
        }
        fun goRoute(json: String): AutoCloseable? = runCatching {
            Libv2ray.initCoreEnv(assets.absolutePath, "")
            val core = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun startup() = 0L
                override fun shutdown() = 0L
                override fun onEmitStatus(code: Long, message: String?) = 0L
            })
            startSafely(AutoCloseable { core.stopLoop() }) { core.startLoop(json, -1) }
        }.getOrNull()
        fun through(port: Int, user: String, password: String): LoadedSubscription {
            val client = RustDelayProbe.routeClient(http, port, user, password, request)
            return try { fetch(client) } finally { client.connectionPool.evictAll() }
        }
        if (!NetworkRestrictions.requiresGo.value) {
            RustDelayProbe.withRoute(rust.config, tag, { json ->
                runCatching {
                    val core = XrayCore.create(configJson = json, geodataSearchDirectory = assets, vpnService = protector)
                    startSafely(core) { core.start() }
                }.getOrNull()
            }, ::through)?.let { return it }
        }
        // The Go bindings have process-wide state. Never start another Go controller over a live tunnel.
        if (Tunnel.service != null) return null
        return RustDelayProbe.withRoute(config, tag, ::goRoute, ::through)
    }
}
