package app.vpn.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

/** Общая модель кабинета. Адаптеры ботов приводят свои ответы к ней. */
data class Subscription(
    val id: String,
    val status: String,
    val tariffId: String?,
    val tariffName: String?,
    val trafficLimitGb: Double,
    val trafficUsedGb: Double,
    val deviceLimit: Int,
    val endDate: String?,
    val subscriptionUrl: String?,
    val isTrial: Boolean,
    val isSecondary: Boolean = false,
    val periodDays: Int? = null,
    val remnawaveId: String? = null,
) {
    val isUsable: Boolean get() = status.lowercase() in setOf("active", "trial")
    val displayName: String get() = tariffName ?: if (isTrial) "Пробный период" else "Подписка"
}

data class TariffPeriod(val days: Int, val label: String, val priceLabel: String, val optionId: String? = null)
data class Tariff(val id: String, val name: String, val description: String?, val trafficLabel: String, val deviceLimit: Int, val periods: List<TariffPeriod>)
data class PurchaseOptions(val supported: Boolean, val tariffs: List<Tariff>)
data class PaymentMethod(val id: String, val name: String, val minKopeks: Long = 0, val maxKopeks: Long = 0)
data class TrialInfo(val available: Boolean, val days: Int, val requiresPayment: Boolean, val id: String? = null, val trafficLimitGb: Int? = null) {
    val appSignupOffer: Boolean get() = trafficLimitGb != null
    val appSignupLabel: String get() = "Пробная подписка · $days дней · $trafficLimitGb ГБ"
}
data class Balance(val label: String, val currencySymbol: String)

data class AccountProfile(
    val id: String, val email: String?, val telegramUsername: String?, val telegramLinked: Boolean?,
    val language: String, val currency: String, val createdAt: String?, val hasPassword: Boolean?,
    val totpEnabled: Boolean?, val autoRenewEnabled: Boolean?,
    val remnawaveUuid: String? = null,
    val rwDetails: RwProfileDetails? = null,
) {
    val needsLoginDetails: Boolean get() = email.isNullOrBlank() || hasPassword == false
}

data class RwProfileDetails(
    val photoVersion: String?,
    val emailEditable: Boolean,
    val emailUnconfirmed: Boolean,
    val balanceEnabled: Boolean,
    val balanceHeld: String?,
    val blocked: Boolean,
    val supportUnread: Int,
)

data class ExtraOption(val id: String, val kind: String, val title: String, val description: String, val price: Double, val currency: String, val subscriptionId: String? = null, val exactPrice: Boolean = false) {
    private fun label(amount: Double) = String.format(Locale.forLanguageTag("ru"), "%.2f %s", amount, StealthnetMapper.symbol(currency))
    val basePriceLabel: String get() = label(price)
    fun priceFor(subscription: Subscription, now: Long = System.currentTimeMillis()): Double {
        if (kind != "devices" || exactPrice) return price
        val end = subscription.endDate?.let { raw -> runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull() ?: parseIsoEpochSeconds(raw)?.times(1000) } ?: return price
        return kotlin.math.floor(price * kotlin.math.max(1.0, (end - now) / 86_400_000.0) / 30.0)
    }
    fun priceLabelFor(subscription: Subscription): String = label(priceFor(subscription))
}
data class ExtraOptionCatalog(val enabled: Boolean, val items: List<ExtraOption>)

private const val BYTES_IN_GB = 1024.0 * 1024 * 1024

fun parseIsoEpochSeconds(iso: String?): Long? {
    if (iso.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(iso).toEpochSecond() }.getOrNull()
        ?: runCatching { Instant.parse(iso).epochSecond }.getOrNull()
        ?: runCatching { LocalDateTime.parse(iso).toEpochSecond(ZoneOffset.UTC) }.getOrNull()
}

/** Ответы Cabinet API бота Bedolaga. */
object BedolagaMapper {
    fun subscriptions(body: Any?): List<Subscription> = body.asObj()["subscriptions"].asList().map { it.asObj() }.map { o ->
        Subscription(
            id = o.long("id").toString(),
            status = o.str("status"),
            tariffId = (o["tariff_id"] as? Number)?.toLong()?.toString(),
            tariffName = o.strOrNull("tariff_name"),
            trafficLimitGb = o.dbl("traffic_limit_gb"),
            trafficUsedGb = o.dbl("traffic_used_gb"),
            deviceLimit = o.int("device_limit"),
            endDate = o.strOrNull("end_date"),
            subscriptionUrl = o.strOrNull("subscription_url"),
            isTrial = o.bool("is_trial"),
        )
    }

    fun purchaseOptions(body: Any?): PurchaseOptions {
        val o = body.asObj()
        val tariffs = o["tariffs"].asList().map { it.asObj() }.filter { it.bool("is_available", true) }.map { t ->
            Tariff(
                id = t.long("id").toString(),
                name = t.str("name"),
                description = t.strOrNull("description"),
                trafficLabel = t.str("traffic_limit_label"),
                deviceLimit = t.int("device_limit"),
                periods = t["periods"].asList().map { it.asObj() }.map { TariffPeriod(it.int("days"), it.str("label"), it.str("price_label")) },
            )
        }
        return PurchaseOptions(o.str("sales_mode") == "tariffs", tariffs)
    }

