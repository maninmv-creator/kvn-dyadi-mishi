package app.vpn.client.vpn

import android.content.Context
import java.io.File

internal object CoreAssets {
    /** Ядру нужны обычные файлы geoip.dat и geosite.dat. Копируем их при первом запуске и после обновления. */
    @Synchronized fun prepare(context: Context): File {
        val dir = File(context.filesDir, "xray").apply { mkdirs() }
        val stamp = File(dir, ".stamp")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (stamp.takeIf { it.exists() }?.readText() != version) {
            for (name in listOf("geoip.dat", "geosite.dat")) {
                val target = File(dir, "$name.tmp")
                context.assets.open(name).use { input -> target.outputStream().use { input.copyTo(it) } }
                if (!target.renameTo(File(dir, name))) throw IllegalStateException("Не удалось подготовить файлы маршрутизации.")
            }
            stamp.writeText(version)
        }
        return dir
    }
}
