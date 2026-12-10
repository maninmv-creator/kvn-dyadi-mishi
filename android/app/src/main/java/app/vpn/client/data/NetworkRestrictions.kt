package app.vpn.client.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.HttpsURLConnection

enum class NetworkRestriction { OPEN, FILTERED, OFFLINE, INCONCLUSIVE }

fun interface DirectNetwork {
    fun connect(url: URL): HttpsURLConnection
}

object NetworkRestrictions {
    private data class Probe(val url: String, val media: String, val domestic: Boolean)

    private val probes = listOf(
        Probe("https://yandex.ru/pogoda/ru/moscow", "text/html", true),
        Probe("https://www.gosuslugi.ru/", "text/html", true),
        Probe("https://www.gstatic.com/webp/gallery/2.jpg", "image/", false),
        Probe("https://cloud.cybershoke.net/img/maps/2/bhop_emevaelx3.jpg", "image/", false),
    )

    suspend fun measure(network: DirectNetwork): NetworkRestriction = coroutineScope {
        val deadline = System.nanoTime() + 4_000_000_000L
        val samples = probes.map { probe -> async(Dispatchers.IO) { probe to sample(network, probe, deadline) } }
            .map { it.await() }
        val domestic = samples.filter { it.first.domestic }.mapNotNull { it.second }.maxOrNull()
        val foreign = samples.filterNot { it.first.domestic }.map { it.second }
        classify(domestic, foreign)
    }

    internal fun classify(domestic: Long?, foreign: List<Long?>): NetworkRestriction {
        if (foreign.size != 2) return NetworkRestriction.INCONCLUSIVE
        if (foreign.all { it != null && it >= 128L * 1024 }) return NetworkRestriction.OPEN
        if (domestic != null && domestic >= 192L * 1024 &&
            foreign.all { it != null && it <= minOf(48L * 1024, domestic / 5) }) return NetworkRestriction.FILTERED
        return NetworkRestriction.INCONCLUSIVE
    }

    // Zero denotes a stalled connection. Null denotes a response unsuitable for classification.
    private fun sample(network: DirectNetwork, probe: Probe, deadline: Long): Long? {
        try {
            val connection = network.connect(URL(probe.url))
            try {
                connection.connectTimeout = 1_800
                connection.readTimeout = 1_300
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("Range", "bytes=0-65535")
                val status = connection.responseCode
                if (status != 200 && (status != 206 || connection.getHeaderField("Content-Range")?.startsWith("bytes 0-") != true)) return null
                if (connection.contentType?.startsWith(probe.media, ignoreCase = true) != true) return null
                connection.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    var read = 0
                    var start = 0L
                    val firstByte = System.nanoTime()
                    while (read < 65_536) {
                        val now = System.nanoTime()
                        if (now >= deadline || now - (if (start == 0L) firstByte else start) >= 1_500_000_000L) return rate(read, start, now)
                        val remainder = if (read < 8192) 8192 - read else 65_536 - read
                        val count = input.read(buffer, 0, minOf(buffer.size, remainder))
                        if (count < 1) break
                        read += count
                        if (read == 8192) start = System.nanoTime()
                    }
                    return if (read >= 49_152) rate(read, start, System.nanoTime()) else null
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: SocketTimeoutException) {
            return 0
        } catch (_: UnknownHostException) {
            return 0
        } catch (_: SocketException) {
            return 0
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
    }

    private fun rate(read: Int, start: Long, now: Long): Long =
        if (start == 0L || read <= 8192) 0
        else (read - 8192) * 1_000_000_000L / (now - start).coerceAtLeast(1_000_000L)
}
