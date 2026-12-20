package app.vpn.client.vpn

import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RustDelayProbeTest {
    @Test
    fun secondRequestReusesTheAuthenticatedConnection() {
        val worker = Executors.newSingleThreadExecutor()
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
                val result = worker.submit<Boolean> {
                    listener.soTimeout = 5_000
                    listener.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val input = BufferedInputStream(socket.getInputStream())
                        val output = socket.getOutputStream()
                        require(input.read() == 5 && input.read() == 1 && input.read() == 2)
                        output.write(byteArrayOf(5, 2))
                        fun field() = input.readNBytes(input.read()).decodeToString()
                        require(input.read() == 1 && field() == "test-user" && field() == "test-pass")
                        output.write(byteArrayOf(1, 0))
                        require(input.readNBytes(4).contentEquals(byteArrayOf(5, 1, 0, 3)))
                        require(field() == "provider.invalid")
                        require(input.readNBytes(2).contentEquals(byteArrayOf(0, 80)))
                        output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 80))
                        repeat(2) {
                            val request = StringBuilder()
                            while (!request.endsWith("\r\n\r\n")) {
                                val char = input.read()
                                if (char == -1) return@submit false
                                request.append(char.toChar())
                            }
                            require(request.startsWith("GET /generate_204 HTTP/1.1"))
                            output.write("HTTP/1.1 204 No Content\r\nConnection: keep-alive\r\n\r\n".toByteArray())
                        }
                        true
                    }
                }
                assertNotNull(RustDelayProbe.measureViaSocks(listener.localPort, "test-user", "test-pass", "http://provider.invalid/generate_204")?.delayMs)
                assertTrue(result.get(6, TimeUnit.SECONDS))
            }
        } finally {
            worker.shutdownNow()
        }
    }
}
