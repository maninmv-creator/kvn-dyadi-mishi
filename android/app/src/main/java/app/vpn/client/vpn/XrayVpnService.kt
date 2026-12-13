package app.vpn.client.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.vpn.client.MainActivity
import app.vpn.client.R
import app.vpn.client.VpnApp
import app.vpn.core.ActiveVpnHost
import app.vpn.core.Json
import app.vpn.core.PingConfig
import app.vpn.core.AppRouting
import app.vpn.core.XrayConfigBuilder
import app.vpn.core.XrayHardening
import app.vpn.core.ServerNode
import app.vpn.core.RemoteConfig
import app.vpn.core.asObj
import app.vpn.core.asList
import app.vpn.core.int
import app.vpn.core.str
import app.vpn.core.strings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import org.xrayrust.mobile.XrayCore
import org.xrayrust.mobile.XrayStartupProbeOptions
import org.xrayrust.mobile.XrayTunFileDescriptor
import org.xrayrust.mobile.XrayTunInterface
import org.xrayrust.mobile.XrayTunRuntimeProfile

sealed interface TunnelState {
    data object Disconnected : TunnelState
    data object Connecting : TunnelState
    data class Connected(val serverName: String, val activeHost: String? = serverName, val engine: String = "Go") : TunnelState
    data class Failed(val message: String, val blocksTraffic: Boolean = false) : TunnelState
}

object Tunnel {
    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    val state: StateFlow<TunnelState> = _state
    internal fun set(value: TunnelState) { _state.value = value }
    @Volatile internal var activeMeasure: (suspend (ServerNode, RemoteConfig) -> Long?)? = null

    /** Перед вызовом должно быть получено разрешение через VpnService.prepare. */
    fun start(context: Context, node: ServerNode, config: RemoteConfig, nodes: List<ServerNode>) {
        val app = context.applicationContext as VpnApp
        val userBypass = app.store.get(XrayVpnService.KEY_BYPASS)?.let { raw -> runCatching { Json.parse(raw).asList().filterIsInstance<String>() }.getOrNull() }.orEmpty()
        val apps = AppRouting.resolve(config.appsMode, config.appsPackages, userBypass)
        val effective = XrayHardening.apply(XrayConfigBuilder.build(config.raw, node.outbound, node.profile))
        val automatic = ActiveVpnHost.isAutomatic(node.name)
        val targets = if (automatic) ActiveVpnHost.targets(effective, nodes) else emptyMap()
        val session = linkedMapOf<String, Any?>(
            "name" to node.name,
            "hostTargets" to targets,
            "hostName" to if (automatic) ActiveVpnHost.nameFor(node.outbound, nodes) ?: "Название недоступно" else node.name,
            "xray" to effective,
            "probeUrl" to config.pingUrl,
            "mtu" to config.tunMtu.toLong(),
            "dns" to config.dnsServers,
            "appsMode" to apps.first,
            "appsPackages" to apps.second,
        )
        app.store.put(XrayVpnService.KEY_SESSION, Json.write(session))
        _state.value = TunnelState.Connecting
        ContextCompat.startForegroundService(context, Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_START))
    }

    fun stop(context: Context) {
        context.startService(Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_STOP))
    }
}

class XrayVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycle = Mutex()
    private var tun: ParcelFileDescriptor? = null
    private var hostMonitor: Job? = null
    private var engineMonitor: Job? = null
    private var controller: CoreController? = null
    private var rust: XrayCore? = null
    private var rustDns = false
    private val screenChanges = MutableStateFlow(0)
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val screenEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenChanges.update { it + 1 }
        }
    }
    @Volatile private var destroyed = false

    private val callback = object : CoreCallbackHandler {
        override fun startup(): Long = 0
        override fun shutdown(): Long = 0
        override fun onEmitStatus(code: Long, message: String?): Long = 0
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        ContextCompat.registerReceiver(this, screenEvents, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        // Android требует вызвать startForeground сразу, в том числе при запуске только ради остановки.
        startInForeground(getString(R.string.app_name))
        if (intent?.action == ACTION_STOP) {
            scope.launch { lifecycle.withLock { teardown() }; finish(TunnelState.Disconnected) }
        } else {
            scope.launch { lifecycle.withLock { startTunnel() } }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        scope.launch { lifecycle.withLock { teardown() }; finish(TunnelState.Disconnected) }
    }

    override fun onDestroy() {
        destroyed = true
        unregisterReceiver(screenEvents)
        if (Tunnel.state.value !is TunnelState.Failed) Tunnel.set(TunnelState.Disconnected)
        scope.launch {
            lifecycle.withLock { teardown() }
            scope.cancel()
        }
        super.onDestroy()
    }

    private fun startTunnel() {
        if (destroyed) return
        try {
            stopEngines()
            val raw = (application as VpnApp).store.get(KEY_SESSION) ?: throw IllegalStateException("Сервер не выбран. Откройте приложение.")
            val session = Json.parse(raw).asObj()
            val name = session.str("name")
            startInForeground(name)
            val assets = prepareAssets()
            val config = session["xray"].asObj()
            val targets = session["hostTargets"].asObj().mapNotNull { (tag, label) ->
                (label as? String)?.let { tag to it }
            }.toMap()
            val monitoredConfig = if (targets.isEmpty()) config else config + ("stats" to emptyMap<String, Any?>())
            val mtu = session.int("mtu", 1500)
            val probeUrl = session.str("probeUrl", "https://www.gstatic.com/generate_204")
            val fallbackHost = session.str("hostName", name).takeIf { targets.isEmpty() }
            val adapted = RustProfile(config)
            val rustConfig = Json.write(adapted.config)
            val goConfig = Json.write(monitoredConfig)
            val primaryTag = adapted.primaryTag.orEmpty()

            var incompatible = false
            fun createRust(fd: Int?, probe: XrayStartupProbeOptions?): XrayCore? {
                if (destroyed || incompatible) return null
                return runCatching {
                    XrayCore.create(
                        configJson = rustConfig,
                        vpnService = this,
                        tunFileDescriptor = fd?.let { XrayTunFileDescriptor(it) },
                        tunRuntimeProfile = XrayTunRuntimeProfile.Mobile,
                        startupProbe = probe,
                        geodataSearchDirectory = assets,
                        tunMtu = mtu,
                    )
                }.getOrElse {
                    incompatible = true
                    null
                }
            }

            fun rustReachable(tag: String): Boolean {
                if (tag.isBlank()) return false
                val options = XrayStartupProbeOptions(probeUrl, PROBE_TIMEOUT, tag)
                val probe = createRust(null, options) ?: return false
                return probe.use { runCatching { it.preflightStartupProbe() }.isSuccess } && !destroyed
            }

            val rustReady = rustReachable(primaryTag)
            if (destroyed) return
            fun interfaceFor(useRust: Boolean, replace: Boolean = false): ParcelFileDescriptor {
                val anchor = useRust && adapted.usesManagedDns
                val previous = tun
                if (!replace && previous != null && rustDns == anchor) return previous
                val next = buildInterface(session, anchor)
                    ?: throw IllegalStateException("Не удалось открыть интерфейс VPN. Проверьте разрешение и повторите.")
                tun = next
                rustDns = anchor
                runCatching { previous?.close() }
                return next
            }

            fun startGo(replace: Boolean = false) {
                val descriptor = interfaceFor(useRust = false, replace = replace)
                Libv2ray.initCoreEnv(assets.absolutePath, "")
                val core = controller ?: Libv2ray.newCoreController(callback).also { controller = it }
                core.startLoop(goConfig, descriptor.fd)
            }

            fun startRust(candidate: XrayCore): Boolean {
                if (!destroyed && runCatching { candidate.start() }.isSuccess) {
                    rust = candidate
                    return true
                }
                candidate.close()
                return false
            }

            fun reportEngine() {
                if (destroyed) return
                val engine = if (rust != null) "Rust" else "Go"
                Tunnel.activeMeasure = if (rust != null) { node, remote ->
                    val live = lifecycle.withLock {
                        val current = rust ?: return@withLock null
                        val selection = Tunnel.state.value as? TunnelState.Connected ?: return@withLock null
                        val tag = when {
                            targets.isNotEmpty() && ActiveVpnHost.isAutomatic(node.name) ->
                                targets.entries.firstOrNull { it.value == selection.activeHost }?.key ?: primaryTag
                            targets.entries.count { it.value == node.name } == 1 ->
                                targets.entries.first { it.value == node.name }.key
                            targets.isEmpty() && node.name == name -> primaryTag
                            else -> null
                        } ?: return@withLock null
                        true to runCatching {
                            current.probeOutboundUrl(remote.pingUrl, PROBE_TIMEOUT, tag).delayMs
                        }.getOrNull()
                    }
                    if (live != null) live.second else {
                        val isolated = RustProfile(PingConfig.forDelay(remote.raw, node.outbound, node.profile))
                        runCatching {
                            XrayCore.create(
                                configJson = Json.write(isolated.config),
                                vpnService = this,
                                geodataSearchDirectory = assets,
                            ).use { probe ->
                                probe.start()
                                probe.probeOutboundUrl(remote.pingUrl, PROBE_TIMEOUT, isolated.primaryTag).delayMs
                            }
                        }.getOrNull()
                    }
                } else { node, remote ->
                    val routed = lifecycle.withLock {
                        val current = controller?.takeIf { it.isRunning } ?: return@withLock null
                        val selection = Tunnel.state.value as? TunnelState.Connected ?: return@withLock null
                        if (node.name != selection.serverName && node.name != selection.activeHost) return@withLock null
                        Result.success(runCatching { current.measureDelay(remote.pingUrl) }.getOrNull()?.takeIf { it >= 0 })
                    }
                    if (routed != null) routed.getOrNull() else runCatching {
                        Libv2ray.measureOutboundDelay(Json.write(PingConfig.forDelay(remote.raw, node.outbound, node.profile)), remote.pingUrl)
                    }.getOrNull()?.takeIf { it >= 0 }
                }
                Tunnel.set(TunnelState.Connected(name, fallbackHost, engine))
                startInForeground("$name · Авто ($engine)")
            }

            val rustStarted = rustReady && runCatching {
                createRust(interfaceFor(useRust = true, replace = true).fd, null)?.let(::startRust) == true
            }.getOrDefault(false)
            if (!rustStarted) {
                startGo(replace = !rustReady)
            }
            reportEngine()
            if (targets.isNotEmpty()) {
                hostMonitor = scope.launch {
                    (application as VpnApp).newsForeground.collectLatest { foreground ->
                        while (isActive) {
                            lifecycle.withLock {
                                val current = Tunnel.state.value as? TunnelState.Connected ?: return@withLock
                                val rustCore = rust
                                val host = if (rustCore != null) {
                                    runCatching {
                                        rustCore.connectionSnapshot().connections
                                            .filter { it.outboundTag in targets }
                                            .maxByOrNull { it.startedUnixMs }?.outboundTag?.let(targets::get)
                                    }.getOrNull()
                                } else {
                                    controller?.let { ActiveVpnHost.latest(targets, it::lastRouteAt) }
                                }
                                if (host != null && host != current.activeHost) Tunnel.set(current.copy(activeHost = host))
                            }
                            awaitScreenChange(if (foreground && power.isInteractive) 2_000 else if (power.isInteractive) 30_000 else 15 * 60_000L)
                        }
                    }
                }
            }
            engineMonitor = scope.launch {
                var failedProbes = 0
                var retryDelay = RETRY_INTERVAL
                var nextRustTrial = SystemClock.elapsedRealtime() + retryDelay
                var lastReceived = 0L
                var lastInbound = 0L
                var rustSince = SystemClock.elapsedRealtime()
                var quiet = false
                var wasInteractive = power.isInteractive
                while (isActive) {
                    val interactive = power.isInteractive
                    val interval = when {
                        failedProbes == 1 -> CONFIRM_INTERVAL
                        interactive -> CHECK_INTERVAL
                        wasInteractive -> 15_000L
                        quiet -> 15 * 60_000L
                        else -> 5 * 60_000L
                    }
                    wasInteractive = interactive
                    awaitScreenChange(interval)
                    lifecycle.withLock {
                        if (destroyed || Tunnel.state.value !is TunnelState.Connected) return@withLock
                        try {
                            val current = rust
                            if (current != null) {
                                val stats = runCatching(current::stats).getOrNull()
                                val fdStopped = stats == null || stats.tunFdReadLoopExits > 0 || stats.tunFdWriteLoopExits > 0
                                val received = stats?.downlinkBytes ?: 0L
                                val inbound = stats?.inboundPackets ?: 0L
                                quiet = received == lastReceived && inbound == lastInbound
                                // Traffic already proves the data path. Only probe when the interface has outbound traffic but no replies.
                                val suspicious = !fdStopped && received == lastReceived && (inbound > lastInbound || failedProbes > 0)
                                lastReceived = received
                                lastInbound = inbound
                                val tag = (Tunnel.state.value as? TunnelState.Connected)?.activeHost
                                    ?.let { label -> targets.entries.firstOrNull { it.value == label }?.key } ?: primaryTag
                                val missed = suspicious && runCatching {
                                    !current.probeOutboundUrl(probeUrl, PROBE_TIMEOUT, tag).isReachable
                                }.getOrDefault(true)
                                failedProbes = if (missed) failedProbes + 1 else 0
                                if (fdStopped || failedProbes >= 2) {
                                    val now = SystemClock.elapsedRealtime()
                                    retryDelay = if (now - rustSince < 5 * 60_000L) {
                                        (retryDelay * 2).coerceAtMost(15 * 60_000L)
                                    } else RETRY_INTERVAL
                                    current.close()
                                    rust = null
                                    startGo()
                                    reportEngine()
                                    failedProbes = 0
                                    nextRustTrial = now + retryDelay
                                }
                            } else if (controller?.isRunning != true) {
                                failConnection("Ядра VPN остановились.")
                            } else if (!incompatible && SystemClock.elapsedRealtime() >= nextRustTrial) {
                                val activeHost = (Tunnel.state.value as? TunnelState.Connected)?.activeHost
                                val activeTag = targets.entries.firstOrNull { it.value == activeHost }?.key ?: primaryTag
                                quiet = true
                                if (rustReachable(activeTag)) {
                                    try {
                                        controller?.stopLoop()
                                    } catch (_: Exception) {
                                        throw IllegalStateException("Не удалось остановить резервное ядро.")
                                    }
                                    val restarted = runCatching {
                                        createRust(interfaceFor(useRust = true).fd, null)?.let(::startRust) == true
                                    }.getOrDefault(false)
                                    if (restarted) {
                                        lastReceived = 0
                                        lastInbound = 0
                                        rustSince = SystemClock.elapsedRealtime()
                                    } else {
                                        startGo()
                                    }
                                    reportEngine()
                                }
                                if (rust == null) {
                                    retryDelay = (retryDelay * 2).coerceAtMost(15 * 60_000L)
                                    nextRustTrial = SystemClock.elapsedRealtime() + retryDelay
                                }
                            }
                        } catch (_: Exception) {
                            failConnection("Не удалось восстановить VPN.")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failConnection(e.message ?: "Не удалось подключиться.")
        }
    }

    private suspend fun awaitScreenChange(interval: Long) {
        val revision = screenChanges.value
        withTimeoutOrNull(interval) { screenChanges.first { it != revision } }
    }

    private fun failConnection(message: String) {
        stopEngines()
        if (tun != null && !destroyed) {
            Tunnel.set(TunnelState.Failed(message, blocksTraffic = true))
            startInForeground("VPN недоступен. Трафик заблокирован.")
        } else {
            finish(TunnelState.Failed(message))
        }
    }

    private fun stopEngines() {
        hostMonitor?.cancel()
        hostMonitor = null
        engineMonitor?.cancel()
        engineMonitor = null
        Tunnel.activeMeasure = null
        runCatching { rust?.close() }
        rust = null
        runCatching { controller?.stopLoop() }
    }

    private fun teardown() {
        stopEngines()
        runCatching { tun?.close() }
        tun = null
    }

    private fun finish(state: TunnelState) {
        Tunnel.set(state)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildInterface(session: Map<String, Any?>, rustDnsAnchor: Boolean): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(session.int("mtu", 1500))
            .addAddress("10.10.14.1", 30)
            .addAddress("fd00:10:14::1", 126)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val dns = session.strings("dns").filter { IP_ADDRESS.matches(it) }.ifEmpty { listOf("1.1.1.1") }
        if (rustDnsAnchor) builder.addDnsServer(XrayTunInterface.DNS_ANCHOR)
        else dns.forEach { builder.addDnsServer(it) }

        // Трафик самого приложения идёт мимо туннеля, иначе ядро зациклится на себе.
        val packages = session.strings("appsPackages").filter { it != packageName }
        when (session.str("appsMode", "all")) {
            "include" -> {
                val added = packages.count { addApp { builder.addAllowedApplication(it) } }
                if (added == 0) throw IllegalStateException("На устройстве нет приложений из списка для VPN.")
            }
            "exclude" -> {
                packages.forEach { p -> addApp { builder.addDisallowedApplication(p) } }
                builder.addDisallowedApplication(packageName)
            }
            else -> builder.addDisallowedApplication(packageName)
        }
        return builder.establish()
    }

    private inline fun addApp(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** Ядру нужны обычные файлы geoip.dat и geosite.dat. Копируем их при первом запуске и после обновления. */
    private fun prepareAssets(): File {
        val dir = File(filesDir, "xray").apply { mkdirs() }
        val stamp = File(dir, ".stamp")
        val version = packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString()
        if (stamp.takeIf { it.exists() }?.readText() != version) {
            for (name in listOf("geoip.dat", "geosite.dat")) {
                val target = File(dir, "$name.tmp")
                assets.open(name).use { input -> target.outputStream().use { input.copyTo(it) } }
                if (!target.renameTo(File(dir, name))) throw IllegalStateException("Не удалось подготовить файлы маршрутизации.")
            }
            stamp.writeText(version)
        }
        return dir
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
    }

    private fun startInForeground(text: String) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_vpn_bear)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    companion object {
        const val ACTION_START = "app.vpn.client.START"
        const val ACTION_STOP = "app.vpn.client.STOP"
        const val KEY_BYPASS = "bypass_apps"
        const val KEY_SESSION = "vpn_session"
        private const val CHANNEL = "vpn"
        private const val NOTIFICATION_ID = 1
        private const val PROBE_TIMEOUT = 4_000L
        private const val CHECK_INTERVAL = 90_000L
        private const val RETRY_INTERVAL = 120_000L
        private const val CONFIRM_INTERVAL = 8_000L
        private val IP_ADDRESS = Regex("^[0-9a-fA-F:.]+$")
    }
}
