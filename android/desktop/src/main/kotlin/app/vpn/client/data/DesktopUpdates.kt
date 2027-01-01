package app.vpn.client.data

import app.vpn.client.BuildInfo
import app.vpn.client.platform.DesktopPlatform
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
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Проверяет, скачивает и запускает установщик новой версии с сервера редактора.
 * Автообновление через MSI поддерживается только на Windows; на Linux/macOS обновление
 * выполняется установкой новой сборки (.deb/.tar.gz/.dmg) поверх старой.
 */
class DesktopUpdates(private val http: OkHttpClient, private val dir: File) {
    private val downloader = http.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private fun resolve(path: String) = URI(BuildInfo.CONFIG_URL).resolve(path).toString()

    suspend fun fetch(): AppUpdate? = withContext(Dispatchers.IO) {
        if (!DesktopPlatform.isWindows) return@withContext null
        try {
            http.newCall(Request.Builder().url(resolve("/v1/update?platform=windows")).build()).execute().use { r ->
                when {
                    r.code == 404 -> null
                    !r.isSuccessful -> throw ApiException(r.code, "Сервер обновлений вернул ошибку ${r.code}.")
                    else -> AppUpdate.parse(Json.parse(r.body?.string().orEmpty()))?.takeIf { it.url.endsWith(".msi") && it.isNewerThan(BuildInfo.VERSION_CODE) }
                }
            }
        } catch (e: java.io.IOException) {
            throw ApiException(0, "Не удалось проверить обновления. Проверьте интернет.")
        }
    }

    suspend fun download(update: AppUpdate, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        check(DesktopPlatform.isWindows) { "Автоматическая установка обновлений доступна только в Windows." }
        val folder = File(dir, "updates").apply { mkdirs() }
        val target = File(folder, "update-${update.versionCode}.msi")
        if (target.isFile && target.length() == update.size) {
            val digest = MessageDigest.getInstance("SHA-256")
            target.inputStream().use { stream ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val n = stream.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } == update.sha256) {
                onProgress(100)
                return@withContext target
            }
        }
        folder.listFiles()?.filter { it != target }?.forEach { it.delete() }
        val partial = File(folder, "partial.tmp")
        try {
            downloader.newCall(Request.Builder().url(resolve(update.url)).build()).execute().use { r ->
                if (!r.isSuccessful) throw ApiException(r.code, "Сервер не отдал обновление (${r.code}).")
                val body = r.body ?: throw ApiException(0, "Сервер не отдал обновление.")
                val total = body.contentLength().takeIf { it > 0 } ?: update.size
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var last = -1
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
                            val percent = if (total > 0) (done * 100 / total).toInt().coerceAtMost(100) else 0
                            if (percent != last) {
                                last = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (actual != update.sha256) throw ApiException(0, "Файл обновления повреждён. Попробуйте ещё раз.")
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) throw ApiException(0, "Не удалось сохранить обновление.")
            target
        } catch (e: java.io.IOException) {
            throw ApiException(0, "Загрузка прервалась. Проверьте интернет и попробуйте ещё раз.")
        } finally {
            partial.delete()
        }
    }

    /** Установщик не может заменить запущенное приложение, поэтому отдельный файл дождётся выхода и откроет новую версию. */
    fun launchInstaller(msi: File) {
        check(DesktopPlatform.isWindows) { "Автоматическая установка обновлений доступна только в Windows." }
        val app = System.getProperty("jpackage.app-path").orEmpty()
        val script = File(msi.parentFile, "install.cmd")
        val restart = if (app.isNotEmpty()) "start \"\" \"$app\"\r\n" else ""
        script.writeText("@echo off\r\nchcp 65001 >nul\r\ntimeout /t 2 /nobreak >nul\r\nmsiexec /i \"${msi.path}\" /passive /norestart\r\n$restart", Charsets.UTF_8)
        ProcessBuilder("cmd", "/c", script.path).start()
    }
}
