package app.vpn.client.vpn

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnCommandGateTest {
    @Test fun newCommandInvalidatesOlderStart() {
        val gate = VpnCommandGate()
        val start = gate.next()
        val stop = gate.next()
        assertFalse(gate.isCurrent(start))
        assertTrue(gate.isCurrent(stop))
    }

    @Test fun latestStartSupersedesPendingStop() {
        val gate = VpnCommandGate()
        gate.next()
        val stop = gate.next()
        val restart = gate.next()
        assertFalse(gate.isCurrent(stop))
        assertTrue(gate.isCurrent(restart))
    }

    @Test fun destructionInvalidatesQueuedCommand() {
        val gate = VpnCommandGate()
        val pending = gate.next()
        gate.next()
        assertFalse(gate.isCurrent(pending))
    }
}
