package app.vpn.client.vpn

import app.vpn.core.asObj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteProbeTest {
    @Test
    fun acceptsMeasuredLatencyFromAlternateSite() {
        val requests = mutableListOf<String>()
        val latency = RouteProbe.measure(RouteProbe.CLOUDFLARE, true) { url, timeout ->
            requests.add(url)
            if (timeout == 8_000L) 162L else null
        }
        assertEquals(162L, latency)
        assertEquals(listOf(RouteProbe.CLOUDFLARE, RouteProbe.ANDROID_DEFAULT), requests)
    }

    @Test
    fun manualMeasurementUsesFastestSuccessfulRequestToSameSite() {
        val samples = listOf(420L, 155L).iterator()
        val delay = RouteProbe.measure(RouteProbe.CLOUDFLARE, true) { url, _ ->
            assertEquals(RouteProbe.CLOUDFLARE, url)
            samples.next()
        }
        assertEquals(155L, delay)
    }

    @Test
    fun returnsNullIfNeitherSiteResponds() {
        assertNull(RouteProbe.measure(RouteProbe.ANDROID_DEFAULT, false) { _, _ -> null })
    }

    @Test
    fun routingObserverUsesSameDefaultAndKeepsExplicitCustomEndpoint() {
        val custom = "https://example.org/probe"
        val config = mapOf(
            "observatory" to mapOf("subjectSelector" to listOf("proxy"), "probeURL" to RouteProbe.ANDROID_DEFAULT),
            "burstObservatory" to mapOf("pingConfig" to mapOf("destination" to custom, "httpMethod" to "HEAD")),
        )
        val adapted = RouteProbe.rustObservers(config, RouteProbe.ANDROID_DEFAULT)
        assertEquals(RouteProbe.CLOUDFLARE, adapted["observatory"].asObj()["probeURL"])
        assertEquals(listOf("proxy"), adapted["observatory"].asObj()["subjectSelector"])
        assertEquals(config["burstObservatory"], adapted["burstObservatory"])
    }
}
