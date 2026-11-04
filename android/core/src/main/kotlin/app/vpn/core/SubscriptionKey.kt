package app.vpn.core

/** Ключ для входа: ссылка подписки или её короткий код. */
object SubscriptionKey {
    private val CODE = Regex("^[A-Za-z0-9_-]{6,128}$")
    private val URL = Regex("^https?://[^\\s]+/[^\\s]+$")

    /** Возвращает ссылку для бота или null, если это не ключ подписки. */
    fun normalize(input: String): String? {
        val key = input.trim()
        return when {
            key.length > 2048 -> null
            URL.matches(key) -> key
            // Боту важен только код из ссылки, адрес здесь условный.
            CODE.matches(key) -> "https://subscription.invalid/sub/$key"
            else -> null
        }
    }
}
