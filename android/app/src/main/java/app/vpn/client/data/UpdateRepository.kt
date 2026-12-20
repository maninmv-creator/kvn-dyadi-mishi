package app.vpn.client.data

import android.content.Context
import app.vpn.client.BuildConfig
import app.vpn.core.AppUpdate
import app.vpn.core.Json
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Keeps verified updates in the private cache until Android's installer reads them. */
class UpdateRepository(private val context: Context, private val http: OkHttpClient) {
    private val origin = URI(BuildConfig.CONFIG_URL)
    private val transferHttp by lazy {
        http.newBuilder().callTimeout(0, TimeUnit.SECONDS).followRedirects(false).build()
    }
    private val transferLock = Mutex()
    private val updateDir get() = File(context.cacheDir, "app-updates")

    private fun destination(update: AppUpdate) = File(updateDir, "${update.sha256}.apk")

    fun downloadedFile(update: AppUpdate): File? = destination(update).takeIf {
        downloadUrl(update) != null && it.isFile && it.length() == update.size
    }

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

    suspend fun download(update: AppUpdate, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        transferLock.withLock {
            if (update.size <= 0) throw ApiException(0, "Сервер указал неверный размер обновления.")
            val url = downloadUrl(update) ?: throw ApiException(0, "Адрес обновления недействителен.")
            val cached = downloadedFile(update)
            if (cached != null) {
                val hash = MessageDigest.getInstance("SHA-256")
                cached.inputStream().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        hash.update(buffer, 0, size)
                    }
                }
                if (hash.digest().joinToString("") { "%02x".format(it) } != update.sha256) {
                    cached.delete()
                    throw ApiException(0, "Контрольная сумма не совпала. Скачайте обновление снова.")
                }
                onProgress(100)
                return@withLock
            }
            if (!updateDir.isDirectory && !updateDir.mkdirs()) throw ApiException(0, "Не удалось подготовить папку обновлений.")
            val partial = File(updateDir, "${update.sha256}.part")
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
                    partial.outputStream().use { output ->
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
                if (!partial.renameTo(destination(update))) throw IOException("Cannot save update")
                updateDir.listFiles()?.filter { it.name != destination(update).name }?.forEach { it.delete() }
                onProgress(100)
            } catch (_: IOException) {
                throw ApiException(0, "Не удалось скачать обновление. Проверьте интернет и свободное место, затем повторите попытку.")
            } finally {
                partial.delete()
            }
        }
    }
}
