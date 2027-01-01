package app.vpn.client.data

import app.vpn.client.platform.DesktopPlatform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.awt.image.BufferedImage
import java.io.File
import javax.swing.ImageIcon
import javax.swing.filechooser.FileSystemView

/** Запущенная программа. [name] совпадает с именем, по которому ядро Xray узнаёт процесс. */
data class RunningApp(val name: String, val path: String, val hasWindow: Boolean)

/**
 * Список программ пользователя. На Windows берём все программы этого пользователя, кроме системных
 * (значки трея другие приложения читать не могут). На Linux/macOS — процессы текущего пользователя
 * через ProcessHandle, без системных служб и самого клиента.
 */
object RunningApps {
    private val HIDDEN = setOf("xray", "powershell", "cmd", "conhost", "java", "javaw")
    private val HIDDEN_UNIX = HIDDEN + setOf(
        "bash", "sh", "zsh", "fish", "dash", "login", "systemd", "dbus-daemon", "gnome-shell",
        "Xorg", "Wayland", "sshd", "sudo", "pkexec", "osascript", "xdg-open", "kvn",
    )

    fun list(): List<RunningApp> = if (DesktopPlatform.isWindows) listWindows() else listUnix()

    private fun listWindows(): List<RunningApp> {
        val windows = runCatching { pidsWithWindows() }.getOrDefault(emptySet())
        val systemRoot = (System.getenv("SystemRoot") ?: "C:\\Windows").lowercase() + "\\"
        val own = ProcessHandle.current().info().command().orElse("")
        val found = LinkedHashMap<String, RunningApp>()
        ProcessHandle.allProcesses().forEach { process ->
            val path = process.info().command().orElse("")
            if (path.isEmpty() || path == own || path.lowercase().startsWith(systemRoot)) return@forEach
            val name = File(path).name.removeSuffix(".exe").removeSuffix(".EXE")
            if (name.lowercase() in HIDDEN) return@forEach
            val hasWindow = process.pid() in windows
            val known = found[name]
            if (known == null || (hasWindow && !known.hasWindow)) found[name] = RunningApp(name, path, hasWindow)
        }
        return found.values.sortedWith(compareBy<RunningApp> { !it.hasWindow }.thenBy { it.name.lowercase() })
    }

    private fun listUnix(): List<RunningApp> {
        val own = ProcessHandle.current().pid()
        val user = System.getProperty("user.name").orEmpty()
        val found = LinkedHashMap<String, RunningApp>()
        ProcessHandle.allProcesses().forEach { process ->
            val info = process.info()
            val path = info.command().orElse("")
            if (path.isEmpty() || process.pid() == own) return@forEach
            if (user.isNotEmpty() && !info.user().orElse(user).equals(user, ignoreCase = true)) return@forEach
            // Системные службы и консольные утилиты не предлагаем исключать из VPN.
            if (path.startsWith("/usr/lib/systemd/") || path.startsWith("/lib/systemd/") ||
                path.startsWith("/usr/sbin/") || path.startsWith("/sbin/")) return@forEach
            if (!path.startsWith("/") && path.contains(' ')) return@forEach
            val name = File(path).name
            if (name.lowercase() in HIDDEN_UNIX) return@forEach
            if (!found.containsKey(name)) found[name] = RunningApp(name, path, false)
        }
        return found.values.sortedBy { it.name.lowercase() }
    }

    private fun pidsWithWindows(): Set<Long> {
        val user32 = User32.INSTANCE
        val pids = HashSet<Long>()
        user32.EnumWindows(object : WinUser.WNDENUMPROC {
            override fun callback(hWnd: HWND, data: Pointer?): Boolean {
                if (user32.IsWindowVisible(hWnd) && user32.GetWindowTextLength(hWnd) > 0) {
                    val pid = IntByReference()
                    user32.GetWindowThreadProcessId(hWnd, pid)
                    pids.add(pid.value.toLong())
                }
                return true
            }
        }, null)
        return pids
    }

    /** Значок программы из её файла. На Unix возвращаем null — UI покажет стандартную иконку. */
    fun icon(path: String): BufferedImage? {
        if (!DesktopPlatform.isWindows) return null
        return runCatching {
            val icon = FileSystemView.getFileSystemView().getSystemIcon(File(path), 32, 32) as? ImageIcon ?: return null
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            g.drawImage(icon.image, 0, 0, null)
            g.dispose()
            image
        }.getOrNull()
    }
}
