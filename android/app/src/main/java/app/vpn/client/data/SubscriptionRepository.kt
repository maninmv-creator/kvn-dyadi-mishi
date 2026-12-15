package app.vpn.client.data

import android.os.Build
import app.vpn.client.BuildConfig
import app.vpn.core.SubscriptionClient
import app.vpn.core.ParsedSubscription
import app.vpn.core.SubscriptionMeta
import app.vpn.core.SubscriptionParser
import java.util.UUID
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class LoadedSubscription(val parsed: ParsedSubscription, val meta: SubscriptionMeta, val fromCache: Boolean, val epoch: Long = 0)

/** Скачивает подписку Remnawave. Заголовки x-hwid и x-device-* нужны для лимита устройств в панели. */
class SubscriptionRepository(http: OkHttpClient, private val store: SessionStorage,
    private val viaServer: ((app.vpn.core.ServerNode, Request, (OkHttpClient) -> LoadedSubscription) -> LoadedSubscription?)? = null,
) {
    private val http = http.newBuilder().followSslRedirects(false).build()
    private val cacheLock = Any()
    private val epoch = java.util.concurrent.atomic.AtomicLong()
    fun isCurrent(loaded: LoadedSubscription) = loaded.epoch == epoch.get()

    val hwid: String
        get() = store.get(KEY_HWID) ?: UUID.randomUUID().toString().also { store.put(KEY_HWID, it) }

    suspend fun load(url: String, userAgent: String): LoadedSubscription {
        val expectedEpoch = epoch.get()
        return withContext(Dispatchers.IO) {
            if (!url.startsWith("https://")) throw ApiException(0, "Адрес подписки должен начинаться с https://")
            val request = Request.Builder().url(url)
                .header("User-Agent", SubscriptionClient.userAgent(url, BuildConfig.VERSION_NAME, userAgent, BuildConfig.SUBSCRIPTION_USER_AGENT))
                .header("x-hwid", hwid)
                .header("x-device-os", "android")
                .header("x-ver-os", Build.VERSION.RELEASE.filter { it.code in 32..126 })
                .header("x-device-model", Build.MODEL.filter { it.code in 32..126 }.ifEmpty { "Android" })
                .build()
            fun fetch(client: OkHttpClient): LoadedSubscription =
                client.newCall(request).execute().use { response ->
                    if (response.header("x-hwid-max-devices-reached").equals("true", ignoreCase = true)) throw DeviceLimitReached()
                    if (!response.isSuccessful) throw ApiException(response.code, statusMessage(response.code))
                    val body = response.body?.string().orEmpty()
                    val parsed = SubscriptionParser.parse(body)
                    if (parsed.nodes.isEmpty()) throw ApiException(0, "В подписке нет поддерживаемых серверов.")
                    val headers = response.headers.toMultimap().mapValues { it.value.first() }.mapKeys { it.key.lowercase() }
                    synchronized(cacheLock) {
                        if (expectedEpoch != epoch.get()) throw kotlinx.coroutines.CancellationException("Account changed")
                        store.put(KEY_CACHE, body)
                        store.put(KEY_META, SubscriptionParser.encodeMetaHeaders(headers))
                        store.put(KEY_URL, url)
                    }
                    LoadedSubscription(parsed, SubscriptionParser.parseMeta(headers), false, expectedEpoch)
                }
            try {
                fetch(http)
            } catch (error: java.io.IOException) {
                if (error is javax.net.ssl.SSLException) throw error
                val previous = synchronized(cacheLock) {
                    if (url == savedUrl() && epoch.get() == expectedEpoch) cached() else null
                } ?: throw ApiException(0, "Не удалось загрузить серверы. Проверьте интернет.")
                val nodes = previous.parsed.nodes
                val selected = nodes.firstOrNull { it.id == store.get("selected_node") }
                val candidates = (listOfNotNull(selected) + nodes).distinctBy { it.id }.take(2)
                for (node in candidates) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    try {
                        viaServer?.invoke(node, request, ::fetch)?.let { return@withContext it }
                    } catch (network: java.io.IOException) {
                        if (network is javax.net.ssl.SSLException) throw network
                    }
                }
                if (!isCurrent(previous)) throw kotlinx.coroutines.CancellationException("Account changed")
                previous
            }
        }
    }

    /** Подписка из кэша нужна, когда сеть заблокирована и подключиться можно только к известному серверу. */
    fun cached(): LoadedSubscription? = synchronized(cacheLock) {
        val body = store.get(KEY_CACHE) ?: return@synchronized null
        val parsed = SubscriptionParser.parse(body)
        if (parsed.nodes.isEmpty()) null else LoadedSubscription(parsed, SubscriptionParser.decodeMetaHeaders(store.get(KEY_META)), true, epoch.get())
    }

    /** Последняя рабочая ссылка: подписка обновится при запуске, даже если бот сейчас недоступен. */
    fun savedUrl(): String? = synchronized(cacheLock) { store.get(KEY_URL) }

    fun clear() = synchronized(cacheLock) {
        epoch.incrementAndGet()
        store.put(KEY_CACHE, null)
        store.put(KEY_META, null)
        store.put(KEY_URL, null)
    }

    private fun statusMessage(code: Int) = when (code) {
        403, 404 -> "Подписка не найдена или превышен лимит устройств."
        429 -> "Слишком много запросов. Попробуйте позже."
        else -> "Сервер подписки вернул ошибку $code."
    }

    private companion object {
        const val KEY_META = "subscription_meta_headers"
        const val KEY_CACHE = "subscription_cache"
        const val KEY_URL = "subscription_url"
        const val KEY_HWID = "hwid"
    }
}
