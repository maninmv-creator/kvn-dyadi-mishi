package app.vpn.client.data

import app.vpn.client.platform.DesktopPlatform
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.io.File

/**
 * Кабинет внутри окна приложения. В Windows запускается Edge или Chrome без адресной строки,
 * и его окно становится частью окна приложения. На Linux/macOS встроенного окна нет — кабинет
 * открывается в системном браузере. Если встроить не получилось, тоже открываем браузер.
 */
class WebCabinetWindow(private val profileDir: File) {
    private val user32 by lazy { User32.INSTANCE }
    private var process: Process? = null
    private var child: HWND? = null
    private var bounds: IntArray? = null
    private var shown = true
    private var attempt = 0

    val isRunning: Boolean
        @Synchronized get() = DesktopPlatform.isWindows && process?.isAlive == true && child != null

    @Synchronized
    fun open(url: String, parentHandle: Long, onClosed: () -> Unit) {
        closeLocked()
        if (!DesktopPlatform.isWindows) {
            browse(url)
            return
        }
        val browser = findBrowser()
        if (browser == null) {
            browse(url)
            return
        }
        profileDir.mkdirs()
        val started = runCatching {
            ProcessBuilder(
                browser.path, "--app=$url", "--user-data-dir=${profileDir.path}",
                // Стартует за пределами экрана, чтобы не мелькало отдельное окно.
                "--window-position=-32000,-32000", "--window-size=860,600",
                "--no-first-run", "--no-default-browser-check", "--disable-features=msEdgeSidebarV2",
            ).start()
        }.getOrNull()
        if (started == null) {
            browse(url)
            return
        }
        process = started
        shown = true
        val run = ++attempt
        started.onExit().thenRun { onClosed() }
        Thread({ attach(started, parentHandle, url, run) }, "cabinet-attach").apply { isDaemon = true }.start()
    }

    private fun attach(started: Process, parentHandle: Long, url: String, run: Int) {
        if (!DesktopPlatform.isWindows) return
        val parent = HWND(Pointer(parentHandle))
        repeat(150) {
            val found = findWindow(started)
            if (found != null) {
                synchronized(this) {
                    if (run != attempt) return
                    val style = user32.GetWindowLong(found, WinUser.GWL_STYLE)
                    user32.SetWindowLong(found, WinUser.GWL_STYLE, (style and FRAME_STYLES.inv()) or WS_CHILD)
                    user32.SetParent(found, parent)
                    child = found
                    applyLocked()
                }
                return
            }
            Thread.sleep(100)
        }
        // За 15 секунд окно не появилось: не оставляем пользователя с пустым экраном.
        synchronized(this) {
            if (run == attempt) {
                closeLocked()
                browse(url)
            }
        }
    }

    private fun findWindow(started: Process): HWND? {
        if (!DesktopPlatform.isWindows) return null
        val pids = HashSet<Long>()
        pids.add(started.pid())
        started.descendants().forEach { pids.add(it.pid()) }
        var result: HWND? = null
        user32.EnumWindows(object : WinUser.WNDENUMPROC {
            override fun callback(hWnd: HWND, data: Pointer?): Boolean {
                val pid = IntByReference()
                user32.GetWindowThreadProcessId(hWnd, pid)
                if (pid.value.toLong() !in pids || !user32.IsWindowVisible(hWnd)) return true
                val name = CharArray(64)
                user32.GetClassName(hWnd, name, name.size)
                if (Native.toString(name) != "Chrome_WidgetWin_1") return true
                result = hWnd
                return false
            }
        }, null)
        return result
    }

    @Synchronized
    fun place(x: Int, y: Int, width: Int, height: Int) {
        bounds = intArrayOf(x, y, width, height)
        applyLocked()
    }

    @Synchronized
    fun show() {
        shown = true
        applyLocked()
    }

    @Synchronized
    fun hide() {
        shown = false
        applyLocked()
    }

    private fun applyLocked() {
        if (!DesktopPlatform.isWindows) return
        val window = child ?: return
        val area = bounds
        if (area != null) user32.MoveWindow(window, area[0], area[1], area[2], area[3], true)
        user32.ShowWindow(window, if (shown && area != null) WinUser.SW_SHOW else WinUser.SW_HIDE)
    }

    @Synchronized
    fun close() = closeLocked()

    private fun closeLocked() {
        attempt++
        child = null
        process?.let { p ->
            p.descendants().forEach { it.destroy() }
            p.destroy()
        }
        process = null
    }

    /** После выхода на компьютере не должно остаться данных аккаунта. */
    @Synchronized
    fun clearData() {
        closeLocked()
        runCatching { profileDir.deleteRecursively() }
    }

    private fun browse(url: String) {
        DesktopPlatform.openUrl(url)
    }

    private fun findBrowser(): File? {
        val roots = listOf("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA").mapNotNull { System.getenv(it) }
        val tails = listOf("Microsoft\\Edge\\Application\\msedge.exe", "Google\\Chrome\\Application\\chrome.exe")
        return tails.firstNotNullOfOrNull { tail -> roots.map { File(it, tail) }.firstOrNull { it.isFile } }
    }

    private companion object {
        const val WS_CHILD = 0x40000000
        // Заголовок, рамки и кнопки окна: внутри приложения они не нужны.
        const val FRAME_STYLES = 0x00CF0000 or 0x80000000.toInt()
    }
}
