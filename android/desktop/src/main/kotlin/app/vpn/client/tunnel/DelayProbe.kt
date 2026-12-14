package app.vpn.client.tunnel

import app.vpn.core.Json
import app.vpn.core.PingConfig
import java.io.File
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Настоящая проверка сервера: на время замера запускается ядро, и GET-запрос идёт через этот сервер. */
class DelayProbe(private val xray: () -> File, private val assets: () -> File, private val dir: File) {
    fun measure(config: Map<String, Any?>, url: String): Long? {
        val port = ServerSocket(0).use { it.localPort }
        val file = File.createTempFile("ping-", ".json", dir)
        var process: Process? = null
        return try {
            file.writeText(Json.write(PingConfig.withHttpInbound(config, port)))
            process = ProcessBuilder(xray().path, "run", "-c", file.path)
                .apply { environment()["XRAY_LOCATION_ASSET"] = assets().path }
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!waitForPort(port, process)) return null
            val client = HttpClient.newBuilder()
                .proxy(ProxySelector.of(InetSocketAddress("127.0.0.1", port)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .build()
            val request = HttpRequest.newBuilder(URI(url)).GET().timeout(Duration.ofSeconds(TIMEOUT_SECONDS)).build()
            fun sample(): Long? {
                val start = System.nanoTime()
                val response = client.send(request, HttpResponse.BodyHandlers.discarding())
                return if (response.statusCode() in 200..299) ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1) else null
            }
            val first = sample() ?: return null
            try {
                sample()?.let { minOf(first, it) } ?: first
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            } catch (_: java.io.IOException) {
                first
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: Exception) {
            null
        } finally {
            process?.destroyForcibly()
            file.delete()
        }
    }

    private fun waitForPort(port: Int, process: Process): Boolean {
        repeat(30) {
            if (!process.isAlive) return false
            val open = runCatching { Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 100) } }.isSuccess
            if (open) return true
            Thread.sleep(100)
        }
        return false
    }

    private companion object {
        const val TIMEOUT_SECONDS = 8L
    }
}
