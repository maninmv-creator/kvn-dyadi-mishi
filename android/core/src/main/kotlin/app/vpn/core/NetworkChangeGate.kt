package app.vpn.core

/**
 * Решает, когда сообщать Rust-ядру о смене сети (xray-rust 0.13.0, XrayCore.networkChanged).
 *
 * Первый onAvailable — сеть, с которой ядро стартовало: переносить нечего. Повтор того же
 * networkHandle ничего не меняет. Если базовая сеть потеряна (onLost) и вернулась или пришла
 * другая, это уже смена сети — ядру нужно перенести Hysteria/WireGuard и сбросить пул
 * соединений и DNS старой сети.
 */
class NetworkChangeGate {
    private var baselineSet = false
    private var lastHandle = 0L

    /** true — сеть сменилась, надо вызвать networkChanged(). */
    fun onAvailable(handle: Long): Boolean {
        if (handle == 0L) return false
        val first = !baselineSet
        val changed = lastHandle != handle
        baselineSet = true
        lastHandle = handle
        return !first && changed
    }

    /** Сеть потеряна: возврат той же сети потом считается сменой. */
    fun onLost(handle: Long) {
        if (handle != 0L && handle == lastHandle) lastHandle = 0L
    }
}
