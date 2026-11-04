package app.vpn.client.data

import app.vpn.core.AdminPost
import app.vpn.core.Json
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Записи администратора с сервера редактора. Система Android и Windows показывает их без сервиса push-уведомлений. */
class PostsClient(private val http: OkHttpClient, private val store: SecureStore, configUrl: String) {
    private val url = URI(configUrl).resolve("/v1/posts").toString()

    suspend fun fetch(): List<AdminPost>? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful) AdminPost.parseList(Json.parse(r.body?.string().orEmpty())) else null
            }
        }.getOrNull()
    }

    /** Возвращает ещё не показанные уведомления и запоминает их. */
    @Synchronized
    fun takeUnseen(posts: List<AdminPost>): List<AdminPost> {
        val last = store.get(KEY_LAST)?.toLongOrNull()
        val unseen = AdminPost.unseen(posts, last)
        val newest = posts.maxOfOrNull { it.id } ?: 0L
        if (last == null || newest > last) store.put(KEY_LAST, newest.toString())
        return unseen
    }

    private companion object {
        const val KEY_LAST = "posts_last_seen"
    }
}
