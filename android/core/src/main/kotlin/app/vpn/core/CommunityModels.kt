package app.vpn.core

import java.net.URLEncoder
import java.util.Locale

data class ReferralInfo(val siteUrl: String?, val botUrl: String?, val description: String, val invited: Int, val purchased: Int, val earned: String, val earnedDays: Int)
data class RouletteSector(val id: String, val label: String, val color: String)
data class RouletteSubscription(val id: String, val name: String)
data class RouletteInfo(val enabled: Boolean, val canSpin: Boolean, val pendingReward: Boolean, val secondsLeft: Long, val sectors: List<RouletteSector>, val subscriptions: List<RouletteSubscription>, val history: List<String>, val eligibilityMessage: String? = null, val availableSpins: Long? = null)
data class RouletteResult(val id: String, val sectorId: String, val label: String, val notice: String? = null)

object CommunityMapper {
    fun referrals(body: Any?, config: Any?): ReferralInfo {
        val o = body.asObj(); val c = config.asObj()
        val code = o.str("referralCode")
        val site = c.str("publicAppUrl").trimEnd('/').takeIf { it.startsWith("https://") }
        val bot = c.str("telegramBotUsername").removePrefix("@").takeIf { Regex("[A-Za-z0-9_]{5,32}").matches(it) }
        val reward = when (o.str("referralRewardMode")) {
            "days" -> "Вознаграждение: ${o.int("referralRewardDays")} дн. подписки."
            "balance" -> "Вознаграждение: ${money(o.dbl("referralRewardAmount"), o.str("referralRewardCurrency", "rub"))} на баланс."
            else -> "Вознаграждение: ${o.dbl("referralPercent")}% от оплат приглашённых пользователей." + (if (o.dbl("referralPercentLevel2") > 0) " Второй уровень: ${o.dbl("referralPercentLevel2")}% ." else "")
        }
        return ReferralInfo(
            if (code.isNotBlank() && site != null) "$site/cabinet/register?ref=${URLEncoder.encode(code, "UTF-8")}" else null,
            if (code.isNotBlank() && bot != null) "https://t.me/$bot?start=ref_${URLEncoder.encode(code, "UTF-8")}" else null,
            "Приглашайте друзей по своей ссылке на сайт или в Telegram-бота. Друг должен зарегистрироваться по этой ссылке. $reward Начисление выполняется сервисом по условиям реферальной программы.",
            o.int("referralCount"), o.int("l1Purchased"), money(o.dbl("totalEarned", o.dbl("totalEarnings")), o.str("referralRewardCurrency", "rub")), o.int("referralDaysEarned"),
        )
    }
    fun roulette(body: Any?): RouletteInfo {
        val o = body.asObj()
        return RouletteInfo(o.bool("enabled"), o.bool("canSpin"), o.bool("pendingReward"), o.long("secondsLeft").coerceAtLeast(0),
            o["sectors"].asList().map { it.asObj() }.filter { it.str("id").isNotBlank() }.map { RouletteSector(it.str("id"), it.str("label"), it.str("color", "#d6a363")) },
            o["subscriptions"].asList().map { it.asObj() }.filter { it.str("id").isNotBlank() }.map { RouletteSubscription(it.str("id"), it.str("name", "Подписка")) },
            o["recentSpins"].asList().map { it.asObj() }.map { it.str("rewardLabel") }.filter { it.isNotBlank() },
            o.str("eligibilityMessage").takeIf { it.isNotBlank() },
        )
    }
    fun result(body: Any?): RouletteResult {
        val o = body.asObj()
        require(o.str("spinId").isNotBlank() && o["reward"].asObj().str("label").isNotBlank()) { "Не удалось получить результат. Обновите рулетку перед новой попыткой." }
        return RouletteResult(o.str("spinId"), o.str("sectorId"), o["reward"].asObj().str("label"))
    }
    private fun money(amount: Double, currency: String) = String.format(Locale.forLanguageTag("ru"), "%.2f %s", amount, StealthnetMapper.symbol(currency))
}
