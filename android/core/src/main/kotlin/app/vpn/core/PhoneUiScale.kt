package app.vpn.core

/** Единые пропорции интерфейса на телефонах: ширина экрана приводится к эталону 412dp. */
object PhoneUiScale {
    const val REFERENCE_WIDTH_DP = 412f

    fun factor(screenWidthDp: Int): Float {
        if (screenWidthDp <= 0) return 1f
        return (screenWidthDp / REFERENCE_WIDTH_DP).coerceIn(0.80f, 1.10f)
    }
}