package app.vpn.core

/** Расписание фоновых проверок VPN: реже при простое, чаще при подозрении на сбой. */
object AdaptivePolling {
    const val CONFIRM_MS = 8_000L
    const val SCREEN_OFF_FIRST_MS = 10_000L
    const val CHECK_MS = 90_000L
    const val RUST_NO_REPLIES_MS = 15_000L
    const val SCREEN_OFF_QUIET_MS = 15 * 60_000L
    const val SCREEN_OFF_ACTIVE_MS = 5 * 60_000L
    const val HIDDEN_NOTIFICATION_QUIET_MS = 30 * 60_000L
    const val HIDDEN_NOTIFICATION_ACTIVE_MS = 10 * 60_000L

    fun intervalMs(
        interactive: Boolean,
        quiet: Boolean,
        powerSave: Boolean,
        notificationsHidden: Boolean,
        hasRust: Boolean,
        hasReplies: Boolean,
        confirming: Boolean,
        failedProbes: Int,
        wasInteractive: Boolean,
    ): Long = when {
        failedProbes == 1 || confirming -> CONFIRM_MS
        interactive && quiet && powerSave -> CHECK_MS * 2
        interactive && hasRust && !hasReplies -> RUST_NO_REPLIES_MS
        interactive -> CHECK_MS
        wasInteractive -> SCREEN_OFF_FIRST_MS
        quiet && notificationsHidden -> HIDDEN_NOTIFICATION_QUIET_MS
        quiet -> SCREEN_OFF_QUIET_MS
        notificationsHidden -> HIDDEN_NOTIFICATION_ACTIVE_MS
        else -> SCREEN_OFF_ACTIVE_MS
    }
}

/** Срок, в течение которого результат проверки БС можно переиспользовать для той же сети. */
object RestrictionCache {
    const val SAME_NETWORK_TTL_NANOS = 5 * 60_000_000_000L
    const val NEGATIVE_TTL_NANOS = 60_000_000_000L
}
