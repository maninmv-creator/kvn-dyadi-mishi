package app.vpn.client.tunnel

import app.vpn.client.data.SecureStore
import app.vpn.client.platform.DesktopPlatform
import app.vpn.core.Json
import app.vpn.core.asObj
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.util.concurrent.TimeUnit

/** Настройка системного прокси на время работы режима PROXY. Прежние настройки возвращаются при отключении. */
interface SystemProxyConfigurator {
    /** Включает системный прокси на локальные порты; false — не получилось, но локальный прокси продолжает работать. */
    fun enable(httpPort: Int, socksPort: Int): Boolean
    fun restore()
    fun unavailableMessage(httpPort: Int, socksPort: Int): String
}

private interface WinInet : StdCallLibrary {
    fun InternetSetOptionW(handle: Pointer?, option: Int, buffer: Pointer?, length: Int): Boolean

    companion object {
        val INSTANCE: WinInet = Native.load("wininet", WinInet::class.java)
    }
}

/** Системный прокси Windows (реестр + WinInet). Прежние настройки запоминаются и возвращаются даже после сбоя приложения. */
private class WindowsSystemProxy(private val store: SecureStore) : SystemProxyConfigurator {
    private val path = "Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
    private val root = WinReg.HKEY_CURRENT_USER

    private fun readInt(name: String) = if (Advapi32Util.registryValueExists(root, path, name)) Advapi32Util.registryGetIntValue(root, path, name) else 0
    private fun readString(name: String) = if (Advapi32Util.registryValueExists(root, path, name)) Advapi32Util.registryGetStringValue(root, path, name) else ""

    private fun apply(enabled: Int, server: String, override: String) {
        Advapi32Util.registrySetIntValue(root, path, "ProxyEnable", enabled)
        Advapi32Util.registrySetStringValue(root, path, "ProxyServer", server)
        Advapi32Util.registrySetStringValue(root, path, "ProxyOverride", override)
        WinInet.INSTANCE.InternetSetOptionW(null, 39, null, 0)
        WinInet.INSTANCE.InternetSetOptionW(null, 37, null, 0)
    }

    override fun enable(httpPort: Int, socksPort: Int): Boolean {
        if (store.get(KEY) == null) store.put(KEY, Json.write(listOf(readInt("ProxyEnable").toLong(), readString("ProxyServer"), readString("ProxyOverride"))))
        store.put("owned_proxy", "127.0.0.1:$httpPort")
        apply(1, "127.0.0.1:$httpPort", "<local>;localhost;127.*;10.*;192.168.*")
        return true
    }

    override fun restore() {
        val saved = store.get(KEY)?.let { runCatching { Json.parse(it) as List<*> }.getOrNull() } ?: return
        val ours = store.get("owned_proxy")
        if (ours == null || readString("ProxyServer") == ours) {
            val current = readString("ProxyOverride")
            val original = if (current == "<local>;localhost;127.*;10.*;192.168.*") saved[2] as String else current
            apply(if (readInt("ProxyEnable") == 0) 0 else (saved[0] as Number).toInt(), saved[1] as String, original)
        }
        store.put("owned_proxy", null)
        store.put(KEY, null)
    }

    override fun unavailableMessage(httpPort: Int, socksPort: Int) = "Не удалось включить системный прокси Windows."

    private companion object {
        const val KEY = "saved_system_proxy"
    }
}

/** Системный прокси GNOME/Linux через gsettings. Значения сохраняются и восстанавливаются. */
private class LinuxSystemProxy(private val store: SecureStore) : SystemProxyConfigurator {
    private val keys = listOf(
        Triple("org.gnome.system.proxy", "mode", "mode"),
        Triple("org.gnome.system.proxy.http", "host", "http_host"),
        Triple("org.gnome.system.proxy.http", "port", "http_port"),
        Triple("org.gnome.system.proxy.https", "host", "https_host"),
        Triple("org.gnome.system.proxy.https", "port", "https_port"),
        Triple("org.gnome.system.proxy.socks", "host", "socks_host"),
        Triple("org.gnome.system.proxy.socks", "port", "socks_port"),
        Triple("org.gnome.system.proxy", "ignore-hosts", "ignore_hosts"),
    )

