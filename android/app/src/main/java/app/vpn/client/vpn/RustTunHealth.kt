package app.vpn.client.vpn

/** Outbound probes bypass the Android TUN and can succeed while app traffic stalls. */
internal class RustTunHealth {
    private var inbound = 0L
    private var received = 0L
    private var windowsWithoutReplies = 0
    var hasReplies = false
        private set
    val confirming get() = windowsWithoutReplies > 0

    fun reset() {
        inbound = 0
        received = 0
        windowsWithoutReplies = 0
        hasReplies = false
    }

    fun sample(inboundPackets: Long, downlinkBytes: Long): Boolean {
        if (inboundPackets < inbound || downlinkBytes < received) reset()
        if (downlinkBytes > received) hasReplies = true
        // Confirm continuing demand across separate intervals. Idle and one-off packets
        // (including intentionally blocked traffic) must not restart the tunnel.
        windowsWithoutReplies = if (downlinkBytes == received && inboundPackets - inbound >= 8) {
            windowsWithoutReplies + 1
        } else 0
        inbound = inboundPackets
        received = downlinkBytes
        return windowsWithoutReplies >= 3
    }
}
