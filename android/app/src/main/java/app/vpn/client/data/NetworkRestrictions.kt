package app.vpn.client.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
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
    private val _requiresGo = kotlinx.coroutines.flow.MutableStateFlow(false)
    internal val requiresGo: kotlinx.coroutines.flow.StateFlow<Boolean> = _requiresGo

    internal fun recordResult(result: NetworkRestriction) {
        when (result) {
            NetworkRestriction.FILTERED -> _requiresGo.value = true
            NetworkRestriction.OPEN -> _requiresGo.value = false
            NetworkRestriction.OFFLINE, NetworkRestriction.INCONCLUSIVE -> Unit
        }
    }

    private data class Probe(val url: String, val media: String, val domestic: Boolean, val delayMs: Long = 0)
    private val probeDispatcher = Dispatchers.IO.limitedParallelism(4)

    private val probes = listOf(
        Probe("https://yandex.ru/pogoda/ru/moscow", "text/html", true),
        Probe("https://www.gosuslugi.ru/", "text/html", true, delayMs = 400),
        Probe("https://www.gstatic.com/webp/gallery/2.jpg", "image/", false),
        Probe("https://cloud.cybershoke.net/img/maps/2/bhop_emevaelx3.jpg", "image/", false, delayMs = 200),
    )

    suspend fun measure(network: DirectNetwork): NetworkRestriction {
        val deadline = System.nanoTime() + 4_000_000_000L
        val workers = CoroutineScope(probeDispatcher + SupervisorJob())
        val pending = probes.map { probe -> workers.async {
            delay(probe.delayMs)
            probe to sample(network, probe, deadline) { ensureActive() }
        } }.toMutableList()
        val domestic = mutableListOf<Long>()
        val foreign = mutableListOf<Long?>()
        return try {
            withTimeoutOrNull(4_000L) {
                while (pending.isNotEmpty()) {
                    val completed = select { pending.forEach { job -> job.onAwait { job } } }
                    pending.remove(completed)
                    val (probe, speed) = completed.await()
                    if (probe.domestic) speed?.let(domestic::add) else foreign.add(speed)
                    val result = classify(domestic.maxOrNull(), foreign)
                    if (result != NetworkRestriction.INCONCLUSIVE) return@withTimeoutOrNull result
                }
                NetworkRestriction.INCONCLUSIVE
            } ?: NetworkRestriction.INCONCLUSIVE
        } finally {
            workers.cancel()
        }
    }

    internal fun classify(domestic: Long?, foreign: List<Long?>): NetworkRestriction {
        if (foreign.size != 2) return NetworkRestriction.INCONCLUSIVE
        if (foreign.all { it != null && it >= 128L * 1024 }) return NetworkRestriction.OPEN
        if (domestic != null && domestic >= 192L * 1024 &&
            foreign.all { it != null && it <= minOf(48L * 1024, domestic / 5) }) return NetworkRestriction.FILTERED
        return NetworkRestriction.INCONCLUSIVE
    }

    // Zero denotes a stalled connection. Null denotes a response unsuitable for classification.
    private fun sample(network: DirectNetwork, probe: Probe, deadline: Long, checkActive: () -> Unit): Long? {
        try {
            val connection = network.connect(URL(probe.url))
            try {
                val remainingMs = ((deadline - System.nanoTime()) / 1_000_000L).coerceIn(1, 4_000).toInt()
                connection.connectTimeout = minOf(1_800, remainingMs)
                connection.readTimeout = minOf(1_300, remainingMs)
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
                        checkActive()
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
