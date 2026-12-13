package app.vpn.client.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictionEnginePolicyTest {
    @Test
    fun keepsGoUntilAnOpenNetworkIsConfirmed() {
        NetworkRestrictions.recordResult(NetworkRestriction.OPEN)
        try {
            assertFalse(NetworkRestrictions.requiresGo.value)
            NetworkRestrictions.recordResult(NetworkRestriction.FILTERED)
            assertTrue(NetworkRestrictions.requiresGo.value)
            NetworkRestrictions.recordResult(NetworkRestriction.INCONCLUSIVE)
            NetworkRestrictions.recordResult(NetworkRestriction.OFFLINE)
            assertTrue(NetworkRestrictions.requiresGo.value)
            NetworkRestrictions.recordResult(NetworkRestriction.OPEN)
            assertFalse(NetworkRestrictions.requiresGo.value)
        } finally {
            NetworkRestrictions.recordResult(NetworkRestriction.OPEN)
        }
    }
}
