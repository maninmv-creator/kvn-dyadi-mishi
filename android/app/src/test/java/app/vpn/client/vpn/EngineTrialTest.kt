package app.vpn.client.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTrialTest {
    @Test
    fun requestsOtherEngineAndKeepsGoDuringRestrictions() {
        assertEquals(Engine.GO, EngineTrial.request(Engine.RUST, blocked = false)?.target)
        assertEquals(Engine.GO, EngineTrial.request(Engine.RUST, blocked = true)?.target)
        assertEquals(Engine.RUST, EngineTrial.request(Engine.GO, blocked = false)?.target)
        assertNull(EngineTrial.request(Engine.GO, blocked = true))
    }

    @Test
    fun minuteStartsAfterTheEngineSwitch() {
        val pending = EngineTrial(Engine.GO)
        assertFalse(pending.expired(100_000L))
        val active = pending.started(100_000L)
        assertFalse(active.expired(159_999L))
        assertTrue(active.expired(160_000L))
    }
}
