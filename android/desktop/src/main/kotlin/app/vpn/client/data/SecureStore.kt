package app.vpn.client.data

import app.vpn.client.platform.DesktopPlatform
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Properties

/**
 * Хранит токены и подписку. На Windows значения шифруются DPAPI (прочитать может только этот
 * пользователь), на Linux/macOS используется файл secure.properties с правами 600 в ~/.config/KVN.
 */
class SecureStore : SessionStorage {
    // Storage identity must not depend on a translated brand or command-line encoding.
    val dir: File = DesktopPlatform.configDir.apply {
        check(isDirectory || mkdirs()) { "Не удалось создать папку настроек приложения." }
        DesktopPlatform.restrictDir(this)
    }
    private val file = File(dir, "secure.properties")
    private val data = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }

    private fun encode(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (DesktopPlatform.isWindows) return Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes))
        // На Unix системного хранилища ключей без внешних зависимостей нет: прячем от случайного
        // взгляда base64 и закрываем сам файл правами 600.
        return Base64.getEncoder().encodeToString(bytes)
    }

    private fun decode(encoded: String): String? = runCatching {
        val bytes = Base64.getDecoder().decode(encoded)
        val plain = if (DesktopPlatform.isWindows) Crypt32Util.cryptUnprotectData(bytes) else bytes
        String(plain, Charsets.UTF_8)
    }.getOrNull()

    @Synchronized
    override fun put(key: String, value: String?) {
        if (value == null) {
            data.remove(key)
        } else {
            data.setProperty(key, encode(value))
        }
        val tmp = File(dir, "secure.tmp")
        tmp.outputStream().use { data.store(it, null) }
        DesktopPlatform.restrictFile(tmp)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        DesktopPlatform.restrictFile(file)
    }

    @Synchronized
    override fun get(key: String): String? {
        val encoded = data.getProperty(key) ?: return null
        return decode(encoded)
    }
}
