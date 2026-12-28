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
            {"tag":"vpn","protocol":"vless"}],"routing":{"rules":[{"inboundTag":["tun"],"outboundTag":"vpn"}]},"stats":{}}"""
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
    fun stripsChainsFromServiceOutboundsButKeepsTheProxyChain() {
        val raw = Json.parse(
            """{"outbounds":[
            {"tag":"dns","protocol":"dns","proxySettings":{"tag":"vpn"},"streamSettings":{"sockopt":{"dialerProxy":"vpn"}}},
            {"tag":"block","protocol":"blackhole","proxySettings":{"tag":"vpn"}},
            {"tag":"loop","protocol":"loopback","streamSettings":{"sockopt":{"dialerProxy":"vpn","domainStrategy":"UseIPv4"}}},
            {"tag":"vpn","protocol":"vless","proxySettings":{"tag":"bridge"},"streamSettings":{"sockopt":{"dialerProxy":"bridge"}}},
            {"tag":"bridge","protocol":"freedom","settings":{"targetStrategy":"UseIPv4"}}]}"""
        ).asObj()
        val fixed = RustProfile(raw).config["outbounds"].asList().map { it.asObj() }
        assertFalse("proxySettings" in fixed[0])
        assertFalse("streamSettings" in fixed[0])
        assertFalse("proxySettings" in fixed[1])
        assertEquals(mapOf("domainStrategy" to "UseIPv4"), fixed[2]["streamSettings"].asObj()["sockopt"])
        assertEquals(raw["outbounds"].asList()[3], fixed[3])
        assertEquals("UseIPv4", fixed[4]["streamSettings"].asObj()["sockopt"].asObj()["domainStrategy"])
    }

    @Test
    fun preparesNestedXhttpAndKeepsExplicitCertificatePinning() {
        val raw = Json.parse(
            """{"outbounds":[{"tag":"proxy","protocol":"vless","streamSettings":{
              "realitySettings":{"publicKey":"ab+c/=","spiderX":"test"},
              "xhttpSettings":{"extra":{"xmux":{"cMaxLifetimeMs":300000,"maxConcurrency":"16-32"},"downloadSettings":{"tlsSettings":{"allowInsecure":false,"disableSystemRoot":true,"pinnedPeerCertSha256":"pin"}}}}
            }}],"routing":{"rules":[{"type":"field","balancerTag":"auto"}]}}"""
        ).asObj()
        val fixed = RustProfile(raw).config
        val stream = fixed["outbounds"].asList().single().asObj()["streamSettings"].asObj()
        val reality = stream["realitySettings"].asObj()
        assertEquals("ab-c_", reality["publicKey"])
        assertEquals("", reality["shortId"])
        assertEquals("/test", reality["spiderX"])
        val extra = stream["xhttpSettings"].asObj()["extra"].asObj()
        assertEquals(mapOf("maxConcurrency" to "16-32"), extra["xmux"].asObj())
        val tls = extra["downloadSettings"].asObj()["tlsSettings"].asObj()
        assertEquals(mapOf("disableSystemRoot" to true, "pinnedPeerCertSha256" to "pin"), tls)
        assertEquals("tcp,udp", fixed["routing"].asObj()["rules"].asList().single().asObj()["network"])
    }

    @Test
    fun detectsBalancerProfile() {
        val balanced = RustProfile(
            Json.parse(
                """{"outbounds":[{"tag":"proxy","protocol":"vless"}],
                "routing":{"balancers":[{"tag":"Super_Balancer","selector":["proxy"],"strategy":{"type":"leastLoad"}}],
                "rules":[{"type":"field","network":"tcp,udp","balancerTag":"Super_Balancer"}]}}"""
            ).asObj()
        )
        assertTrue(balanced.hasBalancer)
        val single = RustProfile(
            Json.parse("""{"outbounds":[{"tag":"proxy","protocol":"vless"}],"routing":{"rules":[{"type":"field","outboundTag":"proxy"}]}}""").asObj()
        )
        assertFalse(single.hasBalancer)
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
