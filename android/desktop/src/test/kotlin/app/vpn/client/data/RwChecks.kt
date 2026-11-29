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
    val certificate = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
    val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    val server = MockWebServer()
    server.useHttps(serverTls.sslSocketFactory(), false)
    server.start()
    try {
        val values = mutableMapOf<String, String>()
        val storage = object : SessionStorage {
            override fun get(key: String) = values[key]
            override fun put(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        }
        val session = Session(storage)
        val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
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
        println("RW HTTPS adapter checks passed: login, bearer, balance, subscriptions, expired session, isolated subscription key, 2FA, top-up units")
    } finally { server.shutdown() }
}
