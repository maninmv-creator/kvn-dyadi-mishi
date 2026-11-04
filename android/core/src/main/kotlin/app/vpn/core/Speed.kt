package app.vpn.core

import kotlin.math.log10
import kotlin.math.max

/** Скорость в байтах в секунду. */
data class Speed(val down: Long, val up: Long)

object SpeedFormat {
    /** Провайдеры указывают скорость в мегабитах, поэтому показываем в тех же единицах. */
    fun label(bytesPerSecond: Long): String {
        val kilobits = bytesPerSecond * 8 / 1000.0
        return when {
            kilobits < 1000 -> "${kilobits.toLong()} Кбит/с"
            kilobits < 100_000 -> String.format(java.util.Locale.forLanguageTag("ru"), "%.1f Мбит/с", kilobits / 1000)
            else -> "${(kilobits / 1000).toLong()} Мбит/с"
        }
    }

    /** Сила пульса от 0 до 1. Шкала логарифмическая, иначе небольшая скорость была бы почти не видна. */
    fun level(speed: Speed): Float {
        val megabits = (speed.down + speed.up) * 8 / 1_000_000.0
        return (log10(1 + megabits * 3) / 2.5).coerceIn(0.0, 1.0).toFloat()
    }
}

/** Считает скорость по растущим счётчикам байтов и немного сглаживает скачки. */
class SpeedSampler {
    private var lastDown = -1L
    private var lastUp = -1L
    private var lastAt = 0L
    private var down = 0.0
    private var up = 0.0

    fun reset() {
        lastDown = -1
        lastUp = -1
        down = 0.0
        up = 0.0
    }

    fun add(totalDown: Long, totalUp: Long, atMillis: Long): Speed {
        val seconds = (atMillis - lastAt) / 1000.0
        // Счётчики обнуляются при перезапуске ядра: такой замер пропускаем.
        if (lastDown >= 0 && seconds > 0 && totalDown >= lastDown && totalUp >= lastUp) {
            down = down * 0.35 + (totalDown - lastDown) / seconds * 0.65
            up = up * 0.35 + (totalUp - lastUp) / seconds * 0.65
        }
        lastDown = totalDown
        lastUp = totalUp
        lastAt = atMillis
        return Speed(max(0.0, down).toLong(), max(0.0, up).toLong())
    }
}

object XrayMetrics {
    /** Служебные выходы не идут в счёт: фрагментация считала бы те же данные второй раз, остальные не дают трафика через VPN-сервер. */
    private val SKIP = setOf("direct", "block", "dns-out", "fragment", "metrics_out")

    /** Возвращает скачанное и отправленное всего. */
    fun totals(body: Any?): Pair<Long, Long>? {
        val outbound = body.asObj()["stats"].asObj()["outbound"] as? Map<*, *> ?: return null
        var down = 0L
        var up = 0L
        for ((tag, value) in outbound) {
            if (tag in SKIP) continue
            val o = value.asObj()
            down += o.long("downlink")
            up += o.long("uplink")
        }
        return down to up
    }
}
