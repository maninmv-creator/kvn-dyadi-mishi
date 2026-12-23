package app.vpn.client.vpn

import org.junit.Assert.*
import org.junit.Test

class RustTunHealthTest {
    @Test fun corroboratesRepeatedDemandWithoutReplies() {
        val health = RustTunHealth()
        assertFalse(health.sample(10, 0))
        assertTrue(health.confirming)
        assertFalse(health.sample(20, 0))
        assertTrue(health.sample(30, 0))
    }

    @Test fun idleAndRepliesClearSuspicion() {
        val health = RustTunHealth()
        assertFalse(health.sample(10, 0))
        assertFalse(health.sample(10, 0))
        assertFalse(health.confirming)
        assertFalse(health.sample(20, 0))
        assertFalse(health.sample(30, 100))
        assertTrue(health.hasReplies)
        assertFalse(health.confirming)
        health.reset()
        assertFalse(health.hasReplies)
        assertFalse(health.sample(10, 0))
    }
}
