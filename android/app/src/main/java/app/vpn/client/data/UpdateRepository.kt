package app.vpn.client.data

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import app.vpn.client.BuildConfig
import app.vpn.core.AppUpdate
import app.vpn.core.Json
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Downloads and verifies a release before making it available in Android Downloads. */
class UpdateRepository(private val context: Context, private val http: OkHttpClient, private val store: SecureStore) {
    private val origin = URI(BuildConfig.CONFIG_URL)
    private val transferHttp by lazy { http.newBuilder().callTimeout(0, TimeUnit.SECONDS).followRedirects(false).build() }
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

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun downloadDirect(update: AppUpdate, onProgress: (Int) -> Unit) {
        val url = downloadUrl(update) ?: throw ApiException(0, "Адрес обновления недействителен.")
        store.get(DOWNLOAD_KEY)?.substringAfter(':')?.toLongOrNull()?.let { id ->
            runCatching { discardDownload(id) }
        }
        val resolver = context.contentResolver
        val file = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "KVNUncleMisha-${update.versionCode}.apk")
            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }) ?: throw ApiException(0, "Не удалось создать файл в папке загрузок.")
        var published = false
        try {
            transferHttp.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw ApiException(response.code, "Сервер обновлений вернул ошибку ${response.code}.")
                val body = response.body ?: throw IOException("Empty download")
                if (body.contentLength() >= 0 && body.contentLength() != update.size) {
                    throw ApiException(0, "Размер файла обновления не совпал.")
                }
                val digest = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                var progress = 0
                val output = resolver.openOutputStream(file) ?: throw IOException("Cannot write download")
                output.use {
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        if (bytes > update.size) throw ApiException(0, "Размер файла обновления не совпал.")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        val next = (bytes * 100 / update.size).toInt().coerceAtMost(99)
                        if (next != progress) {
                            progress = next
                            onProgress(progress)
                        }
                    }
                }
                if (bytes != update.size || digest.digest().joinToString("") { "%02x".format(it) } != update.sha256) {
                    throw ApiException(0, "Файл обновления повреждён. Скачайте его снова.")
                }
            }
            val updated = resolver.update(file, ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }, null, null)
            if (updated != 1) throw IOException("Cannot publish download")
            published = true
            onProgress(100)
        } catch (_: IOException) {
            throw ApiException(0, "Загрузка прервалась. Проверьте интернет и повторите попытку.")
        } finally {
            if (!published) runCatching { resolver.delete(file, null, null) }
        }
    }

    suspend fun download(update: AppUpdate, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        if (update.size <= 0) throw ApiException(0, "Сервер указал неверный размер обновления.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            downloadDirect(update, onProgress)
            return@withContext
        }
        val id = startDownload(update)
        var lastBytes = -1L
        var lastProgressAt = SystemClock.elapsedRealtime()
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
            if (status.bytes != lastBytes) {
                lastBytes = status.bytes
                lastProgressAt = SystemClock.elapsedRealtime()
            } else if (SystemClock.elapsedRealtime() - lastProgressAt >= 60_000L) {
                discardDownload(id)
                throw ApiException(0, "Загрузка остановилась. Проверьте интернет и повторите попытку.")
            }
            onProgress((status.bytes.coerceIn(0L, update.size) * 100 / update.size).toInt().coerceAtMost(99))
            delay(500)
        }
    }

    private companion object {
        const val DOWNLOAD_KEY = "android_update_download"
    }
}
