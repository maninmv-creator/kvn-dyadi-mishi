package app.vpn.client.tunnel

import app.vpn.client.data.SecureStore
import app.vpn.client.platform.DesktopPlatform
import app.vpn.core.ActiveVpnHost
import app.vpn.core.DesktopXrayConfig
import app.vpn.core.Json
import app.vpn.core.RemoteConfig
import app.vpn.core.ServerNode
import app.vpn.core.XrayMetrics
import app.vpn.core.asObj
import app.vpn.core.long
import java.io.File
import java.net.ServerSocket
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface TunnelState {
    data object Disconnected : TunnelState
    data object Connecting : TunnelState
    data class Connected(val serverName: String, val activeHost: String? = serverName, val notice: String? = null) : TunnelState
    data class Failed(val message: String) : TunnelState
}

enum class TunnelMode { PROXY, TUN }

class Tunnel(private val store: SecureStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val connectionRequest = AtomicLong()
    private val proxy = createSystemProxy(store)
    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    val state: StateFlow<TunnelState> = _state
    private var process: Process? = null
    private var tunRunning = false
    private var monitor: Job? = null
    @Volatile private var metricsPort: Int? = null
    @Volatile private var hostTargets: Map<String, String> = emptyMap()
    @Volatile private var bypassProcesses: List<String> = emptyList()
    private val delayProbe = DelayProbe({ xray }, { resources }, store.dir)
    private val metricsClient by lazy {
        OkHttpClient.Builder().connectTimeout(500, TimeUnit.MILLISECONDS)
            .callTimeout(800, TimeUnit.MILLISECONDS).proxy(java.net.Proxy.NO_PROXY).build()
    }

    private val resources: File get() = File(System.getProperty("compose.application.resources.dir") ?: error("Нет файлов ядра"))
    /**
     * На Linux/macOS установленный из .deb/.dmg Xray может лежать в системной папке без права
     * на исполнение у пользователя. Тогда один раз копируем его в ~/.config/KVN/bin/xray с chmod +x.
     */
    private val xrayFile: File by lazy {
        val source = File(resources, DesktopPlatform.xrayExecutable)
        if (DesktopPlatform.isWindows) return@lazy source
        if (source.canExecute()) return@lazy source
        if (runCatching { source.setExecutable(true, false) }.getOrDefault(false) && source.canExecute()) return@lazy source
        val folder = File(store.dir, "bin").apply { mkdirs() }
        val copy = File(folder, "xray")
        if (!copy.canExecute() || copy.length() != source.length()) {
            source.inputStream().use { input -> copy.outputStream().use { output -> input.copyTo(output) } }
            copy.setExecutable(true, true)
        }
        copy
    }
    private val xray: File get() = xrayFile
    private val configFile: File get() = File(store.dir, "xray-config.json")
    private val statusFile: File get() = File(store.dir, "tun.status")
    private val stopFile: File get() = File(store.dir, "tun.stop")

    init {
        // Если прошлый запуск завершился аварийно, не оставляем систему с нерабочим прокси.
        runCatching { proxy.restore() }
        Runtime.getRuntime().addShutdownHook(Thread { shutdownNow() })
    }

    private var onlySelected = false

    fun start(node: ServerNode, config: RemoteConfig, mode: TunnelMode, bypass: Collection<String>, nodes: List<ServerNode>, includeOnly: Boolean = false) {
        val request = connectionRequest.incrementAndGet()
        val selectedBypass = bypass.toList()
        _state.value = TunnelState.Connecting
        scope.launch {
            lock.withLock {
                if (connectionRequest.get() != request) return@withLock
                stopLocked()
                if (connectionRequest.get() != request) return@withLock
                bypassProcesses = selectedBypass
                onlySelected = includeOnly && mode == TunnelMode.TUN
                try {
                    val notice = if (mode == TunnelMode.PROXY) startProxy(node, config, nodes) else {
                        startTun(node, config, nodes)
                        null
                    }
                    if (connectionRequest.get() != request) {
                        stopLocked()
                        return@withLock
                    }
                    _state.value = TunnelState.Connected(node.name, when {
                        hostTargets.isNotEmpty() -> null
                        ActiveVpnHost.isAutomatic(node.name) -> ActiveVpnHost.nameFor(node.outbound, nodes) ?: "Название недоступно"
                        else -> node.name
                    }, notice)
                } catch (e: Exception) {
                    stopLocked()
                    if (connectionRequest.get() == request) {
                        _state.value = TunnelState.Failed(e.message ?: "Не удалось подключиться.")
                    }
                }
            }
        }
    }

    fun stop() {
        val request = connectionRequest.incrementAndGet()
        scope.launch {
            lock.withLock {
                if (connectionRequest.get() != request) return@withLock
                stopLocked()
                if (connectionRequest.get() == request) _state.value = TunnelState.Disconnected
            }
        }
    }

    /** Файл настроек ядра всегда включает счётчики трафика на свободном локальном порту. */
    private fun writeConfig(config: Map<String, Any?>, node: ServerNode, nodes: List<ServerNode>) {
        val port = freePort()
        hostTargets = if (ActiveVpnHost.isAutomatic(node.name)) ActiveVpnHost.targets(config, nodes) else emptyMap()
        metricsPort = port
        configFile.writeText(Json.write(DesktopXrayConfig.withMetrics(if (onlySelected) DesktopXrayConfig.forSelected(config, bypassProcesses) else DesktopXrayConfig.withBypass(config, bypassProcesses), port)))
    }

    /** Время GET-запроса через сервер в миллисекундах или null, если он не ответил. */
    fun delay(config: Map<String, Any?>, url: String): Long? = delayProbe.measure(config, url)

    /** Скачано и отправлено ядром с момента запуска, или null, если ядро не ответило. */
    fun traffic(): Pair<Long, Long>? {
        val port = metricsPort ?: return null
        return runCatching {
            val request = Request.Builder().url("http://127.0.0.1:$port/debug/vars").build()
            metricsClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val payload = Json.parse(response.body?.string().orEmpty())
                val targets = hostTargets
                val current = _state.value as? TunnelState.Connected
                if (targets.isNotEmpty() && current != null && metricsPort == port) {
                    val stats = payload.asObj()["stats"].asObj()["outbound"].asObj()
                    val host = ActiveVpnHost.latest(targets) { stats[it].asObj().long("kvnRoute") }
                    if (host != current.activeHost) _state.compareAndSet(current, current.copy(activeHost = host))
                }
                XrayMetrics.totals(payload)
            }
        }.getOrNull()
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    /** Возвращает предупреждение, если системный прокси не удалось включить (локальный прокси при этом работает). */
    private suspend fun startProxy(node: ServerNode, config: RemoteConfig, nodes: List<ServerNode>): String? {
        val http = freePort()
        val socks = freePort()
        writeConfig(DesktopXrayConfig.forProxy(config.raw, node.outbound, http, socks, node.profile), node, nodes)
        val log = File(store.dir, "xray.log")
        val started = ProcessBuilder(xray.path, "run", "-c", configFile.path)
            .apply { environment()["XRAY_LOCATION_ASSET"] = resources.path }
            .redirectErrorStream(true).redirectOutput(log).start()
        process = started
        delay(1000)
        if (!started.isAlive) throw IllegalStateException("Ядро не запустилось. Подробности в файле ${log.path}")
        val enabled = runCatching { proxy.enable(http, socks) }.getOrDefault(false)
        val notice = if (enabled) null else proxy.unavailableMessage(http, socks)
        monitor = scope.launch {
            started.onExit().await()
            lostConnection("Ядро неожиданно остановилось.")
        }
        return notice
    }

    private suspend fun startTun(node: ServerNode, config: RemoteConfig, nodes: List<ServerNode>) {
        writeConfig(DesktopXrayConfig.forTun(config.raw, node.outbound, node.profile), node, nodes)
        statusFile.delete()
        stopFile.delete()
        if (DesktopPlatform.isWindows) launchWindowsTun() else launchUnixTun()
        repeat(60) {
            when (readStatus()) {
                "running" -> {
                    tunRunning = true
                    monitor = scope.launch {
                        while (readStatus() == "running") delay(1000)
                        lostConnection("Ядро неожиданно остановилось.")
                    }
                    return
                }
                "failed" -> throw IllegalStateException("Ядро не запустилось. Подробности в файле ${File(store.dir, "xray.log.err").path}")
            }
            delay(500)
        }
        throw IllegalStateException("Ядро не ответило вовремя. Попробуйте ещё раз.")
    }

    /** Windows: PowerShell RunAs запускает tun-runner.ps1, который поднимает xray.exe с wintun. */
    private fun launchWindowsTun() {
        val quote = { s: String -> "'" + s.replace("'", "''") + "'" }
        val command = "\$ErrorActionPreference='Stop'; Start-Process powershell -Verb RunAs -WindowStyle Hidden -ArgumentList @(" +
            "'-NoProfile','-ExecutionPolicy','Bypass','-File'," +
            quote("\"${File(resources, "tun-runner.ps1").path}\"") + ",'-ConfigPath'," + quote("\"${configFile.path}\"") +
            ",'-StateDir'," + quote("\"${store.dir.path}\"") + ",'-ParentPid','${ProcessHandle.current().pid()}')"
        val encoded = Base64.getEncoder().encodeToString(command.toByteArray(Charsets.UTF_16LE))
        val launcher = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded).redirectErrorStream(true).start()
        launcher.inputStream.readBytes()
        if (launcher.waitFor() != 0) throw IllegalStateException("Для этого режима нужно разрешить запуск от имени администратора.")
    }

    /**
     * Linux/macOS: root-помощник tun-runner.sh запускает xray с TUN-инбаундом.
     * Linux — через pkexec (Polkit), macOS — через osascript с administrator privileges.
     */
    private fun launchUnixTun() {
        val script = File(resources, "tun-runner.sh").also { it.setExecutable(true) }
        val q = { s: String -> "'" + s.replace("'", "'\"'\"'") + "'" }
        val shellCommand = "nohup /bin/bash ${q(script.path)} ${q(configFile.path)} ${q(store.dir.path)} " +
            "${ProcessHandle.current().pid()} ${q(resources.path)} >/dev/null 2>&1 &"
        val (launcher, errorHint, timeout) = if (DesktopPlatform.isMac) {
            val apple = "do shell script \"" + shellCommand.replace("\\", "\\\\").replace("\"", "\\\"") + "\" with administrator privileges"
            Triple(ProcessBuilder("osascript", "-e", apple), "Для этого режима нужно разрешить запуск от имени администратора macOS.", 60L)
        } else {
            Triple(ProcessBuilder("pkexec", "/bin/sh", "-c", shellCommand), "Для этого режима нужны права администратора (pkexec).", 60L)
        }
        val started = runCatching { launcher.redirectErrorStream(true).start() }.getOrNull()
            ?: throw IllegalStateException(errorHint)
        val output = runCatching { started.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        if (!started.waitFor(timeout, TimeUnit.SECONDS)) {
            started.destroyForcibly()
            throw IllegalStateException("Не удалось запустить помощник TUN.")
        }
        if (started.exitValue() != 0) {
            // Отмена пароля/Polkit или отсутствие прав — показываем понятное сообщение вместо кода возврата.
            val detail = output.trim().takeIf { it.isNotEmpty() }?.lineSequence()?.lastOrNull()?.take(200)
            throw IllegalStateException(if (detail.isNullOrBlank()) errorHint else "$errorHint ($detail)")
        }
    }

    private fun readStatus() = runCatching { statusFile.takeIf { it.exists() }?.readText()?.trim() }.getOrNull()

    private suspend fun lostConnection(message: String) {
        val reportingMonitor = currentCoroutineContext()[Job]
        val request = connectionRequest.get()
        lock.withLock {
            if (monitor !== reportingMonitor || _state.value !is TunnelState.Connected) return@withLock
            monitor = null
            stopLocked()
            if (connectionRequest.get() == request) _state.value = TunnelState.Failed(message)
        }
    }

    private suspend fun stopLocked() {
        metricsPort = null
        hostTargets = emptyMap()
        monitor?.cancel()
        monitor = null
        runCatching { proxy.restore() }
        process?.let { p ->
            p.destroy()
            if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
        }
        process = null
        if (tunRunning) {
            runCatching { stopFile.writeText("stop") }
            var waited = 0
            while (readStatus() == "running" && waited < 20) {
                delay(250)
                waited++
            }
            tunRunning = false
        }
        runCatching { configFile.delete() }
    }

    /** Вызывается при выходе из приложения. Процесс TUN остановится сам, заметив закрытие приложения. */
    private fun shutdownNow() {
        runCatching { proxy.restore() }
        process?.destroyForcibly()
        if (tunRunning) runCatching { stopFile.writeText("stop") }
        runCatching { configFile.delete() }
    }
}
