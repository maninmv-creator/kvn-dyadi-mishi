package app.vpn.client.vpn

import java.util.concurrent.atomic.AtomicLong

/** Monotonic generation for invalidating superseded VPN service commands. */
internal class VpnCommandGate {
    private val generation = AtomicLong()

    fun next(): Long = generation.incrementAndGet()

    fun current(): Long = generation.get()

    fun isCurrent(token: Long): Boolean = token == generation.get()
}
