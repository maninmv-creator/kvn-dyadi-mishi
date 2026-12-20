package app.vpn.client.vpn

import app.vpn.core.Json
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.xrayrust.mobile.XrayCore

internal object RustDelayProbe {
    private const val TIMEOUT_MS = 5_000L
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val random = SecureRandom()
    // Derived probe clients share this client's TLS socket factory and trust configuration.
    private val base = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .protocols(listOf(Protocol.HTTP_1_1))
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(loopback)
        })
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    // Null permits a Go fallback; an unreachable route that timed out is a completed measurement.
    data class Measurement(val delayMs: Long?)

    fun measure(config: Map<String, Any?>, tag: String, url: String, start: (String) -> XrayCore?): Measurement? {
        return withRoute(config, tag, start) { port, user, password ->
            val primary = RouteProbe.preferredUrl(url)
            measureViaSocks(port, user, password, primary)
                ?: measureViaSocks(port, user, password, RouteProbe.fallback(primary))
        }
    }

    internal fun <T> withRoute(config: Map<String, Any?>, tag: String, start: (String) -> AutoCloseable?,
        useRoute: (Int, String, String) -> T): T? {
        val port = ServerSocket(0, 1, loopback).use { it.localPort }
        val user = credential()
        val password = credential()
        val inbound = mapOf(
            "tag" to "delay-probe",
            "listen" to "127.0.0.1",
            "port" to port,
            "protocol" to "socks",
            "settings" to mapOf("auth" to "password", "accounts" to listOf(mapOf("user" to user, "pass" to password))),
        )
        val rule = mapOf("type" to "field", "inboundTag" to listOf("delay-probe"), "outboundTag" to tag)
        val probe = start(Json.write(config + mapOf(
            "inbounds" to listOf(inbound),
            "routing" to mapOf("rules" to listOf(rule)),
        ))) ?: return null
        return probe.use { useRoute(port, user, password) }
    }

    internal fun routeClient(original: OkHttpClient, port: Int, user: String, password: String, request: Request): OkHttpClient =
        original.newBuilder().proxy(Proxy.NO_PROXY).dns(base.dns)
            .socketFactory(ProbeSocketFactory(port, user, password, request.url.host, request.url.port))
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).followRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS).build()

    internal fun measureViaSocks(port: Int, user: String, password: String, target: String): Measurement? {
        val url = target.toHttpUrlOrNull() ?: return null
        val pool = ConnectionPool(1, 10, TimeUnit.SECONDS)
        var usedConnection: Connection? = null
        val sockets = ProbeSocketFactory(port, user, password, url.host, url.port)
        val client = base.newBuilder()
            .connectionPool(pool)
            .socketFactory(sockets)
            .eventListener(object : EventListener() {
                override fun connectionAcquired(call: okhttp3.Call, connection: Connection) {
                    usedConnection = connection
                }
            })
            .build()
        val request = Request.Builder().url(url).get().build()
        fun sample(): Measurement? = try {
            val started = System.nanoTime()
            client.newCall(request).execute().use { response ->
                val delay = elapsedMs(started).coerceAtLeast(1)
                if (response.code !in 200..399) null else {
                    val body = response.body
                    if (body != null && body.contentLength() in 1..65_536) {
                        runCatching { body.source().skip(body.contentLength()) }
                    }
                    Measurement(delay)
                }
            }
        } catch (_: InterruptedIOException) {
            // Socket and call timeouts end the measurement without probing through Go.
            Measurement(null)
        } catch (_: IOException) {
            null
        }
        try {
            val first = sample() ?: return null
            if (first.delayMs == null) return first
            val warmed = usedConnection
            // The warm sample only measures a reused connection. Avoid a second TLS handshake.
            sockets.allowNewSocket = false
            val second = sample()
            return if (second?.delayMs != null && warmed != null && warmed === usedConnection) second else first
        } finally {
            pool.evictAll()
        }
    }

    private fun elapsedMs(started: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
    private fun credential(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    private class ProbeSocketFactory(
        val proxyPort: Int, val user: String, val password: String, val destination: String, val destinationPort: Int,
    ) : SocketFactory() {
        @Volatile var allowNewSocket: Boolean = true

        override fun createSocket(): Socket {
            if (!allowNewSocket) throw IOException("Warm probe connection is no longer available")
            return object : Socket(Proxy.NO_PROXY) {
                override fun connect(endpoint: SocketAddress?, timeout: Int) {
                    super.connect(InetSocketAddress(loopback, proxyPort), timeout)
                    val previous = soTimeout
                    soTimeout = TIMEOUT_MS.toInt()
                    try {
                        establishSocks(getInputStream(), getOutputStream(), user, password, destination, destinationPort)
                    } finally {
                        soTimeout = previous
                    }
                }
            }
        }

        override fun createSocket(host: String?, port: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: String?, port: Int, local: InetAddress?, localPort: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress?, port: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress?, port: Int, local: InetAddress?, localPort: Int): Socket = throw UnsupportedOperationException()
    }

    internal fun establishSocks(
        input: InputStream, output: java.io.OutputStream, user: String, password: String, destination: String, port: Int,
    ) {
        fun expect(first: Int, second: Int) {
            if (input.read() != first || input.read() != second) throw IOException("SOCKS probe rejected")
        }
        fun field(value: String): ByteArray {
            val bytes = value.toByteArray(Charsets.UTF_8)
            if (bytes.size !in 1..255) throw IOException("Invalid SOCKS field")
            return byteArrayOf(bytes.size.toByte()) + bytes
        }
        output.write(byteArrayOf(5, 1, 2))
        expect(5, 2)
        output.write(byteArrayOf(1) + field(user) + field(password))
        expect(1, 0)
        output.write(byteArrayOf(5, 1, 0, 3) + field(destination) + byteArrayOf((port ushr 8).toByte(), port.toByte()))
        expect(5, 0)
        if (input.read() != 0) throw IOException("Invalid SOCKS reply")
        val addressSize = when (input.read()) {
            1 -> 4
            3 -> input.read().takeIf { it > 0 } ?: throw IOException("Invalid SOCKS name")
            4 -> 16
            else -> throw IOException("Invalid SOCKS address")
        }
        repeat(addressSize + 2) { if (input.read() == -1) throw EOFException("Incomplete SOCKS reply") }
    }
}
