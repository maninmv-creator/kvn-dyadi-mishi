package app.vpn.core

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// Only the Xray side of the Veil boundary. Never install a system route or touch the system proxy.
private typealias Config = Map<String, Any?>
private fun listener() = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
private fun port() = listener().use { it.localPort }
private fun Config.objects(key: String) = get(key).asList().map { it.asObj() }

fun main(args: Array<String>) {
    val platform = args.first()
    val binary = args.getOrNull(1)?.let { File(it).canonicalFile }
    val payload = """{"StaticKeyInlineB64":"fixture","ServerStaticKeyB64":"fixture",
        "Servers":[{"Type":"wss","Addr":"example.invalid:443"}]}"""
    fun link(raw: String) = "veil://" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
    val imported = VeilProfile.parse(link(payload) + "#Fixture").single()
    check(imported.name == "Fixture" && imported.endpoints.single().host == "example.invalid")
    check(VeilProfile.parse("veil://wss?addr=example.invalid:443").isEmpty())
    check(VeilProfile.parse(link(payload.replace("example.invalid:443", "user@example.invalid:443"))).isEmpty())
    val multi = """{"StaticKeyInlineB64":"fixture","Nodes":[
        {"ID":"n1","ServerStaticKeyB64":"fixture","Servers":[{"Type":"wss","Addr":"[2001:db8::1]:443"}]},
        {"ID":"n2","ServerStaticKeyB64":"fixture","Servers":[{"Type":"quic","Addr":"second.invalid:443"}]}]}"""
    check(VeilProfile.parse(link(multi)).map { it.nodeId } == listOf("n1", "n2"))
    val bridge = imported.bridgeOutbound("veil-local", 10808, "fixture-user", "fixture-password")
    val routes = listOf("direct", "block", "veil-local").mapIndexed { i, target ->
        mapOf("type" to "field", "port" to (8100 + i).toString(), "outboundTag" to target)
    }
    val profile = mapOf("routing" to mapOf("rules" to routes), "outbounds" to listOf(bridge))
    val config = mapOf("routing" to mapOf("source" to "subscription", "domainStrategy" to "AsIs"),
        "xray" to mapOf("dns" to mapOf("servers" to listOf("1.1.1.1"))))
    fun verify(mode: String, built: Config) {
        val out = built.objects("outbounds")
        check(out.first() == bridge && out.count { it["tag"] == "veil-local" } == 1)
        val protocols = out.associate { it["tag"] to it["protocol"] }
        check(protocols["direct"] == "freedom" && protocols["block"] == "blackhole" && protocols["dns-out"] == "dns")
        val rules = built["routing"].asObj().objects("rules")
        check(rules.takeLast(3) == routes)
        val inputs = built.objects("inbounds")
        if (mode == "proxy") {
            check(inputs.map { it["protocol"] } == listOf("http", "socks"))
            check(inputs.all { it["listen"] == "127.0.0.1" })
        } else {
            check(inputs.single()["protocol"] == "tun")
            val dns = rules.first { it["port"] == "53" }
            check(dns["inboundTag"] == listOf("tun") && dns["outboundTag"] == "dns-out")
        }
        if (platform == "Windows") {
            check(rules.first()["process"] == listOf("excluded.exe") && rules.first()["outboundTag"] == "direct")
            if (mode == "tun") {
                val settings = inputs.single()["settings"].asObj()
                check(settings["autoSystemRoutingTable"] == listOf("0.0.0.0/0", "::/0"))
                check(settings["autoSystemWfpBlockLeak"] == listOf("dns"))
            }
        }
        binary?.let { exerciseRoutes(it, built) }
        println("$platform $mode Veil bridge routing OK (Xray loopback test: ${binary != null})")
    }
    val ping = PingConfig.forDelay(config, bridge, profile)
    check(ping.objects("outbounds").first() == bridge && "routing" !in ping)
    when (platform) {
        "Android" -> {
            check(AppRouting.resolve("all", emptyList(), listOf("app.excluded")) == ("exclude" to listOf("app.excluded")))
            verify("tun", XrayHardening.apply(XrayConfigBuilder.build(config, bridge, profile)))
        }
        "Windows" -> {
            fun desktop(c: Config) = DesktopXrayConfig.withMetrics(DesktopXrayConfig.withBypass(c, listOf("excluded.exe")), 10990)
            verify("tun", desktop(DesktopXrayConfig.forTun(config, bridge, profile)))
            verify("proxy", desktop(DesktopXrayConfig.forProxy(config, bridge, 10991, 10992, profile)))
        }
        else -> error("Unknown platform $platform")
    }
}

