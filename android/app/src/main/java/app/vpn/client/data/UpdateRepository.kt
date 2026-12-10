package app.vpn.client.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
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
class UpdateRepository(private val context: Context, http: OkHttpClient) {
    private val origin = URI(BuildConfig.CONFIG_URL)
    private val updateHttp by lazy { http.newBuilder().followRedirects(false).build() }
    private val transferHttp by lazy {
        updateHttp.newBuilder().callTimeout(0, TimeUnit.SECONDS).build()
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

    private suspend fun matchesHash(file: File, update: AppUpdate): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == update.sha256
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(file: File, update: AppUpdate) {
        val supportsSigningInfo = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        val flags = if (supportsSigningInfo) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val manager = context.packageManager
        val archive = manager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw ApiException(0, "Не удалось прочитать данные APK обновления.")
        val code = if (supportsSigningInfo) archive.longVersionCode else archive.versionCode.toLong()
        if (archive.packageName != context.packageName || code != update.versionCode) {
            throw ApiException(0, "Пакет или номер версии APK не совпадает с обновлением.")
        }
        val installed = manager.getPackageInfo(context.packageName, flags)
        fun signers(info: PackageInfo): Set<Signature> =
            (if (supportsSigningInfo) info.signingInfo?.apkContentsSigners else info.signatures)
                ?.toSet().orEmpty()
        val expectedSigners = signers(installed)
        if (expectedSigners.isEmpty() || signers(archive) != expectedSigners) {
            throw ApiException(0, "Сертификат APK не совпадает с подписью установленного приложения.")
        }
    }

    suspend fun fetch(): AppUpdate? = withContext(Dispatchers.IO) {
        try {
            updateHttp.newCall(Request.Builder().url(origin.resolve("/v1/update").toString()).build()).execute().use { response ->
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
            if (!updateDir.isDirectory && !updateDir.mkdirs()) throw ApiException(0, "Не удалось подготовить папку обновлений.")
            val partial = File(updateDir, "${update.sha256}.part.apk")
            try {
                val cached = downloadedFile(update)
                if (cached != null && matchesHash(cached, update)) {
                    verifyPackage(cached, update)
                    onProgress(100)
                    return@withLock
                }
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
                verifyPackage(partial, update)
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
