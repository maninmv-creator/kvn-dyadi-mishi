package app.vpn.client.data

import app.vpn.client.BuildConfig
import app.vpn.core.AppUpdate
import app.vpn.core.Json
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Checks the release feed. The system browser handles the user-initiated APK download. */
class UpdateRepository(private val http: OkHttpClient) {
    private val origin = URI(BuildConfig.CONFIG_URL)

    fun downloadUrl(update: AppUpdate): String? =
        if (origin.scheme == "https" && update.url == "/apk/${update.sha256}.apk") {
            origin.resolve(update.url).toString()
        } else null

    suspend fun fetch(): AppUpdate? = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(origin.resolve("/v1/update").toString()).build()).execute().use { response ->
                when {
                    response.code == 404 -> null
                    !response.isSuccessful -> throw ApiException(response.code, "Сервер обновлений вернул ошибку ${response.code}.")
                    else -> AppUpdate.parse(Json.parse(response.body?.string().orEmpty()))?.takeIf {
                        it.isNewerThan(BuildConfig.VERSION_CODE.toLong()) && downloadUrl(it) != null
                    }
                }
            }
        } catch (_: IOException) {
            throw ApiException(0, "Не удалось проверить обновления. Проверьте интернет.")
        }
    }

    suspend fun check(): AppUpdate? = runCatching { fetch() }.getOrNull()
}
