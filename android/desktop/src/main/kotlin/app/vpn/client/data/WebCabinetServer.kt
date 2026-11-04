package app.vpn.client.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors

/**
 * Кабинет панели для окна на компьютере. В Windows нет способа подложить вход в чужую страницу,
 * поэтому панель открывается через этот сервер: он доступен только с этого компьютера и добавляет
 * на страницу тот же скрипт входа, что и Android. Чужая программа без ключа ничего не получит.
 */
class WebCabinetServer(
    apiBaseUrl: String,
    private val bridgeJs: String,
    private val token: () -> String?,
    private val onEvent: (String) -> Unit,
    private val onOpen: (String) -> Unit,
) {
    private val origin = URI(apiBaseUrl).let { "${it.scheme}://${it.rawAuthority}" }
    private val key = ByteArray(32).also { SecureRandom().nextBytes(it) }.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "web-cabinet").apply { isDaemon = true } }
    private val server: HttpServer = bind()
    private val port = server.address.port
    private val localOrigin = "http://127.0.0.1:$port"

    init {
        server.executor = pool
        server.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (_: IOException) {
                // Окно закрыли посреди ответа.
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    /** Порт каждый раз новый, чтобы по постоянному открытому порту нельзя было узнать приложение. */
    private fun bind(): HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)

    fun enterUrl(path: String) = "$localOrigin/__app/enter?key=$key&path=" + URLEncoder.encode(path, Charsets.UTF_8)

    fun stop() {
        server.stop(0)
        pool.shutdownNow()
    }

    private fun handle(e: HttpExchange) {
        val path = e.requestURI.rawPath
        // Защита от страниц, которые притворяются этим адресом через свой домен.
        if (e.requestHeaders.getFirst("Host") != "127.0.0.1:$port") return reply(e, 403, "Forbidden")
        if (path == "/__app/enter") return enter(e)
        val cookie = e.requestHeaders["Cookie"].orEmpty().joinToString(";")
        if (cookie.split(';').none { it.trim() == "$COOKIE=$key" }) return reply(e, 403, "Forbidden")
        when (path) {
            "/__app/bridge.js" -> {
                val script = "window.__APP_SESSION__=${jsString(token().orEmpty())};\n$DESKTOP_HOOK\n$bridgeJs"
                e.responseHeaders.set("Content-Type", "text/javascript; charset=utf-8")
                e.responseHeaders.set("Cache-Control", "no-store")
                reply(e, 200, script)
            }
            "/__app/event" -> {
                query(e)["name"]?.takeIf { it == "logout" || it == "home" }?.let(onEvent)
                reply(e, 204, "")
            }
            // Ответ без содержимого оставляет кабинет на месте, а адрес уходит в обычный браузер.
            "/__app/open" -> {
                query(e)["url"]?.let(onOpen)
                reply(e, 204, "")
            }
            else -> forward(e)
        }
    }

    private fun enter(e: HttpExchange) {
        val params = query(e)
        if (params["key"] != key) return reply(e, 403, "Forbidden")
        val target = params["path"]?.takeIf { it.startsWith("/") && !it.startsWith("//") } ?: "/cabinet/dashboard"
        e.responseHeaders.add("Set-Cookie", "$COOKIE=$key; Path=/; HttpOnly; SameSite=Strict")
        e.responseHeaders.set("Location", target)
        e.sendResponseHeaders(302, -1)
    }

    private fun forward(e: HttpExchange) {
        val builder = HttpRequest.newBuilder(URI(origin + e.requestURI.rawPath + (e.requestURI.rawQuery?.let { "?$it" } ?: "")))
        for ((name, values) in e.requestHeaders) {
            val lower = name.lowercase()
            if (lower in DROP_REQUEST || lower == "cookie" || lower == "origin" || lower == "referer") continue
            values.forEach { builder.header(name, it) }
        }
        val otherCookies = e.requestHeaders["Cookie"].orEmpty().flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("$COOKIE=") }
        if (otherCookies.isNotEmpty()) builder.header("Cookie", otherCookies.joinToString("; "))
        // Страницу нужно дополнить, поэтому сжатие тут только мешало бы.
        builder.header("Accept-Encoding", "identity")
        e.requestHeaders.getFirst("Origin")?.let { builder.header("Origin", origin) }
        e.requestHeaders.getFirst("Referer")?.let { builder.header("Referer", it.replace(localOrigin, origin)) }
        val hasBody = e.requestMethod !in setOf("GET", "HEAD")
        builder.method(e.requestMethod, if (hasBody) HttpRequest.BodyPublishers.ofInputStream { e.requestBody } else HttpRequest.BodyPublishers.noBody())

        val response = try {
            client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
        } catch (_: IOException) {
            return reply(e, 502, "Панель недоступна. Проверьте интернет.")
        }
        for ((name, values) in response.headers().map()) {
            val lower = name.lowercase()
            if (lower in DROP_RESPONSE || lower.startsWith(":")) continue
            for (value in values) {
                val fixed = when (lower) {
                    "location" -> if (value.startsWith(origin)) value.substring(origin.length).ifEmpty { "/" } else value
                    "set-cookie" -> value.replace(COOKIE_ATTRS, "")
                    "content-security-policy" -> value.replace(UPGRADE_INSECURE, "")
                    else -> value
                }
                e.responseHeaders.add(name, fixed)
            }
        }
        val type = response.headers().firstValue("content-type").orElse("")
        response.body().use { body ->
            when {
                e.requestMethod == "HEAD" || response.statusCode() == 204 || response.statusCode() == 304 -> e.sendResponseHeaders(response.statusCode(), -1)
                type.startsWith("text/html") -> reply(e, response.statusCode(), injectBridge(body.readAllBytes().toString(Charsets.UTF_8)))
                type.contains("json") && e.requestURI.rawPath.startsWith("/api/client") -> reply(e, response.statusCode(), rewritePayments(body.readAllBytes().toString(Charsets.UTF_8)))
                else -> {
                    e.sendResponseHeaders(response.statusCode(), 0)
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = body.read(buffer)
                        if (read < 0) break
                        e.responseBody.write(buffer, 0, read)
                        e.responseBody.flush()
                    }
                }
            }
        }
    }

    private fun reply(e: HttpExchange, status: Int, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) {
            e.sendResponseHeaders(status, -1)
        } else {
            e.sendResponseHeaders(status, bytes.size.toLong())
            e.responseBody.write(bytes)
        }
    }

    private fun query(e: HttpExchange): Map<String, String> = e.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }.associate {
        URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
    }

    companion object {
        private const val COOKIE = "app_cabinet_key"
        private val DROP_REQUEST = setOf("host", "connection", "content-length", "expect", "upgrade", "accept-encoding", "transfer-encoding", "keep-alive", "te", "trailer", "proxy-connection")
        private val DROP_RESPONSE = setOf("content-length", "transfer-encoding", "connection", "keep-alive", "strict-transport-security", "content-encoding")
        private val COOKIE_ATTRS = Regex("(?i);\\s*(secure|domain=[^;]*)")
        private val UPGRADE_INSECURE = Regex("(?i)\\s*upgrade-insecure-requests\\s*;?")
        private val HEAD = Regex("(?i)<head[^>]*>")
        private val PAYMENT = Regex("\"(paymentUrl|confirmationUrl|payUrl)\"\\s*:\\s*\"(https:[^\"]+)\"")

        fun injectBridge(html: String): String {
            val tag = "<script src=\"/__app/bridge.js\"></script>"
            val match = HEAD.find(html) ?: return tag + html
            return html.replaceRange(match.range.last + 1, match.range.last + 1, tag)
        }

        /** Кабинет уводит окно на страницу оплаты, и вернуться было бы нельзя. Оплата откроется в браузере. */
        fun rewritePayments(json: String): String = PAYMENT.replace(json) { m ->
            val url = m.groupValues[2].replace("\\/", "/")
            "\"${m.groupValues[1]}\":\"/__app/open?url=${URLEncoder.encode(url, Charsets.UTF_8)}\""
        }

        private fun jsString(text: String) = app.vpn.core.Json.write(text).replace("<", "\\u003c")

        private val DESKTOP_HOOK = """
(function () {
  window.__APP_OPEN__ = function (url) { fetch('/__app/open?url=' + encodeURIComponent(url)); };
  var nativeOpen = window.open;
  window.open = function (url) {
    if (typeof url === 'string' && /^(https:|tg:)/.test(url)) { window.__APP_OPEN__(url); return null; }
    return nativeOpen.apply(window, arguments);
  };
  document.addEventListener('click', function (event) {
    var link = event.target && event.target.closest && event.target.closest('a[href]');
    if (link && /^(https:|tg:)/.test(link.href)) { event.preventDefault(); window.__APP_OPEN__(link.href); }
  }, true);
  var last = '';
  setInterval(function () {
    var path = location.pathname.replace(/\/$/, '');
    if (path === last) return;
    last = path;
    if (path === '/cabinet/login') fetch('/__app/event?name=logout');
    if (path === '/cabinet/subscribe') { fetch('/__app/event?name=home'); history.back(); }
  }, 300);
})();
""".trimIndent()
    }
}