    fun balance(body: Any?) = Balance(String.format(Locale.forLanguageTag("ru"), "%.2f ₽", body.asObj().long("balance_kopeks") / 100.0), "₽")

    fun paymentMethods(body: Any?): List<PaymentMethod> = body.asList().map { it.asObj() }.filter { it.bool("is_available", true) }
        .map { PaymentMethod(it.str("id"), it.str("name"), it.long("min_amount_kopeks"), it.long("max_amount_kopeks")) }

    fun trial(body: Any?): TrialInfo = body.asObj().let { TrialInfo(it.bool("is_available"), it.int("duration_days"), it.bool("requires_payment")) }
}

/** Ответы клиентского API панели STEALTHNET. */
object StealthnetMapper {
    private val SYMBOLS = mapOf("rub" to "₽", "usd" to "$", "eur" to "€", "uah" to "₴", "kzt" to "₸")

    fun symbol(currency: String): String = SYMBOLS[currency.lowercase()] ?: currency.uppercase()

    private fun money(amount: Double, currency: String) = String.format(Locale.forLanguageTag("ru"), "%.2f %s", amount, symbol(currency))

    /** Данные пользователя Remnawave приходят либо напрямую, либо внутри поля response. */
    private fun remnaUser(payload: Any?): Map<String, Any?> = payload.asObj().let { p -> if (p["response"] is Map<*, *>) p["response"].asObj() else p }

    fun subscriptions(body: Any?): List<Subscription> = body.asObj()["items"].asList().map { it.asObj() }.map { item ->
        val user = remnaUser(item["subscription"])
        val used = user["userTraffic"].asObj().let { t -> if (t.containsKey("usedTrafficBytes")) t.dbl("usedTrafficBytes") else user.dbl("usedTrafficBytes") }
        Subscription(
            id = item.str("id"),
            status = if (item.bool("isBanned")) "banned" else user.str("status", "none"),
            tariffId = item.strOrNull("tariffId"),
            tariffName = item.strOrNull("customName")?.takeIf { it.isNotBlank() } ?: item.strOrNull("tariffDisplayName"),
            trafficLimitGb = user.dbl("trafficLimitBytes") / BYTES_IN_GB,
            trafficUsedGb = used / BYTES_IN_GB,
            deviceLimit = user.int("hwidDeviceLimit"),
            endDate = user.strOrNull("expireAt"),
            subscriptionUrl = user.strOrNull("subscriptionUrl"),
            isTrial = item.strOrNull("trialId") != null,
            isSecondary = item.str("type") == "secondary",
        )
    }

    fun tariffs(body: Any?): PurchaseOptions {
        val tariffs = body.asObj()["items"].asList().flatMap { it.asObj()["tariffs"].asList() }.map { it.asObj() }.map { t ->
            val currency = t.str("currency", "rub")
            val options = t["priceOptions"].asList().map { it.asObj() }
            val periods = if (options.isEmpty()) {
                listOf(TariffPeriod(t.int("durationDays"), "${t.int("durationDays")} дн.", money(t.dbl("price"), currency)))
            } else {
                options.map { TariffPeriod(it.int("durationDays"), "${it.int("durationDays")} дн.", money(it.dbl("price"), currency), it.str("id")) }
            }
            val bytes = t["trafficLimitBytes"] as? Number
            Tariff(
                id = t.str("id"),
                name = t.str("name"),
                description = t.strOrNull("description"),
                trafficLabel = if (bytes == null || bytes.toLong() <= 0) "Без лимита трафика" else "%.0f ГБ".format(bytes.toDouble() / BYTES_IN_GB),
                deviceLimit = (t["deviceLimit"] as? Number)?.toInt() ?: t.int("includedDevices", 1),
                periods = periods,
            )
        }
        return PurchaseOptions(true, tariffs)
    }

    // STEALTHNET retains this field name for both numeric Remna IDs and legacy UUIDs.
    private fun remnaClientId(value: Any?): String? {
        val id = when (value) {
            is String -> value.trim()
            is Byte, is Short, is Int, is Long -> value.toString()
            else -> return null
        }
        return id.takeIf { Regex("[1-9][0-9]{0,18}|[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}").matches(it) }
    }

    fun profile(me: Any?): AccountProfile? {
        val o = me.asObj()
        if (o.str("id").isBlank()) return null
        return AccountProfile(o.str("id"), o.strOrNull("email"), o.strOrNull("telegramUsername"), telegramLinked(me), o.str("preferredLang", "ru"), o.str("preferredCurrency", "rub"), o.strOrNull("createdAt"), o["hasPassword"] as? Boolean, o["totpEnabled"] as? Boolean, o["autoRenewEnabled"] as? Boolean, remnaClientId(o["remnawaveUuid"]))
    }

