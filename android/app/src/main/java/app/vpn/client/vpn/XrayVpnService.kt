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
import android.net.ConnectivityManager
import android.net.Network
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
import app.vpn.client.data.NetworkRestrictions
import app.vpn.core.ActiveVpnHost
import app.vpn.core.AdaptivePolling
import app.vpn.core.Json
import app.vpn.core.NetworkChangeGate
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
import kotlinx.coroutines.flow.combine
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
    data class Connected(val serverName: String, val activeHost: String? = serverName, val engine: String = "Go", val goReason: String? = null) : TunnelState
    data class Failed(val message: String, val blocksTraffic: Boolean = false) : TunnelState
}

internal enum class Engine { GO, RUST }

internal data class EngineTrial(val target: Engine, val endsAt: Long? = null) {
    fun started(now: Long) = copy(endsAt = now + 60_000L)
    fun expired(now: Long) = endsAt?.let { now >= it } == true

    companion object {
        fun request(current: Engine, blocked: Boolean): EngineTrial? = when {
            current == Engine.RUST -> EngineTrial(Engine.GO)
            blocked -> null
            else -> EngineTrial(Engine.RUST)
        }
    }
}

object Tunnel {
    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    val state: StateFlow<TunnelState> = _state
    internal fun set(value: TunnelState) { _state.value = value }
    internal val engineTrial = MutableStateFlow<EngineTrial?>(null)

    internal fun tryOtherEngine(): Boolean {
        val current = state.value as? TunnelState.Connected ?: return true
        val engine = if (current.engine == "Rust") Engine.RUST else Engine.GO
        val trial = EngineTrial.request(engine, NetworkRestrictions.requiresGo.value) ?: return false
        engineTrial.compareAndSet(null, trial)
        return true
    }
    @Volatile internal var service: VpnService? = null
    @Volatile internal var activeMeasure: (suspend (ServerNode, RemoteConfig) -> Long?)? = null

    /** Перед вызовом должно быть получено разрешение через VpnService.prepare. */
    fun start(context: Context, node: ServerNode, config: RemoteConfig, nodes: List<ServerNode>) {
        val app = context.applicationContext as VpnApp
        val userBypass = app.store.get(XrayVpnService.KEY_BYPASS)?.let { raw -> runCatching { Json.parse(raw).asList().filterIsInstance<String>() }.getOrNull() }.orEmpty()
        val apps = AppRouting.resolve(config.appsMode, config.appsPackages, userBypass)
        val wire = node.outbound.takeIf { node.protocol in setOf("wireguard","amneziawg") && it.containsKey("ipc") && node.profile == null }
        val effective = if (wire != null) emptyMap() else XrayHardening.apply(XrayConfigBuilder.build(config.raw, node.outbound, node.profile))
        val automatic = ActiveVpnHost.isAutomatic(node.name)
        val targets = if (automatic) ActiveVpnHost.targets(effective, nodes) else emptyMap()
        val session = linkedMapOf<String, Any?>(
            "name" to node.name,
            "wire" to wire,
            "wireEngine" to if (node.protocol == "amneziawg") "AmneziaWG" else "WireGuard",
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
        (context.applicationContext as VpnApp).store.put(HomeVpnControls.WAS_ON, null)
        context.startService(Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_STOP))
    }
}

class XrayVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycle = Mutex()
    private var wireRunning = false
    private var tun: ParcelFileDescriptor? = null
    private var hostMonitor: Job? = null
    private var engineMonitor: Job? = null
    private var controller: CoreController? = null
    private var rust: XrayCore? = null
    private var networkWatch: ConnectivityManager.NetworkCallback? = null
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
        Tunnel.service = this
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
        (application as VpnApp).store.put(HomeVpnControls.WAS_ON, null)
        scope.launch { lifecycle.withLock { teardown() }; finish(TunnelState.Disconnected) }
    }

    override fun onDestroy() {
        destroyed = true
        if (Tunnel.service === this) Tunnel.service = null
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
            val wire = session["wire"].asObj()
            if (wire.isNotEmpty()) {
                val builder = Builder().setSession(name).setMtu(wire.int("mtu",1280))
                wire.strings("addresses").forEach { builder.addAddress(it.substringBefore('/'), it.substringAfter('/').toInt()) }
                wire.strings("routes").forEach { builder.addRoute(it.substringBefore('/'), it.substringAfter('/').toInt()) }
                wire.strings("dns").filter { IP_ADDRESS.matches(it) }.ifEmpty { session.strings("dns").filter { IP_ADDRESS.matches(it) } }
                    .forEach { builder.addDnsServer(it) }
                val next = establishForApps(builder, session) ?: error("Android не создал VPN-интерфейс.")
                tun?.close()
                tun = next
                val ipc = wire.str("ipc").lineSequence().joinToString("\n") { line ->
                    if (!line.startsWith("endpoint=")) line else {
                        val endpoint = line.substringAfter('=')
                        val host = endpoint.substringBeforeLast(':').removeSurrounding("[","]")
                        val ip = java.net.InetAddress.getByName(host).hostAddress ?: error("Нет адреса сервера.")
                        "endpoint=" + (if (':' in ip) "[$ip]" else ip) + ":" + endpoint.substringAfterLast(':')
                    }
                }
                Libv2ray.startWire(next.fd.toLong(), ipc)
                wireRunning = true
                val engineName = session.str("wireEngine")
                (application as VpnApp).store.put(HomeVpnControls.WAS_ON, "true")
                Tunnel.set(TunnelState.Connected(name, name, engineName))
                startInForeground("$name · $engineName")
                return
            }
            val assets = CoreAssets.prepare(this)
            val config = session["xray"].asObj()
            val targets = session["hostTargets"].asObj().mapNotNull { (tag, label) ->
                (label as? String)?.let { tag to it }
            }.toMap()
            val monitoredConfig = if (targets.isEmpty()) config else config + ("stats" to emptyMap<String, Any?>())
            val mtu = session.int("mtu", 1500)
            val probeUrl = session.str("probeUrl", "https://www.gstatic.com/generate_204")
            val fallbackHost = session.str("hostName", name).takeIf { targets.isEmpty() }
            val adapted = RustProfile(config)
            val rustConfig = Json.write(RouteProbe.rustObservers(adapted.config, probeUrl))
            val goConfig = Json.write(monitoredConfig)
            val goEnvironment = lazy { Libv2ray.initCoreEnv(assets.absolutePath, "") }
            val primaryTag = adapted.primaryTag.orEmpty()

            var incompatible = false
            var rustError: String? = null
            fun createRust(fd: Int?, probe: XrayStartupProbeOptions?): XrayCore? {
                if (destroyed || incompatible || NetworkRestrictions.requiresGo.value) return null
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
                    rustError = it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName
                    incompatible = true
                    null
                }
            }

            fun rustReachable(tag: String): Boolean {
                if (tag.isBlank()) return false
                val primary = RouteProbe.preferredUrl(probeUrl)
                fun reachable(url: String, timeout: Long): Boolean {
                    val probe = createRust(null, XrayStartupProbeOptions(url, timeout, tag)) ?: return false
                    return probe.use { runCatching { it.preflightStartupProbe() }.isSuccess } && !destroyed
                }
                return reachable(primary, PROBE_TIMEOUT) || reachable(RouteProbe.fallback(primary), PROBE_TIMEOUT)
            }

            fun measureRust(core: XrayCore, tag: String, url: String, confirmLatency: Boolean = false): Long? =
                RouteProbe.measure(RouteProbe.preferredUrl(url), confirmLatency) { target, timeout ->
                    runCatching { core.probeOutboundUrl(target, timeout, tag).delayMs }.getOrNull()
                }

            val goRequiredAtStart = NetworkRestrictions.requiresGo.value
            // У профиля с балансировщиком первый outbound не обязан быть доступен:
            // стартовая проба через него ложно объявляла Rust недоступным и уводила на Go.
            val rustReady = !goRequiredAtStart && (adapted.hasBalancer || rustReachable(primaryTag))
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
                goEnvironment.value
                val core = controller ?: Libv2ray.newCoreController(callback).also { controller = it }
                try {
                    core.startLoop(goConfig, descriptor.fd)
                } catch (_: Exception) {
                    throw IllegalStateException("Не удалось запустить ядро Go для выбранного сервера.")
                }
            }

            fun startRust(candidate: XrayCore): Boolean {
                if (!destroyed && !NetworkRestrictions.requiresGo.value) {
                    try {
                        candidate.start()
                        rust = candidate
                        watchNetworkChanges(candidate)
                        return true
                    } catch (error: Exception) {
                        rustError = error.message?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName
                    }
                }
                candidate.close()
                return false
            }

            var goReason = when {
                goRequiredAtStart -> "Обнаружена БС. После снятия ограничений приложение проверит Rust."
                incompatible -> "Rust не поддерживает конфигурацию этого сервера."
                !rustReady -> "Проверка соединения через Rust не прошла."
                else -> "Не удалось запустить Rust для этой конфигурации."
            }
            fun reportEngine() {
                if (destroyed) return
                val engine = if (rust != null) "Rust" else "Go"
                fun measureWithGo(config: Map<String, Any?>, url: String): Long? {
                    if (runCatching { goEnvironment.value }.isFailure) return null
                    val json = Json.write(config)
                    return RouteProbe.measure(RouteProbe.preferredUrl(url), false) { target, _ ->
                        runCatching { Libv2ray.measureOutboundDelay(json, target, 0) }.getOrNull()?.takeIf { it >= 0 }
                    }
                }
                Tunnel.activeMeasure = if (rust != null) { node, remote ->
                    val delayConfig = PingConfig.forDelay(remote.raw, node.outbound, node.profile)
                    val selected = Tunnel.state.value as? TunnelState.Connected
                    val profile = if (targets.isNotEmpty() && node.name == name && ActiveVpnHost.isAutomatic(node.name)) {
                        adapted
                    } else RustProfile(delayConfig)
                    val tag = if (profile === adapted) {
                        targets.entries.firstOrNull { it.value == selected?.activeHost }?.key ?: primaryTag
                    } else profile.primaryTag
                    val measurement = tag?.let { route ->
                        runCatching {
                            RustDelayProbe.measure(profile.config - setOf("observatory", "burstObservatory"), route, remote.pingUrl) { json ->
                                if (NetworkRestrictions.requiresGo.value || destroyed) return@measure null
                                XrayCore.create(configJson = json, vpnService = this, geodataSearchDirectory = assets)
                                    .let { probe ->
                                        try {
                                            probe.start()
                                            probe
                                        } catch (e: Exception) {
                                            runCatching { probe.close() }
                                            throw e
                                        }
                                    }
                            }
                        }.getOrNull()
                    }
                    if (measurement == null) measureWithGo(delayConfig, remote.pingUrl) else measurement.delayMs
                } else { node, remote ->
                    val routed = lifecycle.withLock {
                        val current = controller?.takeIf { it.isRunning } ?: return@withLock null
                        val selection = Tunnel.state.value as? TunnelState.Connected ?: return@withLock null
                        // A routed Go probe may pick a different member of the automatic group.
                        if (node.name != selection.serverName) return@withLock null
                        Result.success(RouteProbe.measure(RouteProbe.preferredUrl(remote.pingUrl), false) { url, _ ->
                            runCatching { current.measureDelay(url, 0) }.getOrNull()?.takeIf { it >= 0 }
                        })
                    }
                    if (routed != null) routed.getOrNull()
                    else measureWithGo(PingConfig.forDelay(remote.raw, node.outbound, node.profile), remote.pingUrl)
                }
                (application as VpnApp).store.put(HomeVpnControls.WAS_ON, "true")
                Tunnel.set(TunnelState.Connected(name, fallbackHost, engine, goReason.takeIf { engine == "Go" }))
                startInForeground("$name · Авто ($engine)")
            }

            val rustStarted = rustReady && runCatching {
                createRust(interfaceFor(useRust = true, replace = true).fd, null)?.let(::startRust) == true
            }.getOrDefault(false)
            if (!rustStarted) {
                if (rustReady && !goRequiredAtStart) {
                    goReason = rustError?.let { "Не удалось запустить Rust: $it" }
                        ?: "Не удалось запустить Rust для этой конфигурации."
                }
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
                val tunHealth = RustTunHealth()
                var rustSince = SystemClock.elapsedRealtime()
                var quiet = false
                var wasInteractive = power.isInteractive
                var goRequired = goRequiredAtStart
                var observedTrial: EngineTrial? = null
                var automaticRustRetry = true

                fun switchToGo(reason: String) {
                    goReason = reason
                    stopNetworkWatch()
                    rust?.close()
                    rust = null
                    startGo()
                    reportEngine()
                    failedProbes = 0
                }

                fun tryRust(): Boolean {
                    if (incompatible || NetworkRestrictions.requiresGo.value) return false
                    val activeHost = (Tunnel.state.value as? TunnelState.Connected)?.activeHost
                    val activeTag = targets.entries.firstOrNull { it.value == activeHost }?.key ?: primaryTag
                    val probePassed = adapted.hasBalancer || rustReachable(activeTag)
                    if (!probePassed || NetworkRestrictions.requiresGo.value) {
                        val reason = when {
                            NetworkRestrictions.requiresGo.value -> "Обнаружена БС."
                            incompatible -> "Конфигурация несовместима с Rust."
                            else -> "Повторная проверка связи через Rust не прошла."
                        }
                        val connected = Tunnel.state.value as? TunnelState.Connected
                        if (connected?.engine == "Go") Tunnel.set(connected.copy(goReason = reason))
                        return false
                    }
                    controller?.stopLoop()
                    val restarted = runCatching {
                        createRust(interfaceFor(useRust = true).fd, null)?.let(::startRust) == true
                    }.getOrDefault(false)
                    if (restarted) {
                        lastReceived = 0
                        lastInbound = 0
                        tunHealth.reset()
                        rustSince = SystemClock.elapsedRealtime()
                    } else {
                        goReason = "Повторный запуск Rust не удался."
                        startGo()
                    }
                    reportEngine()
                    return restarted
                }

                while (isActive) {
                    val interactive = power.isInteractive
                    val interval = AdaptivePolling.intervalMs(
                        interactive = interactive,
                        quiet = quiet,
                        powerSave = power.isPowerSaveMode,
                        notificationsHidden = notificationsHidden(),
                        hasRust = rust != null,
                        hasReplies = tunHealth.hasReplies,
                        confirming = tunHealth.confirming,
                        failedProbes = failedProbes,
                        wasInteractive = wasInteractive,
                    )
                    wasInteractive = interactive
                    val screen = screenChanges.value
                    val untilTrialEnds = observedTrial?.endsAt?.let {
                        (it - SystemClock.elapsedRealtime()).coerceAtLeast(1)
                    }
                    withTimeoutOrNull(minOf(interval, untilTrialEnds ?: interval)) {
                        combine(screenChanges, NetworkRestrictions.requiresGo, Tunnel.engineTrial) { revision, blocked, trial ->
                            revision != screen || blocked != goRequired || trial != observedTrial ||
                                (trial != null && trial.endsAt == null)
                        }.first { it }
                    }
                    lifecycle.withLock {
                        if (destroyed || Tunnel.state.value !is TunnelState.Connected) return@withLock
                        try {
                            val blocked = NetworkRestrictions.requiresGo.value
                            val restrictionsCleared = goRequired && !blocked
                            goRequired = blocked
                            val trial = Tunnel.engineTrial.value
                            val trialEnded = trial?.expired(SystemClock.elapsedRealtime()) == true
                            val rustBlocked = blocked && trial?.target == Engine.RUST
                            if (trialEnded || rustBlocked) Tunnel.engineTrial.compareAndSet(trial, null)
                            if (restrictionsCleared || trialEnded) retryDelay = RETRY_INTERVAL
                            val current = rust
                            val pending = trial?.takeIf { it.endsAt == null && !rustBlocked }
                            when {
                                pending?.target == Engine.GO -> {
                                    if (current != null) switchToGo("Пробное переключение на одну минуту.")
                                    Tunnel.engineTrial.compareAndSet(pending, pending.started(SystemClock.elapsedRealtime()))
                                }
                                pending?.target == Engine.RUST -> {
                                    val started = current != null || tryRust()
                                    Tunnel.engineTrial.compareAndSet(pending,
                                        if (started) pending.started(SystemClock.elapsedRealtime()) else null)
                                    if (!started) nextRustTrial = SystemClock.elapsedRealtime() + retryDelay
                                }
                                current != null && blocked -> switchToGo("Обнаружена БС. При снятии ограничений проверим Rust.")
                                current != null -> {
                                    val stats = runCatching(current::stats).getOrNull()
                                    val fdStopped = stats == null || stats.tunFdReadLoopExits > 0 || stats.tunFdWriteLoopExits > 0
                                    val received = stats?.downlinkBytes ?: 0L
                                    val inbound = stats?.inboundPackets ?: 0L
                                    quiet = received == lastReceived && inbound == lastInbound
                                    // Traffic already proves the data path. Only probe when the interface has outbound traffic but no replies.
                                    val suspicious = !fdStopped && received == lastReceived && (inbound > lastInbound || failedProbes > 0)
                                    val tunStalled = tunHealth.sample(inbound, received)
                                    lastReceived = received
                                    lastInbound = inbound
                                    val activeHost = (Tunnel.state.value as? TunnelState.Connected)?.activeHost
                                    val tag = activeHost?.let { label -> targets.entries.firstOrNull { it.value == label }?.key } ?: primaryTag
                                    // Для автопрофиля без известного активного узла не валим проверку по первому outbound:
                                    // его недоступность ничего не говорит о балансировщике.
                                    val missed = suspicious && !(adapted.hasBalancer && activeHost == null) &&
                                        measureRust(current, tag, probeUrl) == null
                                    failedProbes = if (missed) failedProbes + 1 else 0
                                    if (fdStopped || tunStalled || failedProbes >= 2) {
                                        val now = SystemClock.elapsedRealtime()
                                        retryDelay = if (now - rustSince < 5 * 60_000L) {
                                            (retryDelay * 2).coerceAtMost(15 * 60_000L)
                                        } else RETRY_INTERVAL
                                        if (tunStalled) automaticRustRetry = false
                                        switchToGo(when {
                                            fdStopped -> "Туннель Rust остановился."
                                            tunStalled -> "Приложения отправляют пакеты, но туннель Rust не получает ответы."
                                            else -> "Rust дважды не ответил на проверку связи."
                                        })
                                        if (trial?.target == Engine.RUST) Tunnel.engineTrial.compareAndSet(trial, null)
                                        nextRustTrial = now + retryDelay
                                    }
                                }
                                controller?.isRunning != true -> failConnection("Ядра VPN остановились.")
                                !blocked && automaticRustRetry && !incompatible && Tunnel.engineTrial.value?.target != Engine.GO &&
                                    (restrictionsCleared || trialEnded || SystemClock.elapsedRealtime() >= nextRustTrial) -> {
                                    quiet = true
                                    if (!tryRust()) {
                                        retryDelay = (retryDelay * 2).coerceAtMost(15 * 60_000L)
                                        nextRustTrial = SystemClock.elapsedRealtime() + retryDelay
                                    }
                                }
                            }
                            observedTrial = Tunnel.engineTrial.value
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
            (application as VpnApp).store.put(HomeVpnControls.WAS_ON, null)
            Tunnel.set(TunnelState.Failed(message, blocksTraffic = true))
            startInForeground("VPN недоступен. Трафик заблокирован.")
        } else {
            finish(TunnelState.Failed(message))
        }
    }

    private fun stopEngines() {
        Tunnel.engineTrial.value = null
        hostMonitor?.cancel()
        hostMonitor = null
        engineMonitor?.cancel()
        engineMonitor = null
        Tunnel.activeMeasure = null
        if (wireRunning) {
            Libv2ray.stopWire()
            wireRunning = false
        }
        stopNetworkWatch()
        runCatching { rust?.close() }
        rust = null
        runCatching { controller?.stopLoop() }
    }

    /** Смена сети (Wi-Fi ↔ мобильная): просим Rust-ядро перенести Hysteria/WireGuard на новую
     *  сеть и сбросить пул соединений и DNS старой сети (xray-rust 0.13.0, ABI 1.20). Без этого
     *  после переключения сети туннель мог не отвечать до перезапуска. */
    private fun watchNetworkChanges(core: XrayCore) {
        stopNetworkWatch()
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        val gate = NetworkChangeGate()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (gate.onAvailable(network.networkHandle)) notifyNetworkChanged(core)
            }

            override fun onLost(network: Network) {
                gate.onLost(network.networkHandle)
            }
        }
        if (runCatching { manager.registerDefaultNetworkCallback(callback) }.isFailure) return
        networkWatch = callback
    }

    private fun notifyNetworkChanged(core: XrayCore) {
        if (destroyed || rust !== core) return
        scope.launch { runCatching { core.networkChanged() } }
    }

    private fun stopNetworkWatch() {
        networkWatch?.let { callback ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
        }
        networkWatch = null
    }

    private fun teardown() {
        stopEngines()
        runCatching { tun?.close() }
        tun = null
    }

    private fun finish(state: TunnelState) {
        (application as VpnApp).store.put(HomeVpnControls.WAS_ON, null)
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

        return establishForApps(builder, session)
    }

    private fun establishForApps(builder: Builder, session: Map<String, Any?>): ParcelFileDescriptor? {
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

    private fun notificationsHidden(): Boolean {
        val manager = getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return true
        return manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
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
        private const val RETRY_INTERVAL = 120_000L
        private val IP_ADDRESS = Regex("^[0-9a-fA-F:.]+$")
    }
}
