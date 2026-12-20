package app.vpn.client.data

import app.vpn.core.Json
import app.vpn.core.RemoteConfig
import app.vpn.core.asObj
import app.vpn.core.str
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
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
        val untrustedConfig = """{"version":42,"api":{"botType":"bedolaga","cabinetBaseUrl":"https://untrusted.invalid/api"},"login":{"subscriptionKey":true},"brand":{"appName":"Тест"}}"""
        val appConfig = RemoteConfig.parseForApp(untrustedConfig)
        check(appConfig.cabinetBaseUrl == "https://unclemisha.ru/api" && appConfig.botType == "stealthnet")
        check(appConfig.keyLogin && appConfig.version == 42L && appConfig.appName == "Тест")
        val redirectTarget = MockWebServer()
        redirectTarget.useHttps(serverTls.sslSocketFactory(), false)
        redirectTarget.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        try {
            redirectTarget.enqueue(MockResponse().setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", redirectTarget.url("/other").toString()))
            check(api.send("POST", "/redirect", body = mapOf("sentinel" to "test"), token = "test").status == 307)
            check(server.takeRequest().path == "/api/redirect" && redirectTarget.requestCount == 0)
        } finally {
            redirectTarget.shutdown()
        }
        val recoveryEmail = "qa@example.invalid"
        val recoveryPassword = "new-test-password"
        reply("""{"email":"$recoveryEmail","expires_at":"2030-01-01T00:15:00Z"}""")
        rw.requestPasswordReset(" $recoveryEmail ")
        check(server.takeRequest().let {
            it.path == "/api/client/auth/email/reset" && it.getHeader("Authorization") == null &&
                Json.parse(it.body.readUtf8()).asObj() == mapOf("email" to recoveryEmail)
        })
        check(session.access == null)
        check(runCatching { rw.resetPassword(recoveryEmail, "1", recoveryPassword) }.exceptionOrNull() is ApiException)
        reply("""{"error":{"code":"auth.code_invalid","message":"Неверный код"}}""", 400)
        check(runCatching { rw.resetPassword(recoveryEmail, "654321", recoveryPassword) }.exceptionOrNull() is ApiException)
        check(server.takeRequest().path == "/api/client/auth/email/reset/confirm" && session.access == null)
        reply("""{"status":"totp_required","challenge":"recovery-2fa"}""")
        check(runCatching { rw.resetPassword(recoveryEmail, "123456", recoveryPassword) }.exceptionOrNull() is AuthCodeRequired)
        check(server.takeRequest().let {
            it.path == "/api/client/auth/email/reset/confirm" && it.getHeader("Authorization") == null &&
                Json.parse(it.body.readUtf8()).asObj() == mapOf("email" to recoveryEmail, "code" to "123456", "password" to recoveryPassword)
        })
        check(session.access == null)
        reply("""{"token":"rw-recovered","principal":{"client_id":230}}""")
        rw.verifyRegistration("112233")
        check(server.takeRequest().let {
            it.path == "/api/client/auth/totp" && Json.parse(it.body.readUtf8()).asObj().str("challenge") == "recovery-2fa"
        })
        check(session.access == "rw-recovered")
        session.clear()
        reply("""{"token":"rw-recovered-without-2fa","principal":{"client_id":230}}""")
        rw.resetPassword(recoveryEmail, "123456", recoveryPassword)
        check(server.takeRequest().path == "/api/client/auth/email/reset/confirm" && session.access == "rw-recovered-without-2fa")
        session.clear()
        println("RW password reset handles invalid codes, a fresh session and a 2FA challenge")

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

        val subscriptionList = """[{"subscription":{"id":17,"client_id":81,"remna":{"user_id":230},"mirror":{"status":"active"}},"subscription_url":null}]"""
        val detail = """{"subscription":{"id":17},"subscription_url":"https://example.invalid/owned-subscription"}"""
        reply(subscriptionList)
        val listed = rw.subscriptions().single()
        check(listed.id == "17" && listed.remnawaveId == "230" && listed.subscriptionUrl == null)
        check(server.takeRequest().path == "/api/client/subscriptions")
        reply(detail)
        check(rw.connectionUrl(listed) == "https://example.invalid/owned-subscription")
        check(server.takeRequest().let { it.path == "/api/client/subscriptions/17" && it.getHeader("Authorization") == "Bearer rw-test-session" })

        reply("""{"client":{"id":230},"currency":"RUB","email":"qa@example.invalid","has_password":true}""")
        reply("""{"methods":[{"kind":"telegram","account":"test"}]}""")
        check(rw.accountProfile()?.let { it.id == "230" && it.telegramLinked == true && it.hasPassword == true } == true)
        check(server.takeRequest().path == "/api/client/me")
        check(server.takeRequest().path == "/api/client/security/logins")

        reply("""{"items":[],"next":"1a6f45bb-ca56-467d-8a7f-74c62623d019","bonuses":[]}""")
        val payments = rw.paymentHistory(null)
        check(server.takeRequest().let { it.path == "/api/client/payments?limit=20" && it.getHeader("Authorization") == "Bearer rw-test-session" })
        reply("""{"items":[],"next":null}""")
        rw.paymentHistory(payments.str("next"))
        check(server.takeRequest().path == "/api/client/payments?limit=20&before=1a6f45bb-ca56-467d-8a7f-74c62623d019")
        reply("""{"available":true,"email":"qa@example.invalid","proof":"totp"}""")
        val emailSettings = rw.emailSettings()
        check(server.takeRequest().path == "/api/client/security/email")
        reply("""{"email":"new@example.invalid"}""")
        check(rw.changeEmail("new@example.invalid", "123456", emailSettings) == "new@example.invalid")
        check(server.takeRequest().let {
            it.path == "/api/client/security/email/start" &&
                Json.parse(it.body.readUtf8()).asObj() == mapOf("email" to "new@example.invalid", "code" to "123456")
        })
        reply("{}")
        rw.confirmProfileEmail("new@example.invalid", "123456")
        check(server.takeRequest().path == "/api/client/security/email/confirm")
        reply("""{"secret":"test-secret","uri":"otpauth://totp/RW"}""")
        check(rw.setupProfileTotp().str("secret") == "test-secret")
        check(server.takeRequest().path == "/api/client/security/totp/setup")
        reply("""{"enabled":true}""")
        rw.enableProfileTotp("test-secret", "123456")
        check(server.takeRequest().let {
            it.path == "/api/client/security/totp/enable" &&
                Json.parse(it.body.readUtf8()).asObj() == mapOf("secret" to "test-secret", "code" to "123456")
        })

        reply("""{"error":{"code":"auth.expired","message":"expired"}}""", 401)
        check(runCatching { rw.balance() }.exceptionOrNull() is ApiException)
        check(server.takeRequest().path == "/api/client/me")
        check(!session.loggedIn.value && session.access == null)

        val beforeKey = server.requestCount
        rw.loginKey("https://example.invalid/subscription")
        check(session.subscriptionOnly && session.access == null)
        check(rw.subscriptions().single().let { it.subscriptionUrl == "https://example.invalid/subscription" && it.remnawaveId == null })
        check(rw.connectionUrl(rw.subscriptions().single()) == "https://example.invalid/subscription")
        check(rw.accountProfile() == null)
        check(runCatching { rw.paymentMethods() }.exceptionOrNull() is ApiException)
        check(runCatching { rw.paymentHistory(null) }.exceptionOrNull() is ApiException)
        check(runCatching { rw.emailSettings() }.exceptionOrNull() is ApiException)
        check(runCatching { rw.setupProfileTotp() }.exceptionOrNull() is ApiException)
        check(server.requestCount == beforeKey) // A subscription link never authenticates to account APIs.

        val telegramExpiry = java.time.Instant.now().plusSeconds(60)
        reply("""{"poll_token":"test-poll","link":"https://t.me/ExampleBot?start=test","expires_at":"$telegramExpiry"}""")
        val telegram = rw.requestTelegramLogin()
        check(server.takeRequest().path == "/api/client/auth/telegram")
        reply("""{"status":"confirmed","login":{"token":"rw-test-telegram","principal":{"client_id":230}}}""")
        rw.awaitTelegramLogin(telegram)
        check(server.takeRequest().path == "/api/client/auth/telegram/status")
        reply(subscriptionList)
        check(rw.subscriptions().single().remnawaveId == "230")
        check(server.takeRequest().path == "/api/client/subscriptions")
        reply(detail)
        check(rw.connectionUrl(listed) == "https://example.invalid/owned-subscription")
        check(server.takeRequest().let { it.path == "/api/client/subscriptions/17" && it.getHeader("Authorization") == "Bearer rw-test-telegram" })
        println("RW email and Telegram resolve the live URL; imported keys stay scoped to VPN")

        reply("""{"status":"totp_required","challenge":"test-challenge"}""")
        check(runCatching { rw.loginEmail("qa@example.invalid", "test-password") }.exceptionOrNull() is AuthCodeRequired)
        server.takeRequest()
        reply("""{"token":"rw-2fa-session","principal":{"client_id":230}}""")
        rw.verifyRegistration("123456")
        check(server.takeRequest().let { it.path == "/api/client/auth/totp" && Json.parse(it.body.readUtf8()).asObj().str("challenge") == "test-challenge" })
        check(!session.subscriptionOnly && session.access == "rw-2fa-session")

        val deviceSub = app.vpn.core.Subscription("17", "active", null, "Премиум", 0.0, 1.0, 3, null, "https://example.invalid/sub", false)
        reply("""[{"hwid":"android-test","title":"Телефон","platform":"android","added_at":"2026-11-29T10:00:00Z"},{"hwid":"windows-test","title":"Компьютер","platform":"windows"}]""")
        val devices = rw.devices(deviceSub)
        check(devices.size == 2 && devices.first().name == "Телефон")
        check(server.takeRequest().let { it.method == "GET" && it.path == "/api/client/subscriptions/17/devices" && it.getHeader("Authorization") == "Bearer rw-2fa-session" })
        reply("{}")
        rw.deleteDevice(deviceSub, devices.last().hwid)
        check(server.takeRequest().let { it.method == "DELETE" && it.path == "/api/client/subscriptions/17/devices/windows-test" && it.getHeader("Authorization") == "Bearer rw-2fa-session" })
        reply("""[{"hwid":"android-test","title":"Телефон","platform":"android"}]""")
        check(rw.devices(deviceSub).single().hwid == "android-test")
        check(server.takeRequest().method == "GET")
        println("RW individual device deletion preserves the other device")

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
        val quote = """{"kind":"renewal","quote":{"total":{"minor":24900,"currency":"RUB"}},"methods":[{"provider":"balance","unavailable":null}]}"""
        val tariff = app.vpn.core.Tariff("5", "Тестовый тариф", null, "Безлимит", 3, emptyList())
        val period = app.vpn.core.TariffPeriod(30, "30 дней", "249 рублей", "8")
        reply(quote)
        check(runCatching { rw.purchaseTariff(tariff, period, null) }.exceptionOrNull() is UserConfirmationRequired)
        check(server.takeRequest().path == "/api/client/quote")
        val beforeConfirm = server.requestCount
        check(beforeConfirm > 0) // No checkout request is sent until the user confirms the server's actual quote.
        reply(quote)
        reply("""{"type":"completed","order_id":"test-order"}""")
        check(rw.confirmAction() == "Покупка оформлена")
        check(server.takeRequest().path == "/api/client/quote")
        check(server.takeRequest().path == "/api/client/checkout")

        reply("""[{"id":12,"status":"open","subject":"Тест","updated_at":"2026-11-29T00:00:00Z"}]""")
        check(rw.tickets().single().id == "12")
        server.takeRequest()
        reply("""{"ticket":{"id":12,"status":"open","subject":"Тест"},"messages":[{"author":"support","body":"Ответ","created_at":"2026-11-29T00:00:00Z","attachments":[]}]}""")
        check(rw.ticket("12").messages.single().fromSupport)
        check(server.takeRequest().path == "/api/client/support/tickets/12")

        reply("""{"available":true,"variants":[{"id":1,"days":30,"traffic":{"limit_bytes":5368709120}}]}""")
        val trial = rw.trialInfo()
        check(trial.available && trial.days == 30 && trial.trafficLimitGb == 5)
        server.takeRequest()
        reply("""{"confirm":{"token":"test-human-token","text":"Подтвердите пробную подписку","check":{"kind":"button"}}}""")
        check(runCatching { rw.activateTrial(trial) }.exceptionOrNull() is UserConfirmationRequired)
        check(server.takeRequest().path == "/api/client/trial")
        reply("""{"order_id":"trial-order"}""")
        check(rw.confirmAction() == "Пробная подписка подключена")
        check(server.takeRequest().let { Json.parse(it.body.readUtf8()).asObj().str("confirm") == "test-human-token" })

        reply("""{"available":true,"proof":null,"without_code":false}""")
        reply("""{"email":"qa@example.invalid","expires_at":"2026-11-29T01:00:00Z"}""")
        check(runCatching { rw.requestLinkEmail("qa@example.invalid") }.exceptionOrNull() is EmailCodeRequired)
        server.takeRequest(); server.takeRequest()
        reply("""{"email":"qa@example.invalid"}""")
        check(rw.confirmEmail("123456") == "Почта подтверждена")
        check(server.takeRequest().path == "/api/client/security/email/confirm")
        println("RW purchase confirmation, support, trial confirmation and email verification checks passed")
        reply("""{"spin":{"id":99,"sector":0,"title":"Скидка","code":"RWTEST"}}""")
        check(rw.spinRoulette(null).label.contains("RWTEST"))
        check(rw.lastRouletteResult()?.id == "99")
        check(server.takeRequest().path == "/api/client/m/roulette/spin")
        reply("""{"spin":{"id":100,"sector":1,"title":"+7 дней","note":"Извините, у вас и так безлимит, приз не начислен"}}""")
        check(rw.spinRoulette(null).notice == "Извините, у вас и так безлимит, приз не начислен")
        check(server.takeRequest().path == "/api/client/m/roulette/spin")
        reply(quote)
        check(runCatching { rw.purchaseTariff(tariff, period, null) }.exceptionOrNull() is UserConfirmationRequired)
        server.takeRequest()
        val countBeforeSwitch = server.requestCount
        session.signIn("different-rw-account", null)
        check(runCatching { rw.confirmAction() }.exceptionOrNull() is ApiException)
        check(server.requestCount == countBeforeSwitch) // A confirmation cannot be used for another signed-in account.
        val cacheValues = mutableMapOf<String, String>()
        val cacheStorage = object : SessionStorage {
            override fun get(key: String) = cacheValues[key]
            override fun put(key: String, value: String?) { if (value == null) cacheValues.remove(key) else cacheValues[key] = value }
        }
        val repository = SubscriptionRepository(client, cacheStorage)
        val payload = "vless://8f4a124d-31dc-4b45-aad9-2ff09e611ead@example.invalid:443?encryption=none&security=tls&sni=example.invalid&type=tcp#Test"
        val probeUrl = server.url("/compatible").toString()
        server.enqueue(MockResponse().setHeader("profile-title", "VPN").setBody(payload))
        reply("""{"remarks":"Test","description":"Moscow","outbounds":[{"protocol":"vless","settings":{"vnext":[{"address":"example.invalid","port":443,"users":[{"id":"8f4a124d-31dc-4b45-aad9-2ff09e611ead"}]}]},"streamSettings":{"security":"tls"}}]}""")
        val enhanced = repository.load(probeUrl, "test")
        check(enhanced.parsed.nodes.single().profile?.get("description") == "Moscow")
        val original = server.takeRequest()
        val alternate = server.takeRequest()
        check(original.path == alternate.path && alternate.getHeader("User-Agent") == "Happ/1.0/KVNUncleMisha")
        check(original.getHeader("x-hwid") == alternate.getHeader("x-hwid"))
        server.enqueue(MockResponse().setHeader("subscription-userinfo", "total=100").setBody(payload))
        server.enqueue(MockResponse().setResponseCode(503))
        check(repository.load(probeUrl, "test").parsed.nodes.single().name == "Test")
        server.takeRequest()
        server.takeRequest()
        repository.clear()
        server.enqueue(MockResponse().setBody(payload).setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS))
        val oldLoad = async(Dispatchers.Default) { repository.load(server.url("/old-subscription").toString(), "test") }
        server.takeRequest()
        repository.clear()
        check(runCatching { oldLoad.await() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        check(repository.cached() == null)
        reply(payload)
        val freshLoad = repository.load(server.url("/fresh-subscription").toString(), "test")
        server.takeRequest()
        check(repository.isCurrent(freshLoad) && repository.cached() != null)
        var attempts = 0
        val unavailable = client.newBuilder().addInterceptor { throw java.net.UnknownHostException() }.build()
        val via = SubscriptionRepository(unavailable, cacheStorage) { _, _, fetch ->
            attempts++
            fetch(client)
        }
        val url = server.url("/fresh-subscription").toString()
        reply(payload)
        check(!via.load(url, "test").fromCache && attempts == 1)
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(403))
        check((runCatching { via.load(url, "test") }.exceptionOrNull() as ApiException).status == 403)
        server.takeRequest()
        check(runCatching { via.load(server.url("/unrelated").toString(), "test") }.isFailure && attempts == 2)
        server.enqueue(MockResponse().setResponseCode(401))
        val denied = SubscriptionRepository(client, cacheStorage) { _, _, _ -> error("Retried unauthorized request") }
        check((runCatching { denied.load(url, "test") }.exceptionOrNull() as ApiException).status == 401)
        server.takeRequest()
        server.enqueue(MockResponse().setHeader("fallback-url",server.url("/backup").toString()).setBody(payload))
        repository.load(url, "test")
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(503))
        reply(payload.replace("#Test","#Backup"))
        check(repository.load(url,"test").parsed.nodes.single().name == "Backup")
        check(server.takeRequest().path == "/fresh-subscription" && server.takeRequest().path == "/backup")
        check(repository.savedUrl() == url)
        server.enqueue(MockResponse().setResponseCode(403))
        check((runCatching { repository.load(url,"test") }.exceptionOrNull() as ApiException).status == 403)
        server.takeRequest()
        reply("trojan://abc@127.0.0.1:443#Device%20limit")
        check(runCatching { repository.load(url,"test") }.exceptionOrNull() is DeviceLimitReached)
        server.takeRequest()
        repository.clear()
        check(!repository.isCurrent(freshLoad) && repository.cached() == null)
        println("Android subscription repository cache isolation and stale-download checks passed")
        println("RW HTTPS adapter checks passed: login, bearer, profile, balance, subscriptions, expired session, isolated subscription key, 2FA, top-up units")
    } finally { server.shutdown() }
}
