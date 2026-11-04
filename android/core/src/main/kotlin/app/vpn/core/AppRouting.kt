package app.vpn.core

/** Какие приложения идут через VPN: настройка из редактора плюс личный выбор клиента. Выбор клиента всегда важнее. */
object AppRouting {
    fun resolve(mode: String, packages: List<String>, userBypass: Collection<String>): Pair<String, List<String>> = when (mode) {
        "include" -> "include" to packages.filter { it !in userBypass }
        "exclude" -> "exclude" to (packages + userBypass).distinct()
        else -> if (userBypass.isEmpty()) "all" to emptyList() else "exclude" to userBypass.distinct()
    }
}
