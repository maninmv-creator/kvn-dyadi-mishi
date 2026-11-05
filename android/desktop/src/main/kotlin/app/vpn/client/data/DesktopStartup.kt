package app.vpn.client.data

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/** Per-user startup. Does not disable protection or grant administrator rights. */
object DesktopStartup {
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "KVNUncleMisha"

    fun startupCommand(exe: String): String {
        require(exe.endsWith(".exe", ignoreCase = true) && exe.none { it == '"' || it == '\n' || it == '\r' })
        return "\"$exe\" --background"
    }

    fun configure(enabled: Boolean): Boolean = runCatching {
        if (!System.getProperty("os.name").startsWith("Windows")) return true
        val exe = ProcessHandle.current().info().command().orElse("")
        check(exe.endsWith(".exe", ignoreCase = true) && !exe.endsWith("java.exe", ignoreCase = true))
        if (enabled) {
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, KEY)
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, NAME, startupCommand(exe))
        } else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, NAME)) {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, NAME)
        }
        true
    }.getOrDefault(false)
}
