package app.vpn.client.data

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
 * Список программ пользователя: и с открытыми окнами, и работающие только в трее.
 * Windows не даёт другим приложениям читать значки трея, поэтому берём все программы этого пользователя,
 * кроме системных.
 */
object RunningApps {
    private val HIDDEN = setOf("xray", "powershell", "cmd", "conhost", "java", "javaw")

    fun list(): List<RunningApp> {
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

    /** Значок программы из её файла. */
    fun icon(path: String): BufferedImage? = runCatching {
        val icon = FileSystemView.getFileSystemView().getSystemIcon(File(path), 32, 32) as? ImageIcon ?: return null
        val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.drawImage(icon.image, 0, 0, null)
        g.dispose()
        image
    }.getOrNull()
}
