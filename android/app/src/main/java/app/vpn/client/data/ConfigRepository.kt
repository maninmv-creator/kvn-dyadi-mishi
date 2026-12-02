package app.vpn.client.data

import android.content.Context
import app.vpn.client.BuildConfig
import app.vpn.core.RemoteConfig
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Загружает опубликованный в редакторе конфиг. При ошибке сети работает последняя сохранённая версия. */
class ConfigRepository(context: Context, private val http: OkHttpClient, private val store: SecureStore) {
    private val initial: RemoteConfig = store.get(KEY_BODY)?.let { runCatching { RemoteConfig.parseForApp(it) }.getOrNull() }
        ?: RemoteConfig.parseForApp(context.assets.open("default-config.json").bufferedReader().use { it.readText() })
    private val _current = MutableStateFlow(initial)
    val current: StateFlow<RemoteConfig> = _current

    val hasPublishedConfig: Boolean get() = store.get(KEY_BODY) != null

    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url(BuildConfig.CONFIG_URL)
            store.get(KEY_ETAG)?.let { builder.header("If-None-Match", it) }
            http.newCall(builder.build()).execute().use { response ->
                when {
                    response.code == 304 -> true
                    response.isSuccessful -> {
                        val body = response.body?.string().orEmpty()
                        val parsed = RemoteConfig.parseForApp(body)
                        require(parsed.version > 0) { "Конфиг не опубликован" }
                        store.put(KEY_BODY, body)
                        store.put(KEY_ETAG, response.header("ETag"))
                        _current.value = parsed
                        true
                    }
                    else -> false
                }
            }
        }.getOrDefault(false)
    }

    /** Логотип, загруженный в редактор, хранится на том же сервере, что и конфиг. */
    fun resolveMediaUrl(path: String): String =
        if (path.startsWith("/")) URI(BuildConfig.CONFIG_URL).resolve(path).toString() else path

    private companion object {
        const val KEY_BODY = "config_body"
        const val KEY_ETAG = "config_etag"
    }
}
