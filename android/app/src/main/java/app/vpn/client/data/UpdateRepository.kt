package app.vpn.client.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import app.vpn.client.BuildConfig
import app.vpn.core.AppUpdate
import app.vpn.core.Json
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Downloads the signed release through Android's download service. */
class UpdateRepository(private val context: Context, private val http: OkHttpClient, private val store: SecureStore) {
    private val origin = URI(BuildConfig.CONFIG_URL)
    private val downloads get() = context.getSystemService(DownloadManager::class.java)
        ?: throw ApiException(0, "Системные загрузки недоступны.")

    private fun downloadUrl(update: AppUpdate): String? =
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

    @Synchronized
    @Suppress("DEPRECATION")
    private fun startDownload(update: AppUpdate): Long {
        val saved = store.get(DOWNLOAD_KEY)
        val existing = saved?.substringAfter(':')?.toLongOrNull()
        if (existing != null) {
            if (saved?.substringBefore(':') == update.sha256 && downloadStatus(existing) != null) return existing
            downloads.remove(existing)
            store.put(DOWNLOAD_KEY, null)
        }
        val url = downloadUrl(update) ?: throw ApiException(0, "Адрес обновления недействителен.")
        val name = "KVNUncleMisha-${update.versionCode}.apk"
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("КВН от дяди Миши ${update.versionName}")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        } else {
            request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
            request.setVisibleInDownloadsUi(true)
        }
        return downloads.enqueue(request).also { store.put(DOWNLOAD_KEY, "${update.sha256}:$it") }
    }

    private data class DownloadStatus(val status: Int, val bytes: Long)

    private fun downloadStatus(id: Long): DownloadStatus? =
        downloads.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            DownloadStatus(
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
            )
        }

    @Synchronized
    private fun discardDownload(id: Long) {
        if (store.get(DOWNLOAD_KEY)?.substringAfter(':')?.toLongOrNull() == id) {
            downloads.remove(id)
            store.put(DOWNLOAD_KEY, null)
        }
    }

    suspend fun download(update: AppUpdate, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        if (update.size <= 0) throw ApiException(0, "Сервер указал неверный размер обновления.")
        val id = startDownload(update)
        while (true) {
            val status = downloadStatus(id)
            if (status == null || status.status == DownloadManager.STATUS_FAILED) {
                discardDownload(id)
                throw ApiException(0, "Не удалось скачать обновление. Повторите попытку.")
            }
            if (status.status == DownloadManager.STATUS_SUCCESSFUL) {
                val uri = downloads.getUriForDownloadedFile(id)
                val digest = MessageDigest.getInstance("SHA-256")
                val verified = uri != null && status.bytes == update.size &&
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count == -1) break
                            digest.update(buffer, 0, count)
                        }
                        digest.digest().joinToString("") { "%02x".format(it) } == update.sha256
                    } == true
                if (!verified) {
                    discardDownload(id)
                    throw ApiException(0, "Контрольная сумма обновления не совпала. Скачайте его снова.")
                }
                onProgress(100)
                break
            }
            onProgress((status.bytes.coerceIn(0L, update.size) * 100 / update.size).toInt().coerceAtMost(99))
            delay(500)
        }
    }

    private companion object {
        const val DOWNLOAD_KEY = "android_update_download"
    }
}
