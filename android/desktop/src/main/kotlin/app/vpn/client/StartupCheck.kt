package app.vpn.client

import app.vpn.client.data.SecureStore
import app.vpn.client.platform.DesktopPlatform
import app.vpn.client.tunnel.Tunnel
import app.vpn.core.RemoteConfig
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.UUID
import kotlin.system.exitProcess

/** Runs against the packaged desktop runtime (Windows, Linux, macOS) before any release is uploaded. */
object StartupCheck {
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            check(BuildInfo.APP_NAME == "KVN by Uncle Misha") { "Invalid native application identity" }
            check(app.vpn.client.ui.UiState().mode == app.vpn.client.tunnel.TunnelMode.TUN)
            if (DesktopPlatform.isWindows) {
                check(!System.getProperty("jdk.net.unixdomain.tmpdir").isNullOrBlank()) { "Windows NIO socket directory must be set at normal startup" }
                val exampleExe = "C:\\Program Files\\KVN by Uncle Misha\\KVN by Uncle Misha.exe"
                check(app.vpn.client.data.DesktopStartup.startupCommand(exampleExe) == "\"$exampleExe\" --startup")
            }
            val logo = javax.imageio.ImageIO.read(checkNotNull(StartupCheck::class.java.getResource("/logo.png")))
            check(logo.width > 100 && logo.colorModel.hasAlpha()) { "Bundled transparent bear logo is missing" }
            val store = SecureStore()
            check(store.dir.isDirectory && store.dir.name == (if (DesktopPlatform.isWindows) "ru.unclemisha.kvn" else "KVN"))
            val key = "startup_check_${UUID.randomUUID()}"
            val value = UUID.randomUUID().toString()
            try {
                store.put(key, value)
                check(store.get(key) == value) { "Encrypted storage round trip failed" }
                if (!DesktopPlatform.isWindows && DesktopPlatform.isLinux) {
                    val file = File(store.dir, "secure.properties")
                    val permissions = Files.getPosixFilePermissions(file.toPath())
                    check(permissions == setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)) {
                        "Secure storage file must be 600, got $permissions"
                    }
                }
            } finally {
                store.put(key, null)
            }
            val defaults = checkNotNull(StartupCheck::class.java.getResourceAsStream("/default-config.json"))
                .bufferedReader().use { RemoteConfig.parse(it.readText()) }
            check(defaults.cabinetBaseUrl.startsWith("https://"))
            Tunnel(store) // Optional traffic metrics must not initialize Java's NIO selector at startup.
            if (DesktopPlatform.isWindows) {
                // Reproduce the non-ASCII Windows profile case even on English CI runners.
                System.setProperty("java.io.tmpdir", File(store.dir, "проверка-пути").path)
                NativeRuntime.configureIpc()
                check(System.getProperty("jdk.net.unixdomain.tmpdir").all { it.code < 128 })
                java.nio.channels.Selector.open().use { }
            }
            println("${DesktopPlatform.os} startup check passed: packaged configuration, secure storage, tunnel initialization")
            exitProcess(0)
        } catch (error: Throwable) {
            error.printStackTrace()
            exitProcess(1)
        }
    }
}
