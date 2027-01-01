package app.vpn.client

import app.vpn.client.platform.DesktopPlatform
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.platform.win32.WinDef
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Register and release Ctrl+Alt+V on the same thread, without a keyboard hook. Windows only. */
internal class VpnHotkey(private val toggle: () -> Unit, private val unavailable: () -> Unit) : AutoCloseable {
    private val closed = AtomicBoolean()
    private val owner = AtomicInteger()

    init {
        if (!DesktopPlatform.isWindows) {
            // На Linux/macOS глобальный хоткей не регистрируем: пункт меню остаётся без сочетания клавиш.
            EventQueue.invokeLater { if (!closed.get()) unavailable() }
        } else {
            thread(name = "VPN hotkey", isDaemon = true) {
                runCatching {
                    val api = User32.INSTANCE
                    val message = WinUser.MSG()
                    api.PeekMessage(message, null, 0, 0, 0)
                    check(api.RegisterHotKey(null, 1, 0x4003, 0x56))
                    try {
                        owner.set(Kernel32.INSTANCE.GetCurrentThreadId())
                        while (!closed.get() && api.GetMessage(message, null, 0, 0) > 0) {
                            if (message.message == 0x0312 && message.wParam.toInt() == 1) {
                                EventQueue.invokeLater { if (!closed.get()) toggle() }
                            }
                        }
                    } finally {
                        owner.set(0)
                        api.UnregisterHotKey(null, 1)
                    }
                }.onFailure { EventQueue.invokeLater { if (!closed.get()) unavailable() } }
            }
        }
    }

    override fun close() {
        closed.set(true)
        if (!DesktopPlatform.isWindows) return
        val id = owner.get()
        if (id != 0) User32.INSTANCE.PostThreadMessage(id, 0x0012, WinDef.WPARAM(0), WinDef.LPARAM(0))
    }
}
