package app.vpn.client.data

import app.vpn.client.platform.DesktopPlatform
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File

/** Per-user startup. Does not disable protection or grant administrator rights. */
object DesktopStartup {
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "KVNUncleMisha"

    fun startupCommand(exe: String): String {
        require(exe.endsWith(".exe", ignoreCase = true) && exe.none { it == '"' || it == '\n' || it == '\r' })
        return "\"$exe\" --startup"
    }

    fun configure(enabled: Boolean): Boolean = runCatching {
        if (DesktopPlatform.isWindows) return configureWindows(enabled)
        if (DesktopPlatform.isLinux) return configureLinux(enabled)
        if (DesktopPlatform.isMac) return configureMac(enabled)
        true
    }.getOrDefault(false)

    private fun configureWindows(enabled: Boolean): Boolean {
        val exe = ProcessHandle.current().info().command().orElse("")
        check(exe.endsWith(".exe", ignoreCase = true) && !exe.endsWith("java.exe", ignoreCase = true))
        if (enabled) {
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, KEY)
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, NAME, startupCommand(exe))
        } else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, NAME)) {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, NAME)
        }
        return true
    }

    private fun configureLinux(enabled: Boolean): Boolean {
        val exe = DesktopPlatform.packagedExecutable() ?: return true
        val file = File(System.getProperty("user.home"), ".config/autostart/kvn-unclemisha.desktop")
        if (!enabled) {
            if (file.exists()) file.delete()
            return true
        }
        file.parentFile?.mkdirs()
        val exec = exe.path.replace("\\", "\\\\").replace("\"", "\\\"")
        file.writeText(
            "[Desktop Entry]\n" +
                "Type=Application\n" +
                "Name=KVN by Uncle Misha\n" +
                "Exec=\"$exec\" --startup\n" +
                "Terminal=false\n" +
                "X-GNOME-Autostart-enabled=true\n",
            Charsets.UTF_8,
        )
        return true
    }

    private fun configureMac(enabled: Boolean): Boolean {
        val exe = DesktopPlatform.packagedExecutable() ?: return true
        val file = File(System.getProperty("user.home"), "Library/LaunchAgents/ru.unclemisha.kvn.plist")
        if (!enabled) {
            runCatching { ProcessBuilder("launchctl", "unload", file.path).start().waitFor(5, java.util.concurrent.TimeUnit.SECONDS) }
            if (file.exists()) file.delete()
            return true
        }
        file.parentFile?.mkdirs()
        val xml = exe.path.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        file.writeText(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n" +
                "<plist version=\"1.0\">\n<dict>\n" +
                "  <key>Label</key><string>ru.unclemisha.kvn</string>\n" +
                "  <key>ProgramArguments</key><array><string>$xml</string><string>--startup</string></array>\n" +
                "  <key>RunAtLoad</key><true/>\n" +
                "</dict>\n</plist>\n",
            Charsets.UTF_8,
        )
        runCatching { ProcessBuilder("launchctl", "load", file.path).start().waitFor(5, java.util.concurrent.TimeUnit.SECONDS) }
        return true
    }
}