    private fun run(vararg args: String): Pair<Int, String>? = runCatching {
        val process = ProcessBuilder(listOf("gsettings") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        process.exitValue() to output
    }.getOrNull()

    private fun get(schema: String, key: String): String? = run("get", schema, key)?.takeIf { it.first == 0 }?.second

    private fun set(schema: String, key: String, value: String): Boolean = run("set", schema, key, value)?.first == 0

    override fun enable(httpPort: Int, socksPort: Int): Boolean {
        if (get("org.gnome.system.proxy", "mode") == null) return false
        if (store.get(SAVED_KEY) == null) {
            val saved = keys.mapNotNull { (schema, key, name) -> get(schema, key)?.let { name to it } }.toMap()
            store.put(SAVED_KEY, Json.write(saved))
        }
        val values = mapOf(
            "mode" to "'manual'",
            "http_host" to "'127.0.0.1'",
            "http_port" to httpPort.toString(),
            "https_host" to "'127.0.0.1'",
            "https_port" to httpPort.toString(),
            "socks_host" to "'127.0.0.1'",
            "socks_port" to socksPort.toString(),
            "ignore_hosts" to "['localhost', '127.0.0.0/8', '::1', '10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16']",
        )
        val ok = keys.all { (schema, key, name) -> values[name]?.let { set(schema, key, it) } ?: true }
        if (!ok) {
            runCatching { restore() }
            return false
        }
        store.put("owned_proxy", "127.0.0.1:$httpPort")
        return true
    }

    override fun restore() {
        val saved = store.get(SAVED_KEY)?.let { runCatching { Json.parse(it).asObj() }.getOrNull() } ?: return
        for ((schema, key, name) in keys) {
            val value = (saved[name] as? String) ?: continue
            set(schema, key, value)
        }
        store.put(SAVED_KEY, null)
        store.put("owned_proxy", null)
    }

    override fun unavailableMessage(httpPort: Int, socksPort: Int) =
        "Не удалось включить системный прокси GNOME (gsettings). Локальный прокси работает: HTTP 127.0.0.1:$httpPort, SOCKS5 127.0.0.1:$socksPort."

    private companion object {
        const val SAVED_KEY = "saved_system_proxy_linux"
    }
}

/** Системный прокси macOS через networksetup. Сохраняем состояние каждого сетевого сервиса. */
private class MacSystemProxy(private val store: SecureStore) : SystemProxyConfigurator {
    private fun run(vararg args: String): Pair<Int, String>? = runCatching {
        val process = ProcessBuilder(listOf("networksetup") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        process.exitValue() to output
    }.getOrNull()

    private fun services(): List<String> {
        val result = run("-listallnetworkservices") ?: return emptyList()
        if (result.first != 0) return emptyList()
        return result.second.lines().drop(1).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("*") }
    }

    private fun getProxy(service: String, flag: String): Map<String, String>? {
        val result = run(flag, service) ?: return null
        if (result.first != 0) return null
        val values = result.second.lines().mapNotNull { line ->
            val index = line.indexOf(':')
            if (index <= 0) null else line.substring(0, index).trim() to line.substring(index + 1).trim()
        }.toMap()
        return values
    }

    private fun enableProxy(service: String, flag: String, host: String, port: Int): Boolean =
        run(flag, service, host, port.toString())?.first == 0

    private fun disableProxy(service: String, stateFlag: String): Boolean = run(stateFlag, service, "off")?.first == 0

    override fun enable(httpPort: Int, socksPort: Int): Boolean {
        val list = services()
        if (list.isEmpty()) return false
        if (store.get(SAVED_KEY) == null) {
            val saved = mutableMapOf<String, Any?>()
            for (service in list) {
                saved[service] = mapOf(
                    "web" to getProxy(service, "-getwebproxy"),
                    "secureweb" to getProxy(service, "-getsecurewebproxy"),
                    "socks" to getProxy(service, "-getsocksfirewallproxy"),
                )
            }
            store.put(SAVED_KEY, Json.write(saved))
        }
        var applied = 0
        for (service in list) {
            val web = enableProxy(service, "-setwebproxy", "127.0.0.1", httpPort)
            enableProxy(service, "-setsecurewebproxy", "127.0.0.1", httpPort)
            val socks = enableProxy(service, "-setsocksfirewallproxy", "127.0.0.1", socksPort)
            if (web || socks) applied++
        }
        if (applied == 0) {
            runCatching { restore() }
            return false
        }
        store.put("owned_proxy", "127.0.0.1:$httpPort")
        return true
    }

    private fun restoreOne(service: String, setFlag: String, stateFlag: String, state: Map<*, *>?) {
        val enabled = (state?.get("Enabled") as? String).equals("Yes", ignoreCase = true)
        val server = state?.get("Server") as? String
        val port = (state?.get("Port") as? String)?.toIntOrNull()
        if (enabled && !server.isNullOrBlank() && port != null && port > 0) {
            run(setFlag, service, server, port.toString())
        } else {
            disableProxy(service, stateFlag)
        }
    }

    override fun restore() {
        val saved = store.get(SAVED_KEY)?.let { runCatching { Json.parse(it).asObj() }.getOrNull() } ?: return
        for ((service, raw) in saved) {
            val state = raw as? Map<*, *> ?: continue
            restoreOne(service, "-setwebproxy", "-setwebproxystate", state["web"] as? Map<*, *>)
            restoreOne(service, "-setsecurewebproxy", "-setsecurewebproxystate", state["secureweb"] as? Map<*, *>)
            restoreOne(service, "-setsocksfirewallproxy", "-setsocksfirewallproxystate", state["socks"] as? Map<*, *>)
        }
        store.put(SAVED_KEY, null)
        store.put("owned_proxy", null)
    }

    override fun unavailableMessage(httpPort: Int, socksPort: Int) =
        "Не удалось включить системный прокси macOS (networksetup). Локальный прокси работает: HTTP 127.0.0.1:$httpPort, SOCKS5 127.0.0.1:$socksPort."

    private companion object {
        const val SAVED_KEY = "saved_system_proxy_macos"
    }
}

fun createSystemProxy(store: SecureStore): SystemProxyConfigurator = when {
    DesktopPlatform.isWindows -> WindowsSystemProxy(store)
    DesktopPlatform.isMac -> MacSystemProxy(store)
    else -> LinuxSystemProxy(store)
}
