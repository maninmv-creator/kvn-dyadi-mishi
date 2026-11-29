package app.vpn.client.data

import app.vpn.client.BuildInfo
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Properties

/** Хранит токены и подписку, зашифрованные средствами Windows: прочитать их может только этот пользователь. */
class SecureStore : SessionStorage {
    // Storage identity must not depend on a translated brand or command-line encoding.
    val dir: File = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "ru.unclemisha.kvn").apply {
        check(isDirectory || mkdirs()) { "Не удалось создать папку настроек приложения." }
    }
    private val file = File(dir, "secure.properties")
    private val data = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }

    @Synchronized
    override fun put(key: String, value: String?) {
        if (value == null) {
            data.remove(key)
        } else {
            data.setProperty(key, Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(value.toByteArray(Charsets.UTF_8))))
        }
        val tmp = File(dir, "secure.tmp")
        tmp.outputStream().use { data.store(it, null) }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    @Synchronized
    override fun get(key: String): String? {
        val encoded = data.getProperty(key) ?: return null
        return runCatching { String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(encoded)), Charsets.UTF_8) }.getOrNull()
    }
}
