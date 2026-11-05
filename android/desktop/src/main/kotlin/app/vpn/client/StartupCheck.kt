package app.vpn.client

import app.vpn.client.data.SecureStore
import app.vpn.client.tunnel.Tunnel
import app.vpn.core.RemoteConfig
import java.util.UUID
import kotlin.system.exitProcess

/** Runs against the packaged Windows runtime, before any release is uploaded. */
object StartupCheck {
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            check(BuildInfo.APP_NAME == "KVN by Uncle Misha") { "Invalid native application identity" }
            val store = SecureStore()
            check(store.dir.isDirectory && store.dir.name == "ru.unclemisha.kvn")
            val key = "startup_check_${UUID.randomUUID()}"
            val value = UUID.randomUUID().toString()
            try {
                store.put(key, value)
                check(store.get(key) == value) { "Windows encrypted storage round trip failed" }
            } finally {
                store.put(key, null)
            }
            val defaults = checkNotNull(StartupCheck::class.java.getResourceAsStream("/default-config.json"))
                .bufferedReader().use { RemoteConfig.parse(it.readText()) }
            check(defaults.cabinetBaseUrl.startsWith("https://"))
            Tunnel(store) // Optional traffic metrics must not initialize Java's NIO selector at startup.
            // Reproduce the non-ASCII Windows profile case even on English CI runners.
            System.setProperty("java.io.tmpdir", java.io.File(store.dir, "проверка-пути").path)
            NativeRuntime.configureIpc()
            check(System.getProperty("jdk.net.unixdomain.tmpdir").all { it.code < 128 })
            java.nio.channels.Selector.open().use { }
            println("Windows startup check passed: packaged configuration, encrypted storage, tunnel initialization")
            exitProcess(0)
        } catch (error: Throwable) {
            error.printStackTrace()
            exitProcess(1)
        }
    }
}
