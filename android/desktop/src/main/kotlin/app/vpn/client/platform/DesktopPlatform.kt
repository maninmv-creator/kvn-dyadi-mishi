package app.vpn.client.platform

import java.awt.Desktop
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission

enum class DesktopOs { WINDOWS, LINUX, MACOS, OTHER }

/** Платформенные различия desktop-клиента: Windows, Linux (amd64) и macOS (arm64). */
object DesktopPlatform {
    val os: DesktopOs = run {
        val name = System.getProperty("os.name").orEmpty().lowercase()
        when {
            name.startsWith("windows") -> DesktopOs.WINDOWS
            name.startsWith("mac") || name.startsWith("darwin") -> DesktopOs.MACOS
            name.contains("linux") -> DesktopOs.LINUX
            else -> DesktopOs.OTHER
        }
    }

    val isWindows: Boolean get() = os == DesktopOs.WINDOWS
    val isLinux: Boolean get() = os == DesktopOs.LINUX
    val isMac: Boolean get() = os == DesktopOs.MACOS

    /** Имя бинарника Xray в ресурсах приложения. */
    val xrayExecutable: String get() = if (isWindows) "xray.exe" else "xray"

    /** Папка настроек: прежняя на Windows, ~/.config/KVN на Unix. */
    val configDir: File
        get() = if (isWindows) {
            File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "ru.unclemisha.kvn")
        } else {
            File(System.getProperty("user.home"), ".config/KVN")
        }

    /** Значение заголовка x-device-os для панели. */
    val deviceOs: String
        get() = when (os) {
            DesktopOs.WINDOWS -> "windows"
            DesktopOs.MACOS -> "macos"
            DesktopOs.LINUX -> "linux"
            else -> "linux"
        }

    /** Ограничивает доступ к файлу только владельцу (600). */
    fun restrictFile(file: File) {
        if (isWindows) return
        runCatching {
            Files.setPosixFilePermissions(file.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
        }
    }

    /** Ограничивает доступ к папке только владельцу (700). */
    fun restrictDir(dir: File) {
        if (isWindows) return
        runCatching {
            Files.setPosixFilePermissions(
                dir.toPath(),
                setOf(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE,
                ),
            )
        }
    }

    /** Открывает ссылку в системном браузере. */
    fun openUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val desktop = runCatching { if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) Desktop.getDesktop().browse(uri) }.isSuccess
        if (desktop) return true
        val command = when (os) {
            DesktopOs.MACOS -> "open"
            DesktopOs.WINDOWS -> return false
            else -> "xdg-open"
        }
        return runCatching {
            val process = ProcessBuilder(command, url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
            process.isAlive || process.exitValue() == 0
        }.getOrDefault(false)
    }

    /** Путь к исполняемому файлу упакованного приложения (если запущено не из Gradle). */
    fun packagedExecutable(): File? {
        val path = System.getProperty("jpackage.app-path").orEmpty()
        return path.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
    }

    fun pathExists(path: String): Boolean = runCatching { Path.of(path).toFile().exists() }.getOrDefault(false)
}
