package app.vpn.client.vpn

import app.vpn.core.Json
import app.vpn.core.asList
import app.vpn.core.asObj
import org.junit.Assert.*
import org.junit.Test

class RustProfileTest {
    @Test
    fun preservesRoutingAndDoesNotProbeDirect() {
        val source = Json.parse(
            """{"dns":{"servers":["1.1.1.1"],"serveStale":true},
            "inbounds":[{"tag":"tun","protocol":"tun","settings":{"name":"xray0","mtu":1500,"userLevel":1}}],
            "outbounds":[{"tag":"direct","protocol":"freedom","settings":{"domainStrategy":"UseIPv4"}},
            {"tag":"vpn","protocol":"vless"}],"routing":{"rules":[{"outboundTag":"vpn"}]},"stats":{}}"""
        ).asObj()
        val profile = RustProfile(source)
        assertEquals("vpn", profile.primaryTag)
        assertTrue(profile.usesManagedDns)
        assertEquals(source["routing"], profile.config["routing"])
        assertEquals(86_400L, profile.config["dns"].asObj()["serveExpiredTTL"])
        val direct = profile.config["outbounds"].asList().first().asObj()
        assertEquals("UseIPv4", direct["streamSettings"].asObj()["sockopt"].asObj()["domainStrategy"])
        assertEquals(setOf("userLevel"), profile.config["inbounds"].asList().single().asObj()["settings"].asObj().keys)
        assertFalse("stats" in profile.config)
        assertTrue("stats" in source)
    }

    @Test
    fun disablesOnlyStaleOptionsWhenCacheIsDisabled() {
        val profile = RustProfile(
            Json.parse("""{"dns":{"disableCache":true,"serveStale":true,"serveExpiredTTL":30}}""").asObj()
        )
        assertFalse(profile.usesManagedDns)
        assertNull(profile.primaryTag)
        assertEquals(mapOf("disableCache" to true), profile.config["dns"])
    }
}