// Use an HTTP CONNECT inlet in place of TUN. All destinations are local, including the negative controls.
private fun exerciseRoutes(binary: File, built: Config) {
    listener().use { bridge -> listener().use { direct -> listener().use { blocked -> listener().use { target ->
        val http = port()
        val out = built.objects("outbounds").toMutableList()
        val settings = out.first()["settings"].asObj()
        val server = settings.objects("servers").single()
        out[0] = out.first() + ("settings" to mapOf("servers" to listOf(server + ("port" to bridge.localPort))))
        val routing = built["routing"].asObj()
        val ports = mapOf("8100" to direct.localPort, "8101" to blocked.localPort, "8102" to target.localPort)
        val rules = routing.objects("rules").map { rule ->
            ports[rule["port"]]?.let { rule + ("port" to it.toString()) } ?: rule
        }
        val inlet = mapOf("tag" to built.objects("inbounds").first()["tag"], "protocol" to "http", "listen" to "127.0.0.1", "port" to http)
        val cfg = built.minus("metrics") + mapOf("inbounds" to listOf(inlet), "outbounds" to out, "routing" to (routing + ("rules" to rules)))
        val file = File.createTempFile("veil-routing-", ".json")
        try {
            file.writeText(Json.write(cfg))
            val proc = ProcessBuilder(binary.path, "run", "-c", file.path).inheritIO().start()
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                while (runCatching { Socket("127.0.0.1", http).close() }.isFailure) {
                    check(proc.isAlive && System.nanoTime() < deadline) { "Xray failed to start" }
                    Thread.sleep(50)
                }
                fun request(dest: ServerSocket) = Socket("127.0.0.1", http).use { client ->
                    client.soTimeout = 2500
                    val address = "127.0.0.1:${dest.localPort}"
                    client.getOutputStream().write("CONNECT $address HTTP/1.1\r\nHost: $address\r\n\r\nprobe".toByteArray())
                    client.getInputStream().bufferedReader().readText()
                }
                fun reply(server: ServerSocket, socks: Boolean) = thread(isDaemon = true) {
                    server.soTimeout = 4000
                    server.accept().use { s ->
                        s.soTimeout = 3000
                        val input = s.getInputStream()
                        val output = s.getOutputStream()
                        if (socks) {
                            check(input.read() == 5)
                            check(input.readNBytes(input.read()).contains(2.toByte()))
                            output.write(byteArrayOf(5, 2))
                            check(input.read() == 1)
                            check(String(input.readNBytes(input.read())) == "fixture-user")
                            check(String(input.readNBytes(input.read())) == "fixture-password")
                            output.write(byteArrayOf(1, 0))
                            check(input.readNBytes(8).contentEquals(byteArrayOf(5,1,0,1,127,0,0,1)))
                            check(input.read() * 256 + input.read() == target.localPort)
                            output.write(byteArrayOf(5,0,0,1,127,0,0,1,0,1))
                        }
                        check(String(input.readNBytes(5)) == "probe")
                        output.write(if (socks) "via-bridge".toByteArray() else "direct-ok".toByteArray())
                    }
                }
                val d = reply(direct, false)
                check(request(direct).endsWith("direct-ok"))
                d.join()
                val b = reply(bridge, true)
                check(request(target).endsWith("via-bridge"))
                b.join()
                fun expectSilent(server: ServerSocket) {
                    server.soTimeout = 300
                    try { server.accept().use { error("Unexpected connection to ${server.localPort}") } }
                    catch (_: java.net.SocketTimeoutException) { }
                }
                fun denied(dest: ServerSocket) {
                    try { request(dest) } catch (_: java.io.IOException) { /* closed or timed out */ }
                    expectSilent(dest)
                    check(proc.isAlive)
                }
                denied(blocked)
                expectSilent(bridge)
                bridge.close()
                denied(target)
            } finally {
                proc.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            }
        } finally { file.delete() }
    } } } }
}