    fun extraOptions(body: Any?): ExtraOptionCatalog {
        val o = body.asObj()
        val enabled = o.bool("sellOptionsEnabled")
        val items = if (!enabled) emptyList() else o["sellOptions"].asList().map { it.asObj() }.filter { it.str("kind") in setOf("devices", "traffic", "servers") && it.str("id").isNotBlank() && it["price"] is Number && it.dbl("price") >= 0 }.map { item ->
            val kind = item.str("kind")
            val detail = when (kind) {
                "devices" -> "+${item.int("deviceCount")} устройств. Опция действует до окончания выбранной подписки."
                "traffic" -> "+${item.dbl("trafficGb").toLong()} ГБ трафика для выбранной подписки."
                else -> if (item.dbl("trafficGb") > 0) "Дополнительные серверы и ${item.dbl("trafficGb").toLong()} ГБ трафика." else "Доступ к дополнительным серверам для выбранной подписки."
            }
            ExtraOption(item.str("id"), kind, item.str("name").ifBlank { when (kind) { "devices" -> "Дополнительные устройства"; "traffic" -> "Дополнительный трафик"; else -> "Дополнительные серверы" } }, detail, item.dbl("price"), item.str("currency", "rub"))
        }
        return ExtraOptionCatalog(enabled, items)
    }

    fun telegramLinked(me: Any?): Boolean? {
        val profile = me.asObj()
        if (!profile.containsKey("telegramId")) return null
        return profile["telegramId"]?.toString()?.let { it.isNotBlank() && it != "0" } == true
    }

    fun balance(me: Any?): Balance {
        val o = me.asObj()
        val currency = o.str("preferredCurrency", "rub")
        return Balance(money(o.dbl("balance"), currency), symbol(currency))
    }

    /** ЮKassa принимает только рубли, поэтому при другой валюте аккаунта её не показываем. */
    fun paymentMethods(config: Any?, currency: String): List<PaymentMethod> {
        val o = config.asObj()
        val platega = o["plategaMethods"].asList().map { it.asObj() }.map { PaymentMethod("platega:${it.long("id")}", it.str("label")) }
        val yookassa = if (o.bool("yookassaEnabled") && currency.equals("rub", true)) listOf(PaymentMethod("yookassa", "Банковская карта или СБП")) else emptyList()
        return platega + yookassa
    }

    /** Новый механизм пробных тарифов важнее старого пробного периода из общих настроек. */
    fun trial(available: Any?, config: Any?, me: Any?): TrialInfo {
        val first = available.asObj()["items"].asList().firstOrNull()?.asObj()
        if (first != null) return TrialInfo(true, first.int("durationDays"), first.dbl("price") > 0, first.str("id"))
        // Пробные периоды настроены, но клиент уже использовал все. Старый способ тут тоже закрыт.
        if (available.asObj().bool("hasAnyEnabled")) return TrialInfo(false, 0, false)
        val c = config.asObj()
        return TrialInfo(c.bool("trialEnabled") && !me.asObj().bool("trialUsed"), c.int("trialDays"), false)
    }
}

data class SupportTicket(val id: String, val title: String, val status: String, val updatedAt: String?) {
    val isClosed: Boolean get() = status.equals("closed", true)
}
data class SupportMessage(val id: String, val text: String, val fromSupport: Boolean, val createdAt: String?, val hasAttachment: Boolean)
data class SupportTicketDetail(val ticket: SupportTicket, val messages: List<SupportMessage>, val canReply: Boolean)

object SupportMapper {
    fun bedolagaList(body: Any?): List<SupportTicket> = body.asObj()["items"].asList().map { bedolagaTicket(it.asObj()) }

    private fun bedolagaTicket(o: Map<String, Any?>) = SupportTicket(o.long("id").toString(), o.str("title"), o.str("status"), o.strOrNull("updated_at"))

    fun bedolagaMessage(o: Map<String, Any?>) = SupportMessage(
        o.long("id").toString(), o.str("message_text"), o.bool("is_from_admin"), o.strOrNull("created_at"), o.bool("has_media"),
    )

    fun bedolagaDetail(body: Any?): SupportTicketDetail {
        val o = body.asObj()
        val ticket = bedolagaTicket(o)
        return SupportTicketDetail(ticket, o["messages"].asList().map { bedolagaMessage(it.asObj()) }, !ticket.isClosed && !o.bool("is_reply_blocked"))
    }

    fun stealthnetList(body: Any?): List<SupportTicket> = body.asObj()["items"].asList().map { stealthnetTicket(it.asObj()) }

    private fun stealthnetTicket(o: Map<String, Any?>) = SupportTicket(o.str("id"), o.str("subject"), o.str("status"), o.strOrNull("updatedAt"))

    /** В STEALTHNET ответ клиента снова открывает закрытое обращение, поэтому писать можно всегда. */
    fun stealthnetDetail(body: Any?): SupportTicketDetail {
        val o = body.asObj()
        val messages = o["messages"].asList().map { it.asObj() }.map { m ->
            SupportMessage(m.str("id"), m.str("content"), m.str("authorType") == "support", m.strOrNull("createdAt"), m["attachments"].asList().isNotEmpty())
        }
        return SupportTicketDetail(stealthnetTicket(o), messages, true)
    }
}
