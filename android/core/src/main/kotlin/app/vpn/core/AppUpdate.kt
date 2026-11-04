package app.vpn.core

/** Описание опубликованной сборки. Адрес всегда относительный: APK скачивается только с сервера редактора. */
data class AppUpdate(
    val versionCode: Long,
    val versionName: String,
    val coreVersion: String,
    val sha256: String,
    val size: Long,
    val url: String,
    val mandatory: Boolean,
    val notes: String,
) {
    fun isNewerThan(current: Long) = versionCode > current

    companion object {
        private val SHA256 = Regex("^[a-f0-9]{64}$")

        fun parse(body: Any?): AppUpdate? {
            val o = body.asObj()
            val sha = o.str("sha256")
            if (o.long("versionCode") <= 0 || !SHA256.matches(sha) || (o.str("url") != "/apk/$sha.apk" && o.str("url") != "/apk/$sha.msi")) return null
            return AppUpdate(o.long("versionCode"), o.str("versionName"), o.str("coreVersion"), sha, o.long("size"), o.str("url"), o.bool("mandatory"), o.str("notes"))
        }
    }
}
