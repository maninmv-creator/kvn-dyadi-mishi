package app.vpn.core

import java.io.File
import java.util.Base64
import kotlin.system.exitProcess

private var failed = 0
private var passed = 0

private fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
    if (ok) passed++ else { failed++; println("FAIL $name ${detail()}") }
}

private fun <T> eq(name: String, actual: T, expected: T) = check(name, actual == expected) { "\n  получено: $actual\n  ожидалось: $expected" }

private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

/** Аргумент — путь к shared/fixtures. Запуск: ./gradlew :core:coreChecks */
fun main(args: Array<String>) {
    val sing = SubscriptionParser.parse("""{"outbounds":[
        {"type":"selector","tag":"auto","outbounds":["Test"]},
        {"type":"vless","tag":"Test","server":"one.example","server_port":443,"uuid":"00000000-0000-4000-8000-000000000001",
        "tls":{"enabled":true,"reality":{"enabled":true,"public_key":"example"}},"transport":{"type":"grpc","service_name":"test"}},
        {"type":"trojan","tag":"B","server":"two.example","server_port":443,"password":"test","tls":{"enabled":true}},
        {"type":"trojan","server":"invalid.example","server_port":443,"password":"test","tls":{"enabled":true,"insecure":true}},
        {"type":"vmess","server":"chain.example","server_port":443,"uuid":"test","detour":"Test"}
    ]}""")
    eq("sing-box: compatible endpoints only", sing.nodes.map { it.name }, listOf("Test","B"))
    eq("sing-box: reject insecure TLS and chains", sing.skipped, 2)
    val sample = sing.nodes.first()
    eq("transport", sample.transportLabel, "VLESS · Reality · gRPC")
    val rich = sample.copy(profile = sample.profile.orEmpty() + ("description" to "Москва"))
    check("search across fields", rich.matchesSearch("моск grpc vless"))
    check("no owned probe", !SubscriptionCompatibility.probe("SUB.unclemisha.ru.", sing.nodes))
    check("external probe", SubscriptionCompatibility.probe("provider.example", sing.nodes))
    check("keep nodes", !SubscriptionCompatibility.improves(sing.nodes, listOf(rich)))
    check("duplicates", !SubscriptionCompatibility.improves(sing.nodes, listOf(rich,rich)))
    check("take richer", SubscriptionCompatibility.improves(sing.nodes, listOf(rich,sing.nodes.last())))
    check("unchanged", !SubscriptionCompatibility.improves(sing.nodes, sing.nodes))
    val restricted = DesktopXrayConfig.forSelected(DesktopXrayConfig.forTun(emptyMap(), sample.outbound), listOf("browser.exe"))
    val scoped = restricted["routing"].asObj()["rules"].asList().map { it.asObj() }
    eq("DNS first", scoped.first().str("outboundTag"), "dns-out")
    eq("selected only", scoped[1].strings("process"), listOf("browser.exe"))
    eq("direct otherwise", scoped.last().str("outboundTag"), "direct")
    check("empty selection rejected", runCatching { DesktopXrayConfig.forSelected(restricted, emptyList()) }.isFailure)

    eq("Hysteria2",SubscriptionParser.parse("hy2://pass@example.org:443?sni=example.org").nodes.single().protocol,"hysteria")
    eq("SOCKS5",SubscriptionParser.parse("socks5://example.org:1080").nodes.single().protocol,"socks")
    val wireKey = b64("a".repeat(32))
    val conf = "[Interface]\nPrivateKey=$wireKey\nAddress=10.10.0.2/32\n[Peer]\nPublicKey=$wireKey\nAllowedIPs=0.0.0.0/0\nEndpoint=example.org:443"
    eq("WireGuard conf", SubscriptionParser.parse(conf).nodes.single().protocol,"wireguard")
    val awgLink = "awg://" + b64(conf.replace("[Peer]","Jc=3\n[Peer]")) + "#Test"
    eq("AWG import", SubscriptionParser.parse(awgLink).nodes.single().protocol,"amneziawg")
    eq("WireGuard URL",SubscriptionParser.parse("wg://$wireKey@example.org:443?publickey=$wireKey&address=10.10.0.2/32").nodes.size,1)
    val multi = """{"outbounds":[{"protocol":"trojan","settings":{"servers":[{"address":"example.org","port":443}]}}]}"""
    eq("Mixed formats",SubscriptionParser.parse(b64("$multi\n$awgLink\n$multi")).nodes.size,3)
    eq("Provider notice",SubscriptionParser.parse("trojan://abc@127.0.0.1:443#Expired").notices.single(),"Expired")
    eq("Bad WG key",SubscriptionParser.parse(conf.replace(wireKey,"bad")).nodes.size,0)
    val fixtures = File(args.firstOrNull() ?: "../shared/fixtures")

    val rwMe = Json.parse("""{"client":{"id":230,"locale":"ru"},"balance":{"minor":30025,"currency":"RUB"},"currency":"RUB","has_password":true,"email":"qa@example.invalid"}""")
    check("RW minor-unit balance", RwMapper.balance(rwMe).label.startsWith("300,25"))
    eq("RW profile numeric ID", RwMapper.profile(rwMe, true).id, "230")
    eq("RW password state", RwMapper.profile(rwMe, true).hasPassword, true)
    val rwSubs = RwMapper.subscriptions(Json.parse("""[{"status":"expiring","subscription_url":"https://example.invalid/sub","tariff":{"name":"Премиум"},"subscription":{"id":386,"tariff_id":5,"kind":"paid","mirror":{"traffic_limit_bytes":5368709120,"traffic_used_bytes":1073741824,"hwid_limit":3,"expire_at":"2026-12-01T00:00:00Z"}}}]"""))
    eq("RW subscription ID", rwSubs.single().id, "386")
    eq("RW expiring remains usable", rwSubs.single().isUsable, true)
    eq("RW traffic bytes", rwSubs.single().trafficLimitGb, 5.0)
    eq("RW traffic used", rwSubs.single().trafficUsedGb, 1.0)
    eq("RW device limit", rwSubs.single().deviceLimit, 3)
    val longRouletteSubs = rwSubs.map { it.copy(endDate = "2200-01-01T00:00:00Z") }
    val roulette = RwMapper.roulette(Json.parse("""{"ready":true,"spins":{"total":1}}"""), longRouletteSubs)
    check("RW roulette uses server eligibility for long subscriptions", roulette.canSpin)
    val noPrize = RwMapper.rouletteResult(Json.parse("""{"spin":{"id":42,"sector":2,"title":"+7 дней","note":"Извините, у вас и так безлимит, приз не начислен"}}"""))
    eq("RW roulette preserves selected sector and no-prize message", noPrize.sectorId to noPrize.notice,
        "2" to "Извините, у вас и так безлимит, приз не начислен")
    check("RW roulette promo code stays in history", RwMapper.roulette(Json.parse("""{"history":[{"title":"Скидка","code":"RWTEST"}]}"""), emptyList()).history.single().contains("RWTEST"))
    eq("RW no fabricated subscriptions", RwMapper.subscriptions(emptyList<Any>()), emptyList<Subscription>())
    val rwTariffs = RwMapper.tariffs(Json.parse("""{"tariffs":[{"tariff":{"id":5,"name":"Тест","devices":{"included":3},"traffic":{"limit_bytes":null}},"periods":[{"period_id":8,"days":30,"price":{"minor":24900,"currency":"RUB"}}]}]}"""))
    eq("RW tariff period ID", rwTariffs.tariffs.single().periods.single().optionId, "8")
    check("RW tariff price units", rwTariffs.tariffs.single().periods.single().priceLabel.startsWith("249,00"))

    val pairCode = "TESTC2DE"
    val pairSid = ByteArray(16) { it.toByte() }
    val generator = TvPairing.generator("TESTCODE", pairSid, TvTarget.INCY).compress().toByteArray()
    eq("INCY CPace generator", generator.joinToString("") { "%02x".format(it) },
        "def51453cb5cfdb7d78e667cf7575060841474e063f5e39ea28f14fd9340042f")
    eq("INCY QR", TvPairing.code("incy://tv-pair/DZ78QMRM", TvTarget.INCY), "DZ78QMRM")
    eq("Reject another provider's QR", TvPairing.code("https://example.org/DZ78QMRM", TvTarget.INCY), null)
    val sender = TvPairing.keyPair(pairCode, pairSid, TvTarget.KVN)
    val receiver = TvPairing.keyPair(pairCode, pairSid, TvTarget.KVN)
    val subscription = "https://example.org/sub/test"
    val encrypted = sender.encrypt(receiver.point, subscription.toByteArray())
    eq("TV transfer round trip", receiver.decrypt(sender.point, encrypted).decodeToString(), subscription)
    encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
    check("TV transfer rejects tampering", runCatching { receiver.decrypt(sender.point, encrypted) }.isFailure)

    val goldens = fixtures.listFiles { f -> f.name.endsWith(".input.json") }.orEmpty()
    check("есть эталоны", goldens.size >= 2)
    for (f in goldens) {
        val input = Json.parse(f.readText()).asObj()
        val expected = Json.parse(File(f.path.replace(".input.", ".expected.")).readText())
        val built = XrayConfigBuilder.build(input["config"].asObj(), input["outbound"].asObj())
        eq("эталон ${f.name}", Json.parse(Json.write(built)), expected)
    }

    val tricky = linkedMapOf("a" to "кавычка \" и \\ \n", "n" to 12L, "d" to 1.5, "l" to listOf(true, null))
    eq("JSON туда и обратно", Json.parse(Json.write(tricky)), tricky as Any?)
    eq("JSON unicode", Json.parse("\"\\u0416\""), "Ж" as Any?)
    for (bad in listOf("{", "[1,", "{\"a\":}", "tru", "1 2", "\"x")) check("битый JSON $bad", runCatching { Json.parse(bad) }.isFailure)

    val reality = "vless://11111111-1111-4111-8111-111111111111@a.example.com:443?type=tcp&security=reality&pbk=KEY&sid=ab&sni=x.com&fp=chrome&flow=xtls-rprx-vision&encryption=none#%D0%9D%D0%BB"
    val n = SubscriptionParser.parseLink(reality)!!
    eq("vless имя", n.name, "Нл")
    eq("vless адрес", n.address to n.port, "a.example.com" to 443)
    val s = n.outbound["streamSettings"].asObj()
    eq("reality ключ", s["realitySettings"].asObj().str("publicKey"), "KEY")
    eq("reality sid", s["realitySettings"].asObj().str("shortId"), "ab")
    eq("vless flow", n.outbound["settings"].asObj()["vnext"].asList()[0].asObj()["users"].asList()[0].asObj().str("flow"), "xtls-rprx-vision")

    val ws = SubscriptionParser.parseLink("vless://id@[2001:db8::1]:8443?type=ws&security=tls&path=%2Fp%3Fed%3D2048&host=h.example.com&sni=s.example.com&alpn=h2,http%2F1.1")!!
    eq("ipv6", ws.address, "2001:db8::1")
    val wss = ws.outbound["streamSettings"].asObj()
    eq("ws path", wss["wsSettings"].asObj().str("path"), "/p?ed=2048")
    eq("alpn", wss["tlsSettings"].asObj().strings("alpn"), listOf("h2", "http/1.1"))

    val xh = SubscriptionParser.parseLink("vless://id@h.example.com:443?type=xhttp&security=tls&path=%2Fx&mode=auto&extra=%7B%22xmux%22%3A%7B%22maxConcurrency%22%3A16%7D%7D")!!
    eq("xhttp extra", xh.outbound["streamSettings"].asObj()["xhttpSettings"].asObj()["extra"].asObj()["xmux"].asObj().long("maxConcurrency"), 16L)
    val grpc = SubscriptionParser.parseLink("trojan://pass%40word@h.example.com:443?type=grpc&serviceName=svc&sni=h.example.com&mode=multi#T")!!
    eq("trojan пароль", grpc.outbound["settings"].asObj()["servers"].asList()[0].asObj().str("password"), "pass@word")
    eq("trojan по умолчанию TLS", grpc.outbound["streamSettings"].asObj().str("security"), "tls")
    eq("grpc multi", grpc.outbound["streamSettings"].asObj()["grpcSettings"].asObj().bool("multiMode"), true)

    val plus = SubscriptionParser.parseLink("trojan://a+b@h.example.com:443#x")!!
    eq("плюс в пароле не становится пробелом", plus.outbound["settings"].asObj()["servers"].asList()[0].asObj().str("password"), "a+b")

    val vm = SubscriptionParser.parseLink("vmess://" + b64("""{"v":"2","ps":"VM","add":"v.example.com","port":"443","id":"uuid","aid":"0","scy":"auto","net":"ws","type":"none","host":"h","path":"/w","tls":"tls","sni":"v.example.com"}"""))!!
    eq("vmess", Triple(vm.name, vm.port, vm.outbound["streamSettings"].asObj()["wsSettings"].asObj().str("path")), Triple("VM", 443, "/w"))

    val sip = SubscriptionParser.parseLink("ss://" + b64("aes-256-gcm:secret") + "@s.example.com:8388#SS")!!
    eq("ss SIP002", sip.outbound["settings"].asObj()["servers"].asList()[0].asObj().str("password"), "secret")
    val plainSs = SubscriptionParser.parseLink("ss://2022-blake3-aes-128-gcm:abc%2Fdef%3D%3D@s.example.com:8388#S")!!
    eq("ss без base64", plainSs.outbound["settings"].asObj()["servers"].asList()[0].asObj().str("password"), "abc/def==")
    val oldSs = SubscriptionParser.parseLink("ss://" + b64("aes-128-gcm:p@ss@o.example.com:443") + "#Old")!!
    eq("ss старого вида", oldSs.address to oldSs.outbound["settings"].asObj()["servers"].asList()[0].asObj().str("password"), "o.example.com" to "p@ss")

    for (bad in listOf("vless://@h:443", "vless://id@h", "vless://id@h:99999", "trojan://p@h:443?security=weird", "vless://id@h:443?type=kcp", "vless://id@h:443?security=reality", "ss://%%%", "http://x", "vmess://notjson", "ss://bad@h:1?plugin=obfs")) {
        check("битая ссылка $bad", runCatching { SubscriptionParser.parseLink(bad) }.getOrNull() == null)
    }

    val list = "$reality\nunknown://x\n\n# комментарий\ntrojan://p@h.example.com:443#T"
    val fromBase64 = SubscriptionParser.parse(b64(list))
    eq("base64-подписка", fromBase64.nodes.size to fromBase64.skipped, 2 to 1)
    eq("url-safe base64", SubscriptionParser.parse(b64(list).replace('+', '-').replace('/', '_').trimEnd('=')).nodes.size, 2)
    eq("обычный список", SubscriptionParser.parse(list).nodes.size, 2)
    eq("пустая подписка", SubscriptionParser.parse("  ").nodes.size, 0)
    eq("одинаковые узлы получают разные id", SubscriptionParser.parse("$reality\n$reality").nodes.map { it.id }.toSet().size, 2)

    val profile = """[{"remarks":"NL","outbounds":[{"tag":"direct","protocol":"freedom"},{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"j.example.com","port":443,"users":[{"id":"u"}]}]},"streamSettings":{"network":"tcp"}}]},
      {"remarks":"SS","outbounds":[{"protocol":"shadowsocks","settings":{"servers":[{"address":"s.example.com","port":1,"method":"m","password":"p"}]}}]},
      {"remarks":"нет прокси","outbounds":[{"protocol":"freedom"}]},
      {"remarks":"цепочка","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"c.example.com","port":443}]},"streamSettings":{"sockopt":{"dialerProxy":"next"}}}]}]"""
    val j = SubscriptionParser.parse(profile)
    eq("JSON-профили", j.nodes.map { it.name } to j.skipped, listOf("NL", "SS") to 2)

    val meta = SubscriptionParser.parseMeta(mapOf(
        "subscription-userinfo" to "upload=10; download=20; total=100; expire=1700000000",
        "profile-title" to "base64:" + b64("Мой VPN"),
        "profile-update-interval" to "12",
        "announce" to "plain",
    ))
    eq("заголовки", listOf(meta.uploadBytes, meta.downloadBytes, meta.totalBytes, meta.expireEpochSeconds), listOf(10L, 20L, 100L, 1700000000L))
    eq("заголовок title", meta.title, "Мой VPN")
    eq("заголовок interval", meta.updateIntervalHours, 12)

    val remnaHeaders = mapOf(
        "subscription-userinfo" to "download=20; expire=1700000000",
        "x-remnawave-user-id" to "230",
        "set-cookie" to "unused",
    )
    val encodedMeta = SubscriptionParser.encodeMetaHeaders(remnaHeaders)
    val cachedMeta = SubscriptionParser.decodeMetaHeaders(encodedMeta)
    eq("Remnawave ID после восстановления кэша", cachedMeta.remnawaveUserId, "230")
    check("служебные заголовки не сохраняются", "set-cookie" !in encodedMeta)
    eq("остаток срока округляется до дня", cachedMeta.remainingDays(1699999999), 1L)
    eq("истёкшая подписка", cachedMeta.remainingDays(1700000000), 0L)
    eq("подписка без срока", SubscriptionParser.parseMeta(mapOf("subscription-userinfo" to "expire=0")).remainingDays(1699999999), null)
    eq("старый кэш без заголовков", SubscriptionParser.decodeMetaHeaders(null).remnawaveUserId, null)
    eq("ID не подменяется UUID или шаблоном", listOf("abcd-1234", "{{ID}}", "-1", "0").map {
        SubscriptionParser.parseMeta(mapOf("x-remnawave-user-id" to it)).remnawaveUserId
    }, listOf(null, null, null, null))

    val rc = RemoteConfig.parse(File(fixtures.parentFile, "default-config.json").readText())
    eq("конфиг редактора", rc.appName to rc.color("primary"), "КВН от дяди Миши" to "#d6a363")
    eq("пустой конфиг даёт значения по умолчанию", RemoteConfig.parse("{}").text("connect"), "Подключить")

    val settings = ExpirySettings(listOf(7, 3, 1), true)
    val day = 86_400L
    val w = ExpiryWatch("s1", "Базовый", 100 * day)
    eq("срок ещё далеко", ExpiryPlanner.plan(w, 100 * day - 8 * day, settings, emptySet()), null)
    val at7 = ExpiryPlanner.plan(w, 100 * day - 7 * day, settings, emptySet())!!
    eq("порог 7 дней", at7.daysLeft to at7.expired, 7 to false)
    eq("порог не повторяется", ExpiryPlanner.plan(w, 100 * day - 6 * day, settings, at7.keys), null)
    val at2 = ExpiryPlanner.plan(w, 100 * day - 2 * day, settings, at7.keys)!!
    eq("следующий порог срабатывает", at2.daysLeft, 2)
    val jump = ExpiryPlanner.plan(w, 100 * day - day / 2, settings, emptySet())!!
    eq("перепрыгнутые пороги закрываются разом", jump.keys.size, 3)
    eq("после последнего порога тишина", ExpiryPlanner.plan(w, 100 * day - day / 4, settings, jump.keys), null)
    eq("неполный день считается целым", ExpiryPlanner.daysLeft(day + 3600, 0), 2)
    val ended = ExpiryPlanner.plan(w, 100 * day + 60, settings, jump.keys)!!
    eq("истечение сообщается", ended.expired, true)
    eq("истечение один раз", ExpiryPlanner.plan(w, 100 * day + 120, settings, ended.keys), null)
    eq("старое истечение не беспокоит", ExpiryPlanner.plan(w, 120 * day, settings, emptySet()), null)
    eq("истечение можно отключить", ExpiryPlanner.plan(w, 100 * day + 60, settings.copy(notifyExpired = false), emptySet()), null)
    val renewed = w.copy(endEpochSeconds = 130 * day)
    check("после продления пороги снова работают", ExpiryPlanner.plan(renewed, 130 * day - 3 * day, settings, jump.keys + ended.keys) != null)
    eq("подстановка текста", ExpiryPlanner.render("{name}: {days}", at7), "Базовый: 7")
    eq("дата с Z", parseIsoEpochSeconds("2026-01-01T00:00:00.000Z"), 1767225600L)
    eq("дата без зоны", parseIsoEpochSeconds("2026-01-01T00:00:00"), 1767225600L)
    eq("неверная дата", parseIsoEpochSeconds("завтра"), null)

    val pingNodes = listOf("a", "b", "c").map { ServerNode(it, it, "vless", "h", 1, emptyMap()) }
    val pings = mapOf("a" to 90L, "b" to null, "c" to 20L)
    eq("сортировка по пингу", ServerPing.sorted(pingNodes, pings).map { it.id }, listOf("c", "a", "b"))
    eq("самый быстрый", ServerPing.fastest(pingNodes, pings)?.id, "c")
    eq("нет ответов", ServerPing.fastest(pingNodes, mapOf("a" to null)), null)

    val bedSubs = BedolagaMapper.subscriptions(Json.parse("""{"subscriptions":[{"id":5,"status":"active","tariff_id":2,"tariff_name":"Про","traffic_limit_gb":100,"traffic_used_gb":1.5,"device_limit":3,"end_date":"2026-01-01T00:00:00","subscription_url":"https://s/x","is_trial":false}],"multi_tariff_enabled":false}"""))
    eq("Bedolaga подписка", bedSubs[0].id to bedSubs[0].tariffId, "5" to "2")
    val bedOpt = BedolagaMapper.purchaseOptions(Json.parse("""{"sales_mode":"tariffs","tariffs":[{"id":2,"name":"Про","traffic_limit_label":"100 ГБ","device_limit":3,"is_available":true,"periods":[{"days":30,"label":"1 мес","price_label":"100 ₽"}]},{"id":3,"name":"Нет","is_available":false}]}"""))
    eq("Bedolaga тарифы", bedOpt.tariffs.map { it.name } to bedOpt.supported, listOf("Про") to true)
    eq("Bedolaga другой режим продаж", BedolagaMapper.purchaseOptions(Json.parse("""{"sales_mode":"classic"}""")).supported, false)
    eq("Bedolaga баланс", BedolagaMapper.balance(Json.parse("""{"balance_kopeks":12345}""")).label, "123,45 ₽")

    val snSubs = StealthnetMapper.subscriptions(Json.parse("""{"items":[
      {"type":"root","id":"c1","subscription":{"response":{"status":"ACTIVE","expireAt":"2026-01-01T00:00:00.000Z","subscriptionUrl":"https://p/api/sub/abc","trafficLimitBytes":1073741824,"hwidDeviceLimit":2,"userTraffic":{"usedTrafficBytes":536870912}}},"tariffDisplayName":"Старт","customName":null,"tariffId":"t1","trialId":null,"isBanned":false},
      {"type":"secondary","id":"c2","subscription":{"status":"EXPIRED","usedTrafficBytes":1073741824},"tariffDisplayName":"Триал","customName":"Рабочая","tariffId":null,"trialId":"tr","isBanned":false},
      {"type":"secondary","id":"c3","subscription":null,"tariffDisplayName":"Тариф не выбран","isBanned":true}]}"""))
    eq("STEALTHNET данные в response", Triple(snSubs[0].isUsable, snSubs[0].trafficLimitGb, snSubs[0].trafficUsedGb), Triple(true, 1.0, 0.5))
    eq("STEALTHNET ссылка и лимит", snSubs[0].subscriptionUrl to snSubs[0].deviceLimit, "https://p/api/sub/abc" to 2)
    eq("STEALTHNET своё имя и доп. подписка", Triple(snSubs[1].tariffName, snSubs[1].isSecondary, snSubs[1].isTrial), Triple("Рабочая", true, true))
    eq("STEALTHNET трафик без userTraffic", snSubs[1].trafficUsedGb, 1.0)
    eq("STEALTHNET блокировка", snSubs[2].status to snSubs[2].isUsable, "banned" to false)
    val snTariffs = StealthnetMapper.tariffs(Json.parse("""{"items":[{"id":"cat","tariffs":[
      {"id":"t1","name":"Опции","durationDays":30,"price":100,"currency":"rub","trafficLimitBytes":null,"deviceLimit":null,"includedDevices":2,"priceOptions":[{"id":"o1","durationDays":90,"price":250,"sortOrder":0}]},
      {"id":"t2","name":"Простой","durationDays":30,"price":5.5,"currency":"usd","trafficLimitBytes":107374182400,"deviceLimit":3,"priceOptions":[]}]}]}""")).tariffs
    eq("STEALTHNET вариант цены", snTariffs[0].periods[0].optionId to snTariffs[0].periods[0].priceLabel, "o1" to "250,00 ₽")
    eq("STEALTHNET без лимита", snTariffs[0].trafficLabel to snTariffs[0].deviceLimit, "Без лимита трафика" to 2)
    eq("STEALTHNET цена без вариантов", snTariffs[1].periods[0].priceLabel to snTariffs[1].periods[0].optionId, "5,50 $" to null)
    val snConfig = Json.parse("""{"plategaMethods":[{"id":3,"label":"СБП"}],"yookassaEnabled":true,"trialEnabled":true,"trialDays":3}""")
    eq("Неизвестный профиль не требует привязки Telegram", StealthnetMapper.telegramLinked(emptyMap<String, Any?>()), null)
    eq("Нет Telegram: показать приглашение", StealthnetMapper.telegramLinked(mapOf("telegramId" to null)), false)
    eq("Telegram уже привязан", StealthnetMapper.telegramLinked(mapOf("telegramId" to "123456789")), true)
    eq("Профиль без идентификатора неизвестен", StealthnetMapper.profile(emptyMap<String, Any?>()), null)
    val accountProfile = StealthnetMapper.profile(mapOf("id" to "owner", "email" to "owner@example.com", "telegramId" to null, "hasPassword" to true))!!
    eq("Поля собственного профиля", Triple(accountProfile.email, accountProfile.telegramLinked, accountProfile.hasPassword), Triple("owner@example.com", false, true))
    val extras = StealthnetMapper.extraOptions(Json.parse("""{"sellOptionsEnabled":true,"sellOptions":[{"id":"dev","kind":"devices","deviceCount":1,"price":49,"currency":"rub"},{"id":"server","kind":"servers","name":"Белые списки","price":149,"currency":"rub"},{"id":"unsupported","kind":"unknown","price":1}]}"""))
    eq("Только поддерживаемые опции", extras.items.map { it.id }, listOf("dev", "server"))
    val nowForOptions = 1_700_000_000_000L
    val optionSub = snSubs[0].copy(endDate = java.time.Instant.ofEpochMilli(nowForOptions + 60L * 86_400_000).toString())
    eq("Опция устройств на 60 дней", extras.items[0].priceFor(optionSub, nowForOptions), 98.0)
    eq("Серверная опция не зависит от срока", extras.items[1].priceFor(optionSub, nowForOptions), 149.0)
    eq("Продажа опций выключена", StealthnetMapper.extraOptions(mapOf("sellOptionsEnabled" to false)).items, emptyList<ExtraOption>())
    eq("STEALTHNET оплата в рублях", StealthnetMapper.paymentMethods(snConfig, "rub").map { it.id }, listOf("platega:3", "yookassa"))
    eq("STEALTHNET ЮKassa только в рублях", StealthnetMapper.paymentMethods(snConfig, "usd").map { it.id }, listOf("platega:3"))
    eq("STEALTHNET пробный тариф", StealthnetMapper.trial(Json.parse("""{"items":[{"id":"x","durationDays":5,"price":0}]}"""), snConfig, null), TrialInfo(true, 5, false, "x"))
    eq("STEALTHNET старый пробный период", StealthnetMapper.trial(Json.parse("""{"items":[]}"""), snConfig, Json.parse("""{"trialUsed":false}""")), TrialInfo(true, 3, false))
    eq("STEALTHNET пробный уже использован", StealthnetMapper.trial(null, snConfig, Json.parse("""{"trialUsed":true}""")).available, false)
    eq("конфиг: бот и уведомления", RemoteConfig.parse("""{"api":{"botType":"stealthnet"},"notifications":{"daysBefore":[2]}}""").let { it.botType to it.expirySettings.daysBefore }, "stealthnet" to listOf(2))

    val bedTickets = SupportMapper.bedolagaList(Json.parse("""{"items":[{"id":7,"title":"Нет связи","status":"answered","updated_at":"2026-01-01T00:00:00"}],"total":1}"""))
    eq("Bedolaga список обращений", bedTickets[0].id to bedTickets[0].title, "7" to "Нет связи")
    val bedDetail = SupportMapper.bedolagaDetail(Json.parse("""{"id":7,"title":"Т","status":"open","is_reply_blocked":false,"messages":[{"id":1,"message_text":"Привет","is_from_admin":false,"has_media":false},{"id":2,"message_text":"","is_from_admin":true,"has_media":true}]}"""))
    eq("Bedolaga переписка", bedDetail.messages.map { it.fromSupport to it.hasAttachment }, listOf(false to false, true to true))
    eq("Bedolaga можно ответить", bedDetail.canReply, true)
    eq("Bedolaga закрытое обращение", SupportMapper.bedolagaDetail(Json.parse("""{"id":1,"status":"closed","messages":[]}""")).canReply, false)
    eq("Bedolaga блокировка ответов", SupportMapper.bedolagaDetail(Json.parse("""{"id":1,"status":"open","is_reply_blocked":true,"messages":[]}""")).canReply, false)
    val snDetail = SupportMapper.stealthnetDetail(Json.parse("""{"id":"t1","subject":"Тема","status":"closed","messages":[{"id":"m1","authorType":"client","content":"А","attachments":[]},{"id":"m2","authorType":"support","content":"Б","attachments":[{"url":"x"}]}]}"""))
    eq("STEALTHNET переписка", snDetail.messages.map { it.fromSupport to it.hasAttachment }, listOf(false to false, true to true))
    eq("STEALTHNET ответ открывает обращение", snDetail.canReply to snDetail.ticket.isClosed, true to true)
    eq("STEALTHNET список обращений", SupportMapper.stealthnetList(Json.parse("""{"items":[{"id":"t1","subject":"Тема","status":"open"}]}"""))[0].title, "Тема")
    eq("поддержка включена по умолчанию", RemoteConfig.parse("{}").supportTickets, true)

    val sha = "a".repeat(64)
    val up = AppUpdate.parse(Json.parse("""{"versionCode":5,"versionName":"1.0.5","coreVersion":"v26.1","sha256":"$sha","size":100,"url":"/apk/$sha.apk","mandatory":true,"notes":"Ядро"}"""))!!
    eq("обновление", Triple(up.versionCode, up.mandatory, up.coreVersion), Triple(5L, true, "v26.1"))
    eq("новее текущей", up.isNewerThan(4) to up.isNewerThan(5), true to false)
    eq("обновление с чужим адресом отклоняется", AppUpdate.parse(Json.parse("""{"versionCode":5,"sha256":"$sha","url":"https://evil.example/a.apk"}""")), null)
    eq("обновление без контрольной суммы отклоняется", AppUpdate.parse(Json.parse("""{"versionCode":5,"sha256":"x","url":"/apk/x.apk"}""")), null)
    eq("пустой ответ обновления", AppUpdate.parse(null), null)

    val desktopCfg = Json.parse(File(fixtures.parentFile, "default-config.json").readText()).asObj()
    val desktopOut = mapOf("protocol" to "vless", "settings" to mapOf("vnext" to emptyList<Any?>()))
    val proxyCfg = DesktopXrayConfig.forProxy(desktopCfg, desktopOut, 2080, 2081)["inbounds"].asList().map { it.asObj() }
    eq("Windows прокси: входы", proxyCfg.map { it.str("protocol") to it.long("port") }, listOf("http" to 2080L, "socks" to 2081L))
    eq("Windows прокси: теги входов не повторяются", proxyCfg.map { it.str("tag") }.toSet().size, 2)
    check("Windows прокси только локально", proxyCfg.all { it.str("listen") == "127.0.0.1" })
    val tunCfg = DesktopXrayConfig.forTun(desktopCfg, desktopOut)
    val tunSettings = tunCfg["inbounds"].asList().first().asObj()["settings"].asObj()
    eq("Windows TUN: маршруты", tunSettings.strings("autoSystemRoutingTable"), listOf("0.0.0.0/0", "::/0"))
    eq("Windows TUN: DNS", tunSettings.strings("dns"), listOf("1.1.1.1", "8.8.8.8"))
    eq("Windows TUN: правило DNS сохранено", tunCfg["routing"].asObj()["rules"].asList().first().asObj().strings("inboundTag"), listOf("tun"))

    eq("пробелы в адресе кабинета убираются", RemoteConfig.parse("""{"api":{"cabinetBaseUrl":"  https://p.example/api/ "}}""").cabinetBaseUrl, "https://p.example/api")

    val posts = AdminPost.parseList(Json.parse("""{"items":[{"id":3,"title":"Нов","text":"Т","url":"https://a.example","notify":true,"news":true,"createdAt":"2026-02-01T00:00:00Z"},{"id":2,"title":"Тихо","text":"Т","url":"javascript:x","notify":false,"news":true,"createdAt":"2026-01-01T00:00:00Z"},{"id":1,"title":"Пуш","text":"Т","notify":true,"news":false}]}"""))
    eq("опасная ссылка поста убирается", posts[1].url, "")
    eq("первый запуск без потока уведомлений", AdminPost.unseen(posts, null), emptyList<AdminPost>())
    eq("только новые уведомления", AdminPost.unseen(posts, 1).map { it.id }, listOf(3L))
    eq("уведомления по порядку", AdminPost.unseen(posts, 0).map { it.id }, listOf(1L, 3L))
    eq("HTML новостей", NewsMapper.plainText("<p>Раз &amp; два</p><p>Три<br>четыре</p>"), "Раз & два\nТри\nчетыре")
    val botNews = NewsMapper.bedolagaList(Json.parse("""{"items":[{"id":9,"title":"Бот","slug":"b","excerpt":"<b>Кратко</b>","published_at":"2026-03-01T00:00:00Z"}]}"""))
    eq("новости бота", botNews[0].summary to botNews[0].slug, "Кратко" to "b")
    val noTrialLeft = StealthnetMapper.trial(Json.parse("""{"items":[],"hasAnyEnabled":true}"""), Json.parse("""{"trialEnabled":true,"trialDays":3}"""), Json.parse("""{"trialUsed":false}"""))
    eq("пробный период уже использован", noTrialLeft.available, false)
    val oldTrial = StealthnetMapper.trial(Json.parse("""{"items":[],"hasAnyEnabled":false}"""), Json.parse("""{"trialEnabled":true,"trialDays":3}"""), Json.parse("""{"trialUsed":false}"""))
    eq("пробный период по старой настройке", oldTrial.available to oldTrial.days, true to 3)
    val msiSha = "a".repeat(64)
    eq("обновление Windows", AppUpdate.parse(Json.parse("""{"versionCode":5,"sha256":"$msiSha","url":"/apk/$msiSha.msi"}"""))?.url, "/apk/$msiSha.msi")
    eq("обновление с чужого адреса", AppUpdate.parse(Json.parse("""{"versionCode":5,"sha256":"$msiSha","url":"https://evil.example/x.msi"}""")), null)
    eq("скорость: мало", SpeedFormat.label(5_000), "40 Кбит/с")
    eq("скорость: много", SpeedFormat.label(1_550_000), "12,4 Мбит/с")
    eq("скорость: очень много", SpeedFormat.label(50_000_000), "400 Мбит/с")
    eq("пульс без трафика", SpeedFormat.level(Speed(0, 0)), 0f)
    eq("пульс растёт со скоростью", SpeedFormat.level(Speed(100_000, 0)) < SpeedFormat.level(Speed(5_000_000, 0)), true)
    val sampler = SpeedSampler()
    eq("первый замер", sampler.add(1000, 1000, 1000), Speed(0, 0))
    eq("второй замер", sampler.add(3000, 1000, 2000).down > 1000, true)
    eq("сброс счётчиков не даёт отрицательной скорости", sampler.add(10, 10, 3000).down >= 0, true)
    eq("счётчики ядра без служебных выходов", XrayMetrics.totals(Json.parse("""{"stats":{"outbound":{"proxy":{"downlink":300,"uplink":20},"direct":{"downlink":99,"uplink":9}}}}""")), 300L to 20L)
    eq("нет счётчиков", XrayMetrics.totals(Json.parse("""{"cmdline":[]}""")), null)
    val metered = DesktopXrayConfig.withMetrics(mapOf("policy" to mapOf("levels" to emptyMap<String, Any?>())), 47000)
    eq("ядро отдаёт счётчики только локально", metered["metrics"].asObj().str("listen"), "127.0.0.1:47000")
    eq("настройки ядра сохранены", metered["policy"].asObj().containsKey("levels"), true)
    val noPing = RemoteConfig.parse("""{"version":1}""")
    eq("пинг по умолчанию GET", noPing.pingMethod to noPing.pingUrl, "get" to "https://www.gstatic.com/generate_204")
    val tcpPing = RemoteConfig.parse("""{"version":1,"ping":{"method":"tcp","url":"ftp://x"}}""")
    eq("пинг из настроек, плохой адрес отброшен", tcpPing.pingMethod to tcpPing.pingUrl, "tcp" to "https://www.gstatic.com/generate_204")
    val delayCfg = PingConfig.forDelay(desktopCfg, desktopOut)
    val chained = Json.parse("""{"tag":"main","protocol":"vless","streamSettings":{"sockopt":{"dialerProxy":"relay"}}}""").asObj()
    val chainProfile = Json.parse("""{"outbounds":[{"tag":"relay","protocol":"vless","proxySettings":{"tag":"last"}},{"tag":"last","protocol":"freedom"},{"tag":"unrelated","protocol":"freedom"}]}""").asObj()
    val chainTags = PingConfig.forDelay(emptyMap(), chained, chainProfile)["outbounds"].asList().map { it.asObj().str("tag") }
    check("пинг сохраняет цепочку XRAY_JSON без правил", "relay" in chainTags && "last" in chainTags && "unrelated" !in chainTags)
    eq("замер идёт через проверяемый сервер", delayCfg["outbounds"].asList().first().asObj().str("protocol"), "vless")
    eq("в замере нет правил приложения", delayCfg.containsKey("routing"), false)
    eq("ключ-ссылка", SubscriptionKey.normalize("  https://sub.example/api/sub/abc123 "), "https://sub.example/api/sub/abc123")
    eq("ключ-код", SubscriptionKey.normalize("abc123XYZ"), "https://subscription.invalid/sub/abc123XYZ")
    val provider = SubscriptionImport.Remote("https://provider.example/token")
    eq("ключ стороннего провайдера", SubscriptionKey.importSource("https://provider.example/token"), provider)
    eq("короткий код КВН", SubscriptionKey.importSource("abc123XYZ"), SubscriptionImport.Remote("https://sub.unclemisha.ru/abc123XYZ"))
    eq("импорт Happ", SubscriptionKey.importSource("happ://add/https%3A%2F%2Fprovider.example%2Ftoken"), provider)
    eq("импорт INCY", SubscriptionKey.importSource("incy://import?url=https%3a%2f%2fprovider.example%2ftoken"), provider)
    eq("импорт RVC", SubscriptionKey.importSource("rvc://import/https://provider.example/token"), provider)
    eq("импорт link-encoder INCY", SubscriptionKey.importSource("incy://crypt1/AAECAwQFBgcICQoLNyIQL3rDwRZqnyoD8pGKSLbI59cBaSHPCy2dY9jEUmhw7udJUE1Z2ym2vWGKW_tAnIvvztfQMWg"), provider)
    eq("неверный crypt1", SubscriptionKey.importSource("incy://crypt1/bad"), null)
    eq("закрытый импорт Happ", SubscriptionKey.importSource("happ://crypt5/ciphertext"), null)
    eq("импорт sub://", SubscriptionKey.importSource("sub://" + b64("https://provider.example/token")), provider)
    eq("импорт одного сервера", (SubscriptionKey.importSource(reality) as? SubscriptionImport.Local)?.nodes?.nodes?.size, 1)
    eq("импорт списка Base64", (SubscriptionKey.importSource(b64("$reality\n$reality")) as? SubscriptionImport.Local)?.nodes?.nodes?.size, 2)
    eq("импорт Xray JSON", (SubscriptionKey.importSource(profile) as? SubscriptionImport.Local)?.nodes?.nodes?.size, 2)
    eq("незащищённая подписка и чужой протокол", listOf("http://provider.example/token", "https://user@provider.example/token", "happ://connect", "file:///tmp/config").map(SubscriptionKey::importSource), List(4) { null })
    eq("не ключ", SubscriptionKey.normalize("vless://uuid@host:443") to SubscriptionKey.normalize("мой ключ"), null to null)
    eq("вход по ключу у STEALTHNET", RemoteConfig.parse("""{"version":1,"api":{"botType":"stealthnet"}}""").keyLogin, true)
    eq("вход по ключу выключен", RemoteConfig.parse("""{"version":1,"api":{"botType":"stealthnet"},"login":{"subscriptionKey":false}}""").keyLogin, false)
    eq("у Bedolaga входа по ключу нет", RemoteConfig.parse("""{"version":1,"api":{"botType":"bedolaga"}}""").keyLogin, false)
    val bypassed = DesktopXrayConfig.withBypass(DesktopXrayConfig.forTun(desktopCfg, desktopOut), listOf("Telegram", "chrome"))
    val firstRule = bypassed["routing"].asObj()["rules"].asList().first().asObj()
    eq("исключения идут первым правилом", firstRule["process"] to firstRule.str("outboundTag"), listOf("Telegram", "chrome") to "direct")
    eq("без исключений настройки не меняются", DesktopXrayConfig.withBypass(mapOf("a" to 1L), emptyList()), mapOf("a" to 1L))
    val hardened = XrayHardening.apply(mapOf(
        "log" to mapOf("loglevel" to "warning", "access" to "C:/visits.log"),
        "outbounds" to listOf(
            mapOf("protocol" to "vless", "streamSettings" to mapOf("security" to "tls", "tlsSettings" to mapOf("allowInsecure" to true))),
            mapOf("protocol" to "freedom"),
        ),
    ))
    eq("журнал посещений выключен", hardened["log"].asObj().str("access"), "none")
    val hardenedTls = hardened["outbounds"].asList().first().asObj()["streamSettings"].asObj()["tlsSettings"].asObj()
    eq("чужие сертификаты не принимаются", hardenedTls.bool("allowInsecure"), false)
    eq("отпечаток браузера по умолчанию", hardenedTls.str("fingerprint"), "chrome")
    eq("автопроверка серверов выключена", RemoteConfig.parse("""{"version":1}""").pingAuto, false)
    eq("без выбора все через VPN", AppRouting.resolve("all", emptyList(), emptyList()), "all" to emptyList<String>())
    eq("выбор клиента исключает приложение", AppRouting.resolve("all", listOf("x"), listOf("a")), "exclude" to listOf("a"))
    eq("исключения редактора и клиента вместе", AppRouting.resolve("exclude", listOf("a", "b"), listOf("b", "c")), "exclude" to listOf("a", "b", "c"))
    eq("выбор клиента важнее списка редактора", AppRouting.resolve("include", listOf("a", "b"), listOf("a")), "include" to listOf("b"))
    val panelNews = NewsMapper.stealthnetList(Json.parse("""{"items":[{"id":"n1","title":"Панель","slug":"p","excerpt":"Кратко","publishedAt":"2026-04-01T00:00:00Z"}],"total":1}"""))
    eq("новости панели", Triple(panelNews[0].id, panelNews[0].slug, panelNews[0].date), Triple("bot-n1", "p", "2026-04-01T00:00:00Z"))
    eq("текст новости панели", NewsMapper.stealthnetBody(Json.parse("""{"content":"Строка"}""")), "Строка")
    eq("новости по дате, только разрешённые", NewsMapper.merge(posts, botNews).map { it.title }, listOf("Бот", "Нов", "Тихо"))
    eq("настройки фона", RemoteConfig.parse("""{"brand":{"backgroundUrl":"/media/a.png","backgroundDim":200},"login":{"registration":false}}""").let { Triple(it.backgroundUrl, it.backgroundDim, it.registrationEnabled) }, Triple("/media/a.png", 90, false))

    val jsonSub = SubscriptionParser.parse("""[{"remarks":"NL","dns":{"servers":["https://dns.example/q"]},"routing":{"domainStrategy":"IPOnDemand","rules":[
      {"type":"field","domain":["geosite:category-ru"],"outboundTag":"direct"},
      {"type":"field","ip":["geoip:ru"],"outboundTag":"out-1"},
      {"type":"field","domain":["ads.example"],"outboundTag":"sink"},
      {"type":"field","inboundTag":["api"],"outboundTag":"direct"},
      {"type":"field","domain":["x.example"],"balancerTag":"b","outboundTag":"direct"},
      {"type":"field","domain":["y.example"],"outboundTag":"missing"}]},
      "outbounds":[{"tag":"out-1","protocol":"vless","settings":{"vnext":[{"address":"j.example.com","port":443,"users":[{"id":"u"}]}]}},{"tag":"direct","protocol":"freedom"},{"tag":"sink","protocol":"blackhole"}]}]""").nodes[0]
    val subCfg = Json.parse(File(fixtures.parentFile, "default-config.json").readText()).asObj()
    val fromSub = XrayConfigBuilder.build(subCfg, jsonSub.outbound, jsonSub.profile)
    val subRules = fromSub["routing"].asObj()["rules"].asList().map { it.asObj() }
    eq("правила из подписки", subRules.map { it.str("outboundTag") }, listOf("dns-out", "direct", "out-1", "sink", "direct"))
    eq("стратегия из подписки", fromSub["routing"].asObj().str("domainStrategy"), "IPOnDemand")
    eq("DNS из подписки", fromSub["dns"].asObj().strings("servers"), listOf("https://dns.example/q"))
    check("выход block из профиля добавлен", fromSub["outbounds"].asList().any { it.asObj().str("tag") == "sink" })
    val editorSource = subCfg + ("routing" to (subCfg["routing"].asObj() + ("source" to "editor")))
    eq("можно оставить правила редактора", XrayConfigBuilder.build(editorSource, jsonSub.outbound, jsonSub.profile)["routing"].asObj()["rules"].asList().last().asObj().strings("ip"), listOf("geoip:private"))
    eq("без правил в подписке работают правила редактора", XrayConfigBuilder.build(subCfg, jsonSub.outbound, mapOf("routing" to mapOf("rules" to emptyList<Any?>())))["routing"].asObj()["rules"].asList().last().asObj().strings("ip"), listOf("geoip:private"))
    eq("Windows TUN берёт правила подписки", DesktopXrayConfig.forTun(subCfg, jsonSub.outbound, jsonSub.profile)["routing"].asObj()["rules"].asList().size, 5)
    eq("User-Agent из редактора", RemoteConfig.parse("""{"subscription":{"userAgent":" Happ/3 "}}""").subscriptionUserAgent, "Happ/3")

    val group = SubscriptionParser.parse("""[{"remarks":"Авто","observatory":{"subjectSelector":["node-"]},"routing":{"balancers":[{"tag":"auto","selector":["node-"],"strategy":{"type":"leastPing"}}],"rules":[
      {"type":"field","domain":["geosite:category-ru"],"outboundTag":"direct"},
      {"type":"field","network":"tcp,udp","balancerTag":"auto"},
      {"type":"field","domain":["z.example"],"balancerTag":"missing"}]},
      "outbounds":[{"tag":"node-1","protocol":"vless","settings":{"vnext":[{"address":"a.example.com","port":443,"users":[{"id":"u"}]}]}},
      {"tag":"node-2","protocol":"hysteria","settings":{"version":2,"address":"b.example.com","port":443}},
      {"tag":"direct","protocol":"freedom"}]},
      {"remarks":"Hy","outbounds":[{"tag":"proxy","protocol":"hysteria","settings":{"version":2,"address":"h.example.com","port":8443}}]},
      {"remarks":"Цепочка","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"c.example.com","port":443}]},"streamSettings":{"sockopt":{"dialerProxy":"hop"}}},{"tag":"hop","protocol":"vless","settings":{"vnext":[{"address":"d.example.com","port":443}]}}]}]""")
    eq("профили с hysteria и цепочкой", group.nodes.map { it.name } to group.skipped, listOf("Авто", "Hy", "Цепочка") to 0)
    eq("адрес hysteria", group.nodes[1].address to group.nodes[1].port, "h.example.com" to 8443)
    val auto = XrayConfigBuilder.build(subCfg, group.nodes[0].outbound, group.nodes[0].profile)
    eq("все серверы профиля в конфиге", auto["outbounds"].asList().map { it.asObj().str("tag") }.filter { it.startsWith("node-") }, listOf("node-1", "node-2"))
    eq("главный сервер первым, тег сохранён", auto["outbounds"].asList().first().asObj().str("tag"), "node-1")
    eq("балансировщик сохранён", auto["routing"].asObj()["balancers"].asList().first().asObj().str("tag"), "auto")
    eq("правило балансировщика сохранено", auto["routing"].asObj()["rules"].asList().map { it.asObj().str("balancerTag") }, listOf("", "", "auto"))
    check("наблюдение за серверами сохранено", auto.containsKey("observatory"))
    val autoEditorSource = subCfg + ("routing" to (subCfg["routing"].asObj() + ("source" to "editor")))
    val autoEditor = XrayConfigBuilder.build(autoEditorSource, group.nodes[0].outbound, group.nodes[0].profile)
    eq("автовыбор сохраняет балансировщик и при правилах редактора", autoEditor["routing"].asObj()["balancers"].asList().map { it.asObj().str("tag") }, listOf("auto"))
    eq("автовыбор сохраняет серверы профиля и при правилах редактора", autoEditor["outbounds"].asList().map { it.asObj().str("tag") }.filter { it.startsWith("node-") }, listOf("node-1", "node-2"))
    eq("у обычного сервера при правилах редактора балансировщика нет", XrayConfigBuilder.build(autoEditorSource, group.nodes[1].outbound, group.nodes[1].profile).apply { check(!this["routing"].asObj().containsKey("balancers")) }["outbounds"].asList().map { it.asObj().str("tag") }, listOf("proxy", "direct", "block", "dns-out"))
    val chain = XrayConfigBuilder.build(subCfg, group.nodes[2].outbound, group.nodes[2].profile!! + ("routing" to mapOf("rules" to listOf(mapOf("type" to "field", "network" to "tcp", "outboundTag" to "proxy")))))
    check("промежуточный сервер цепочки в конфиге", chain["outbounds"].asList().any { it.asObj().str("tag") == "hop" })

    eq("Bedolaga устройства", DeviceMapper.bedolaga(Json.parse("""{"devices":[{"hwid":"h1","platform":"Android","device_model":"Pixel","local_name":"Мой"},{"hwid":"h2","platform":"Windows","device_model":""}]}""")).map { it.name }, listOf("Мой", "Устройство"))
    eq("Bedolaga цена устройства", DeviceMapper.bedolagaOffer(2, Json.parse("""{"available":true,"total_price_label":"100 ₽"}""")), DeviceOffer("2", 2, "100 ₽"))
    eq("Bedolaga покупка недоступна", DeviceMapper.bedolagaOffer(2, Json.parse("""{"available":false}""")), null)
    eq("STEALTHNET устройства в response", DeviceMapper.stealthnet(Json.parse("""{"response":{"devices":[{"hwid":"a","deviceModel":"PC","platform":"Windows"}]}}""")).map { it.hwid to it.name }, listOf("a" to "PC"))
    eq("STEALTHNET устройства напрямую", DeviceMapper.stealthnet(Json.parse("""{"total":1,"devices":[{"hwid":"b"}]}"""))[0].name, "Устройство")
    eq("STEALTHNET предложения", DeviceMapper.stealthnetOffers(Json.parse("""{"sellOptions":[{"kind":"traffic","id":"t"},{"kind":"devices","id":"d1","deviceCount":2,"price":150,"currency":"rub"}]}""")), listOf(DeviceOffer("d1", 2, "от 150,00 ₽")))
    eq("раздел О проекте", RemoteConfig.parse("""{"about":{"siteUrl":"https://a.example","offerText":"Т"}}""").let { it.aboutSiteUrl to it.offerText }, "https://a.example" to "Т")

    val snLegal = LegalDocs.stealthnet(Json.parse("""{"publicAppUrl":"https://a.example","agreementLink":"https://a.example/p","offerLink":"javascript:x","supportLink":"tg://resolve?domain=a"}"""))
    eq("документы STEALTHNET", listOf(snLegal.siteUrl, snLegal.privacyUrl, snLegal.offerUrl, snLegal.supportUrl), listOf("https://a.example", "https://a.example/p", "", "tg://resolve?domain=a"))
    eq("документы Bedolaga", LegalDocs.bedolaga(Json.parse("""{"content":"<p>Политика</p>"}"""), Json.parse("""{"content":"Оферта"}""")).let { it.privacyText to it.offerText }, "Политика" to "Оферта")

    val referralInfo = CommunityMapper.referrals(Json.parse("""{"referralCode":"ref/plus+","referralRewardMode":"days","referralRewardDays":3,"referralCount":5,"l1Purchased":2,"totalEarned":120,"referralRewardCurrency":"rub"}"""), Json.parse("""{"publicAppUrl":"https://service.example/","telegramBotUsername":"Valid_Bot"}"""))
    eq("Реферальная ссылка с экранированием", referralInfo.siteUrl, "https://service.example/cabinet/register?ref=ref%2Fplus%2B")
    eq("Реферальная ссылка бота", referralInfo.botUrl, "https://t.me/Valid_Bot?start=ref_ref%2Fplus%2B")
    eq("Серверная статистика рефералов", referralInfo.invited to referralInfo.purchased, 5 to 2)
    eq("Небезопасный URL не показывается", CommunityMapper.referrals(mapOf("referralCode" to "x"), mapOf("publicAppUrl" to "javascript:x")).siteUrl, null)
    val rouletteData = CommunityMapper.roulette(Json.parse("""{"enabled":true,"canSpin":false,"pendingReward":false,"secondsLeft":45,"sectors":[{"id":"win","label":"День подписки","color":"#d6a363"}],"subscriptions":[{"id":"real-subscription-id","name":"Подписка"}],"recentSpins":[{"rewardLabel":"Получено 10 рублей"}]}"""))
    eq("Рулетка соблюдает серверное ограничение", rouletteData.canSpin to rouletteData.secondsLeft, false to 45L)
    eq("Рулетка передаёт настоящий ID подписки", rouletteData.subscriptions.first().id, "real-subscription-id")
    eq("История серверных выигрышей", rouletteData.history, listOf("Получено 10 рублей"))
    eq("Приз берётся из серверного ответа", CommunityMapper.result(Json.parse("""{"spinId":"spin-1","sectorId":"win","reward":{"label":"Ваш приз"}}""")).label, "Ваш приз")
    check("Пустой результат не создаёт выдуманный приз", runCatching { CommunityMapper.result(emptyMap<String, Any?>()) }.isFailure)

    val remnaIdFixture = "01234567-89ab-cdef-0123-456789abcdef"
    eq("Ваш ID — именно Remnawave UUID", StealthnetMapper.profile(mapOf("id" to "cabinet-account", "remnawaveUuid" to remnaIdFixture))?.remnawaveUuid, remnaIdFixture)
    eq("ID кабинета не подменяет Remnawave UUID", StealthnetMapper.profile(mapOf("id" to "cabinet-account"))?.remnawaveUuid, null)
    eq("Некорректный Remnawave ID не показывается", StealthnetMapper.profile(mapOf("id" to "cabinet-account", "remnawaveUuid" to "null"))?.remnawaveUuid, null)

    eq("Числовой ID Remna из реального ответа пользователя 230", StealthnetMapper.profile(mapOf("id" to "cabinet-account", "remnawaveUuid" to "230"))?.remnawaveUuid, "230")
    eq("ID Remna числом JSON", StealthnetMapper.profile(mapOf("id" to "cabinet-account", "remnawaveUuid" to 230L))?.remnawaveUuid, "230")
    for (invalid in listOf(null, "", "null", "undefined", "0", "-230", "230.5", "cabinet-account", true, 230.5)) {
        eq("Некорректный ID Remna: $invalid", StealthnetMapper.profile(mapOf("id" to "cabinet-account", "remnawaveUuid" to invalid))?.remnawaveUuid, null)
    }

    val namedNodes = SubscriptionParser.parse("""[
      {"remarks":"Финляндия 1 VV","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"a.example","port":443}]}}]},
      {"remarks":"Финляндия 1 WS","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"a.example","port":443}]},"streamSettings":{"network":"ws"}}]},
      {"remarks":"Швеция 2","outbounds":[{"tag":"proxy","protocol":"trojan","settings":{"servers":[{"address":"b.example","port":443}]}}]}
    ]""").nodes
    val balancedConfig = Json.parse("""{
      "routing":{"rules":[{"balancerTag":"group"}],"balancers":[{"tag":"group"}]},
      "outbounds":[{"tag":"a","protocol":"vless","settings":{"vnext":[{"address":"a.example","port":443}]},"streamSettings":{"network":"ws"}},
                   {"tag":"b","protocol":"trojan","settings":{"servers":[{"address":"b.example","port":443}]}},
                   {"tag":"unlisted","protocol":"vless","settings":{"vnext":[{"address":"unlisted.example","port":443}]}},
                   {"tag":"direct","protocol":"freedom","settings":{"address":"ignored.example"}}]
    }""").asObj()
    val hostTargets = ActiveVpnHost.targets(balancedConfig, namedNodes)
    eq("Названия соответствуют списку подписки, включая разные транспорты одного хоста", hostTargets,
        mapOf("a" to "Финляндия 1 WS", "b" to "Швеция 2", "unlisted" to "Название недоступно"))
    eq("Без балансировщика счётчики выбора не нужны", ActiveVpnHost.targets(balancedConfig - "routing", namedNodes), emptyMap<String, String>())
    eq("До первого соединения фактического хоста нет", ActiveVpnHost.latest(hostTargets) { 0L }, null)
    eq("Автовыбор показывает последний использованный выход", ActiveVpnHost.latest(hostTargets) { if (it == "b") 20L else 10L }, "Швеция 2")
    eq("После смены выхода показывается новое название", ActiveVpnHost.latest(hostTargets) { if (it == "a") 30L else 20L }, "Финляндия 1 WS")
    eq("Для отсутствующего в списке хоста адрес скрыт", ActiveVpnHost.latest(hostTargets) { if (it == "unlisted") 40L else 0L }, "Название недоступно")

    eq("История подписки получает реальный номер сборки Android",
        SubscriptionClient.userAgent("https://sub.unclemisha.ru/sub/test", "2.0.17", "v2rayNG/2.0.9", "fallback"), "KVNUncleMisha/2.0.17")
    eq("История подписки получает реальный номер сборки Windows",
        SubscriptionClient.userAgent("https://UNCLEMISHA.RU/sub/test", "2.1.4", "", "fallback"), "KVNUncleMisha/2.1.4")
    eq("Сторонняя подписка сохраняет настройку User-Agent",
        SubscriptionClient.userAgent("https://sub.unclemisha.ru.example.org/", "2.0.17", "Custom/3", "fallback"), "Custom/3")
    eq("Для сторонней подписки без настройки действует обычный User-Agent",
        SubscriptionClient.userAgent("https://unclemisha.ru@example.org/", "2.0.17", "", "fallback"), "fallback")

    val automatic = namedNodes.first().copy(id = "auto", name = "VPN — Автовыбор")
    val panelOrder = listOf(automatic) + namedNodes
    val unreachable = mapOf(namedNodes[0].id to null, namedNodes[1].id to 120L)
    eq("Нет ответа переносит сервер вниз, не меняя порядок остальных",
        ServerPing.displayOrder(panelOrder, unreachable),
        listOf(automatic, namedNodes[1], namedNodes[2], namedNodes[0]))
    eq("Успешный пинг возвращает сервер на место",
        ServerPing.displayOrder(panelOrder, unreachable + (namedNodes[0].id to 200L)), panelOrder)
    val candidates = listOf(namedNodes[0].outbound + ("tag" to "proxy"), namedNodes[1].outbound + ("tag" to "proxy-ws"))
    val autoProfile = automatic.copy(profile = mapOf(
        "outbounds" to candidates,
        "routing" to mapOf("balancers" to listOf(mapOf("selector" to listOf("proxy"), "fallbackTag" to "proxy"))),
    ))
    val repaired = ServerPing.automaticProfile(autoProfile, panelOrder, unreachable)
        .profile?.get("routing").asObj()["balancers"].asList().single().asObj()
    eq("Работающий участник заменяет недоступный резервный выход", repaired.str("fallbackTag"), "proxy-ws")
    eq("Недоступный выход исключён из выбора", repaired.strings("selector"), listOf("proxy-ws"))
    eq("После восстановления балансировщик снова использует исходный профиль",
        ServerPing.automaticProfile(autoProfile, panelOrder, unreachable + (namedNodes[0].id to 200L)), autoProfile)

    val vlessOld = mapOf("protocol" to "vless", "settings" to mapOf("vnext" to listOf(mapOf(
        "address" to "a.example", "port" to 443L,
        "users" to listOf(mapOf("id" to "u", "encryption" to "none", "flow" to "xtls-rprx-vision"))))))
    val vlessFlat = XrayCompat.flatOutbound(vlessOld)["settings"].asObj()
    eq("VLESS переводится в flat settings", listOf(vlessFlat["address"], vlessFlat["port"], vlessFlat["id"], vlessFlat["encryption"], vlessFlat["flow"]),
        listOf("a.example", 443L, "u", "none", "xtls-rprx-vision"))
    check("VLESS flat не содержит vnext", !vlessFlat.containsKey("vnext"))
    val trojanOld = mapOf("protocol" to "trojan", "settings" to mapOf("servers" to listOf(mapOf(
        "address" to "b.example", "port" to 443L, "password" to "p"))))
    val trojanFlat = XrayCompat.flatOutbound(trojanOld)["settings"].asObj()
    eq("Trojan переводится в flat settings", listOf(trojanFlat["address"], trojanFlat["port"], trojanFlat["password"]),
        listOf("b.example", 443L, "p"))
    val vmessOld = mapOf("protocol" to "vmess", "settings" to mapOf("vnext" to listOf(mapOf(
        "address" to "c.example", "port" to 8443L, "users" to listOf(mapOf("id" to "u", "security" to "aes-128-gcm"))))))
    val vmessFlat = XrayCompat.flatOutbound(vmessOld)["settings"].asObj()
    eq("VMess переводится в flat settings", listOf(vmessFlat["address"], vmessFlat["port"], vmessFlat["id"], vmessFlat["security"]),
        listOf("c.example", 8443L, "u", "aes-128-gcm"))
    val flatProfile = Json.parse("""[{"remarks":"Flat","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"address":"f.example","port":443,"id":"u","encryption":"none","flow":"xtls-rprx-vision"}}]}]""")
    val flatNode = SubscriptionParser.parseJsonProfiles(flatProfile).nodes.single()
    val flatInternal = flatNode.outbound["settings"].asObj()["vnext"].asList().first().asObj()
    eq("Flat-подписка читается парсером", listOf(flatNode.address, flatNode.port, flatInternal["address"], flatInternal["port"]),
        listOf("f.example", 443, "f.example", 443L))
    eq("Flat flow сохраняется", flatInternal["users"].asList().first().asObj().str("flow"), "xtls-rprx-vision")

    eq("Rust без ответов проверяется чаще", AdaptivePolling.intervalMs(
        interactive = true, quiet = false, powerSave = false, notificationsHidden = false,
        hasRust = true, hasReplies = false, confirming = false, failedProbes = 0, wasInteractive = true), 15_000L)
    eq("Энергосбережение экрана замедляет фоновый опрос", AdaptivePolling.intervalMs(
        interactive = true, quiet = true, powerSave = true, notificationsHidden = false,
        hasRust = false, hasReplies = true, confirming = false, failedProbes = 0, wasInteractive = true), 180_000L)
    eq("После выключения экрана первая проверка через 10 секунд", AdaptivePolling.intervalMs(
        interactive = false, quiet = true, powerSave = false, notificationsHidden = true,
        hasRust = false, hasReplies = true, confirming = false, failedProbes = 0, wasInteractive = true), 10_000L)
    eq("Скрытое уведомление и простой дают редкий опрос", AdaptivePolling.intervalMs(
        interactive = false, quiet = true, powerSave = false, notificationsHidden = true,
        hasRust = false, hasReplies = true, confirming = false, failedProbes = 0, wasInteractive = false), 30 * 60_000L)
    eq("Кэш БС живёт 5 минут", RestrictionCache.SAME_NETWORK_TTL_NANOS, 300_000_000_000L)

    val gate = NetworkChangeGate()
    check("первая сеть — базовая, Rust не переносим", !gate.onAvailable(100L))
    check("та же сеть — без переноса", !gate.onAvailable(100L))
    check("Wi-Fi → мобильная — перенос Rust", gate.onAvailable(200L))
    check("повтор новой сети — без переноса", !gate.onAvailable(200L))
    gate.onLost(200L)
    check("та же сеть после потери — перенос Rust", gate.onAvailable(200L))
    gate.onLost(999L)
    check("потеря чужой сети ничего не меняет", !gate.onAvailable(200L))
    check("обратный переход на Wi-Fi — перенос Rust", gate.onAvailable(100L))
    check("нулевой handle игнорируется", !NetworkChangeGate().onAvailable(0L))

    println("Пройдено: $passed, ошибок: $failed")
    if (failed > 0) exitProcess(1)
}
