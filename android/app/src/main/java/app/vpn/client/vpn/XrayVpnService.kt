package app.vpn.client.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.vpn.client.MainActivity
import app.vpn.client.R
import app.vpn.client.VpnApp
import app.vpn.core.ActiveVpnHost
import app.vpn.core.Json
import app.vpn.core.AppRouting
import app.vpn.core.XrayConfigBuilder
import app.vpn.core.asList
import app.vpn.core.XrayHardening
import app.vpn.core.ServerNode
import app.vpn.core.RemoteConfig
import app.vpn.core.asObj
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray

sealed interface TunnelState {
    data object Disconnected : TunnelState
    data object Connecting : TunnelState
    data class Connected(val serverName: String, val activeHost: String? = serverName) : TunnelState
    data class Failed(val message: String) : TunnelState
}

object Tunnel {
    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    val state: StateFlow<TunnelState> = _state
    internal fun set(value: TunnelState) { _state.value = value }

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
    private var controller: CoreController? = null

    private val callback = object : CoreCallbackHandler {
        override fun startup(): Long = 0
        override fun shutdown(): Long = 0
        override fun onEmitStatus(code: Long, message: String?): Long = 0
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
        // Если система остановила сервис, туннель всё равно нужно закрыть.
        runCatching { controller?.stopLoop() }
        runCatching { tun?.close() }
        tun = null
        if (Tunnel.state.value !is TunnelState.Failed) Tunnel.set(TunnelState.Disconnected)
        scope.cancel()
        super.onDestroy()
    }

    private fun startTunnel() {
        try {
            teardown()
            val raw = (application as VpnApp).store.get(KEY_SESSION) ?: throw IllegalStateException("Сервер не выбран. Откройте приложение.")
            val session = Json.parse(raw).asObj()
            val name = session.str("name")
            startInForeground(name)
            prepareAssets()
            val descriptor = buildInterface(session) ?: throw IllegalStateException("Нет разрешения на VPN. Откройте приложение и подключитесь снова.")
            tun = descriptor
            val core = controller ?: Libv2ray.newCoreController(callback).also { controller = it }
            val config = session["xray"].asObj()
            val targets = session["hostTargets"].asObj().mapNotNull { (tag, label) ->
                (label as? String)?.let { tag to it }
            }.toMap()
            val monitoredConfig = if (targets.isEmpty()) config else config + ("stats" to emptyMap<String, Any?>())
            core.startLoop(Json.write(monitoredConfig), descriptor.fd)
            Tunnel.set(TunnelState.Connected(name, when {
                targets.isNotEmpty() -> null
                else -> session.str("hostName", name)
            }))
            if (targets.isNotEmpty()) {
                hostMonitor = scope.launch {
                    while (isActive) {
                        lifecycle.withLock {
                            val current = Tunnel.state.value as? TunnelState.Connected
                            if (current != null) {
                                val host = ActiveVpnHost.latest(targets, core::lastRouteAt)
                                if (host != current.activeHost) Tunnel.set(current.copy(activeHost = host))
                            }
                        }
                        delay(2_000)
                    }
                }
            }
        } catch (e: Exception) {
            teardown()
            finish(TunnelState.Failed(e.message ?: "Не удалось подключиться."))
        }
    }

    private fun teardown() {
        hostMonitor?.cancel()
        hostMonitor = null
        runCatching { controller?.stopLoop() }
        runCatching { tun?.close() }
        tun = null
    }

    private fun finish(state: TunnelState) {
        Tunnel.set(state)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildInterface(session: Map<String, Any?>): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(session.int("mtu", 1500))
            .addAddress("10.10.14.1", 30)
            .addAddress("fd00:10:14::1", 126)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val dns = session.strings("dns").filter { IP_ADDRESS.matches(it) }.ifEmpty { listOf("1.1.1.1") }
        dns.forEach { builder.addDnsServer(it) }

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
    private fun prepareAssets() {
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
        Libv2ray.initCoreEnv(dir.absolutePath, "")
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
    }

    private fun startInForeground(text: String) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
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
        private val IP_ADDRESS = Regex("^[0-9a-fA-F:.]+$")
    }
}
