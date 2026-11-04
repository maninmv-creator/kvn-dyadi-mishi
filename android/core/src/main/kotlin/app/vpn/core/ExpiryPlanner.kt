package app.vpn.core

data class ExpiryWatch(val subscriptionId: String, val name: String, val endEpochSeconds: Long)
data class ExpirySettings(val daysBefore: List<Int>, val notifyExpired: Boolean)
data class ExpiryNotice(val watch: ExpiryWatch, val expired: Boolean, val daysLeft: Int, val keys: Set<String>)

/** Решает, какое уведомление показать. Каждый порог срабатывает один раз для каждой даты окончания. */
object ExpiryPlanner {
    private const val DAY = 86_400L
    private const val EXPIRED_WINDOW_DAYS = 14

    /** Неполный день считается целым: при 25 часах до конца осталось 2 дня. */
    fun daysLeft(endEpochSeconds: Long, nowEpochSeconds: Long): Int {
        val left = endEpochSeconds - nowEpochSeconds
        return if (left <= 0) 0 else ((left + DAY - 1) / DAY).toInt()
    }

    fun plan(watch: ExpiryWatch, now: Long, settings: ExpirySettings, sent: Set<String>): ExpiryNotice? {
        val base = "${watch.subscriptionId}|${watch.endEpochSeconds}"
        if (watch.endEpochSeconds <= now) {
            val tooOld = now - watch.endEpochSeconds > EXPIRED_WINDOW_DAYS * DAY
            val key = "$base|expired"
            return if (!settings.notifyExpired || tooOld || key in sent) null else ExpiryNotice(watch, true, 0, setOf(key))
        }
        val days = daysLeft(watch.endEpochSeconds, now)
        val crossed = settings.daysBefore.filter { days <= it }
        val nearest = crossed.minOrNull() ?: return null
        if ("$base|$nearest" in sent) return null
        return ExpiryNotice(watch, false, days, crossed.map { "$base|$it" }.toSet())
    }

    fun render(template: String, notice: ExpiryNotice): String =
        template.replace("{days}", notice.daysLeft.toString()).replace("{name}", notice.watch.name)
}
