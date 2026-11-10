package app.vpn.client.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import app.vpn.client.BuildConfig
import app.vpn.core.AppUpdate
import app.vpn.core.Json
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Проверяет и скачивает новую сборку с сервера редактора.
 * Проверяет размер, SHA-256, пакет и подпись до передачи системному установщику.
 */
class UpdateRepository(private val context: Context, http: OkHttpClient) {
    private val client = http
    private val downloadLock = Mutex()
    private val downloader = http.newBuilder()
        .followRedirects(false)
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun resolve(path: String) = URI(BuildConfig.CONFIG_URL).resolve(path).toString()

    @Suppress("DEPRECATION")
    private fun verifyArchive(file: File, update: AppUpdate) {
        val manager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        fun certificates(info: PackageInfo?): Set<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28) info?.signingInfo?.apkContentsSigners else info?.signatures
            return signatures.orEmpty().map { it.toCharsString() }.toSet()
        }
        val archive = manager.getPackageArchiveInfo(file.absolutePath, flags)
        val installed = certificates(manager.getPackageInfo(context.packageName, flags))
        if (archive == null || archive.packageName != context.packageName ||
            PackageInfoCompat.getLongVersionCode(archive) != update.versionCode ||
            installed.isEmpty() || certificates(archive) != installed) {
            throw ApiException(0, "Обновление не прошло проверку пакета или подписи.")
        }
    }

    /** Возвращает сборку, только если она новее установленной. При ошибке связи бросает ApiException. */
    suspend fun fetch(): AppUpdate? = withContext(Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url(resolve("/v1/update")).build()).execute().use { response ->
                when {
                    response.code == 404 -> null
                    !response.isSuccessful -> throw ApiException(response.code, "Сервер обновлений вернул ошибку ${response.code}.")
                    else -> AppUpdate.parse(Json.parse(response.body?.string().orEmpty()))?.takeIf { it.isNewerThan(BuildConfig.VERSION_CODE.toLong()) }
                }
            }
        } catch (e: java.io.IOException) {
            throw ApiException(0, "Не удалось проверить обновления. Проверьте интернет.")
        }
    }

    /** Для фоновой проверки: ошибка сети просто означает, что проверим в следующий раз. */
    suspend fun check(): AppUpdate? = runCatching { fetch() }.getOrNull()

    suspend fun download(update: AppUpdate, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
      downloadLock.withLock {
        if (update.url != "/apk/${update.sha256}.apk" || update.size <= 0L) {
            throw ApiException(0, "Сервер указал некорректный файл обновления.")
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "update-${update.versionCode}.apk")
        if (target.isFile && target.length() == update.size) {
            val digest = MessageDigest.getInstance("SHA-256")
            target.inputStream().use { stream ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val n = stream.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } == update.sha256) {
                verifyArchive(target, update)
                onProgress(100)
                return@withLock target
            }
        }
        target.delete()
        dir.listFiles()?.filter { it != target }?.forEach { it.delete() }
        val partial = File(dir, "partial.apk")
        try {
            downloader.newCall(Request.Builder().url(resolve(update.url)).build()).execute().use { response ->
                if (!response.isSuccessful) throw ApiException(response.code, "Сервер не отдал обновление (${response.code}).")
                val body = response.body ?: throw ApiException(0, "Сервер не отдал обновление.")
                val total = update.size
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var lastPercent = -1
                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            done += read
                            if (done > total) throw ApiException(0, "Размер обновления не совпадает.")
                            val percent = if (total > 0) (done * 100 / total).toInt().coerceAtMost(100) else 0
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (done != total || actual != update.sha256) throw ApiException(0, "Файл обновления повреждён. Попробуйте ещё раз.")
            }
            verifyArchive(partial, update)
            if (!partial.renameTo(target)) throw ApiException(0, "Не удалось сохранить обновление.")
            target
        } catch (e: java.io.IOException) {
            throw ApiException(0, "Загрузка прервалась. Проверьте интернет и попробуйте ещё раз.")
        } finally {
            partial.delete()
        }
      }
    }
}
