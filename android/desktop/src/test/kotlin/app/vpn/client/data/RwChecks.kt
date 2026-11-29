package app.vpn.client.data

import app.vpn.core.Json
import app.vpn.core.asObj
import app.vpn.core.str
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/** Exercises the actual shared adapter through HTTPS without creating production accounts. */
fun main() = runBlocking {
    val certificate = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
    val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    val server = MockWebServer()
    server.useHttps(serverTls.sslSocketFactory(), false)
    server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
    try {
        val values = mutableMapOf<String, String>()
        val storage = object : SessionStorage {
            override fun get(key: String) = values[key]
            override fun put(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        }
        val session = Session(storage)
        val client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        val api = ApiTransport(client) { server.url("/api").toString().trimEnd('/') }
        val rw = RwBackend(api, session)
        fun reply(body: String, status: Int = 200) { server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)) }
        reply("""{"token":"rw-test-session","principal":{"client_id":230}}""")
        rw.loginEmail("qa@example.invalid", "test-password")
        check(server.takeRequest().let { it.path == "/api/client/auth/email/password" && it.getHeader("Authorization") == null })
        check(session.loggedIn.value && session.access == "rw-test-session")

        reply("""{"client":{"id":230},"balance":{"minor":30025,"currency":"RUB"},"currency":"RUB","has_password":true}""")
        check(rw.balance().label.startsWith("300,25"))
        check(server.takeRequest().let { it.path == "/api/client/me" && it.getHeader("Authorization") == "Bearer rw-test-session" })
        reply("[]")
        check(rw.subscriptions().isEmpty())
        check(server.takeRequest().path == "/api/client/subscriptions")

        reply("""{"client":{"id":230},"currency":"RUB","email":"qa@example.invalid","has_password":true}""")
        reply("""{"methods":[{"kind":"telegram","account":"test"}]}""")
        check(rw.accountProfile()?.let { it.id == "230" && it.telegramLinked == true && it.hasPassword == true } == true)
        check(server.takeRequest().path == "/api/client/me")
        check(server.takeRequest().path == "/api/client/security/logins")

        reply("""{"error":{"code":"auth.expired","message":"expired"}}""", 401)
        check(runCatching { rw.balance() }.exceptionOrNull() is ApiException)
        check(server.takeRequest().path == "/api/client/me")
        check(!session.loggedIn.value && session.access == null)

        val beforeKey = server.requestCount
        rw.loginKey("https://example.invalid/subscription")
        check(session.subscriptionOnly && session.access == null)
        check(rw.subscriptions().single().subscriptionUrl == "https://example.invalid/subscription")
        check(rw.accountProfile() == null)
        check(runCatching { rw.paymentMethods() }.exceptionOrNull() is ApiException)
        check(server.requestCount == beforeKey) // A subscription link never authenticates to account APIs.

        reply("""{"status":"totp_required","challenge":"test-challenge"}""")
        check(runCatching { rw.loginEmail("qa@example.invalid", "test-password") }.exceptionOrNull() is AuthCodeRequired)
        server.takeRequest()
        reply("""{"token":"rw-2fa-session","principal":{"client_id":230}}""")
        rw.verifyRegistration("123456")
        check(server.takeRequest().let { it.path == "/api/client/auth/totp" && Json.parse(it.body.readUtf8()).asObj().str("challenge") == "test-challenge" })
        check(!session.subscriptionOnly && session.access == "rw-2fa-session")

        reply("""{"type":"redirect","pay_url":"https://example.invalid/pay"}""")
        rw.createTopUp(300, app.vpn.core.PaymentMethod("test:card", "Test"))
        check(server.takeRequest().let { it.path == "/api/client/topup" && Json.parse(it.body.readUtf8()).asObj().str("amount") == "300" })
        reply("""{"code":"TESTCODE","bot_link":"https://t.me/TestBot?start=ref_TESTCODE","invited":3,"earned":{"minor":25000,"currency":"RUB"},"levels":[20,5,0]}""")
        val referral = checkNotNull(rw.referralInfo())
        check(server.takeRequest().path == "/api/client/m/referral/me")
        check(referral.siteUrl == server.url("/?ref=TESTCODE").toString())
        check(referral.botUrl == "https://t.me/TestBot?start=ref_TESTCODE")
        for (url in listOf(referral.siteUrl!!, referral.botUrl!!, "https://example.invalid/my-subscription")) {
            val matrix = app.vpn.client.ui.encodeQr(url, 768)
            val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix[i % matrix.width, i / matrix.width]) -16777216 else -1 }
            val bitmap = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(matrix.width, matrix.height, pixels)))
            check(com.google.zxing.MultiFormatReader().decode(bitmap).text == url)
        }
        println("RW referral links and subscription QR round-trip checks passed")
        println("RW HTTPS adapter checks passed: login, bearer, profile, balance, subscriptions, expired session, isolated subscription key, 2FA, top-up units")
    } finally { server.shutdown() }
}
