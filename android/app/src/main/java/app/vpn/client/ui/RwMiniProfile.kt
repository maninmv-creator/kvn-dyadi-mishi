package app.vpn.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.client.data.ApiException
import app.vpn.client.data.RwBackend
import app.vpn.client.data.SocialLoginMethod
import app.vpn.client.data.SocialProvider
import app.vpn.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val defaultProfileOrder = listOf("person", "balance", "friends", "help", "links", "account", "documents")

@Composable
internal fun RwMiniProfile(
    state: UiState,
    api: RwBackend,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onPlans: () -> Unit,
    onBalance: () -> Unit,
    onFriends: () -> Unit,
    onSupport: () -> Unit,
    onLink: (String) -> Unit,
    onPassword: () -> Unit,
    onTelegram: () -> Unit,
    onLogout: () -> Unit,
    onConfirmAccount: (() -> Unit)?,
) {
    val imported = state.subscription?.id == "imported"
    val profile = state.profile
    val details = profile?.rwDetails
    val colors = MaterialTheme.colorScheme
    var page by remember(profile?.id) { mutableStateOf<String?>(null) }
    val goBack = { if (page == null) onBack() else page = null }
    BackHandler(onBack = goBack)
    val site by produceState<Map<String, Any?>>(emptyMap(), api) { value = profileQuietly { api.miniProfileSite() }.orEmpty() }
    var linkedProvider by remember(profile?.id) { mutableStateOf<SocialProvider?>(null) }
    var socialCode by remember(profile?.id) { mutableStateOf<String?>(null) }
    var socialBrowserUrl by remember(profile?.id) { mutableStateOf<String?>(null) }
    var socialError by remember(profile?.id) { mutableStateOf<String?>(null) }
    var socialRefresh by remember(profile?.id) { mutableStateOf(0) }
    val socialMethods by produceState(emptyList<SocialLoginMethod>(), profile?.id, socialRefresh, api) {
        value = if (profile == null || imported) emptyList() else profileQuietly { api.socialMethods() }.orEmpty()
    }
    LaunchedEffect(linkedProvider, profile?.id) {
        val provider = linkedProvider ?: return@LaunchedEffect
        try {
            api.authorizeSocial(provider, link = true, showCode = { socialCode = it }, openLink = { socialBrowserUrl = it })
            socialRefresh++
            onRefresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            socialError = (e as? ApiException)?.message ?: "Не удалось привязать аккаунт."
        }
        linkedProvider = null
    }
    linkedProvider?.let { provider ->
        AlertDialog(
            onDismissRequest = { linkedProvider = null },
            title = { Text("Привязать ${provider.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    socialCode?.let { Text(it, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                    Text(if (socialCode == null) "Готовим привязку…" else
                        "Введите этот код в браузере. Для привязки используйте тот же аккаунт кабинета.")
                }
            },
            confirmButton = {
                socialBrowserUrl?.let { url -> TextButton(onClick = { onLink(url) }) { Text("Открыть браузер") } }
            },
            dismissButton = { TextButton(onClick = { linkedProvider = null }) { Text("Отмена") } },
        )
    }
    val photo by produceState<ImageBitmap?>(null, profile?.id, details?.photoVersion) {
        value = null
        val version = details?.photoVersion ?: return@produceState
        val bytes = profileQuietly { api.miniProfilePhoto(version) } ?: return@produceState
        value = withContext(Dispatchers.Default) { decodeProfilePhoto(bytes) }
    }

    val blocks = site["miniapp"].asObj()["profile"].asList().map { it.asObj() }
    val profileOrder = blocks.map { it.str("kind") }.filter(defaultProfileOrder::contains).distinct().ifEmpty { defaultProfileOrder }
    fun block(kind: String) = blocks.firstOrNull { it.str("kind") == kind }.orEmpty()
    val quick = block("person")["on"] != false && block("person")["buttons"] != false
    val friends = block("friends")["on"] != false
    val friendsCard = block("friends").str("place") == "card"
    val supportTickets = site["support_tickets"] != false
    val supportUrl = site.strOrNull("support_url")?.takeIf { it.startsWith("https://") || it.startsWith("tg://") }
    val supportAction: (() -> Unit)? = if (supportTickets) onSupport else supportUrl?.let { { onLink(it) } }
    val langs = site["languages"].asObj()["list"].asList().filterIsInstance<String>()
    val documents = site["documents"].asList().map { it.asObj() }
    val canUseSite = site["client_access"].asObj()["site_login"] != false

    val selectedPage = page
    val scroll = rememberScrollState()
    LaunchedEffect(selectedPage) { scroll.scrollTo(0) }
    CompositionLocalProvider(LocalContentColor provides colors.onBackground) {
        Column(Modifier.fillMaxSize().background(colors.background), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.widthIn(max = 680.dp).fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (selectedPage != null) {
                    PageHeading(selectedPage)
                    BrandTextButton(onClick = goBack) { Text("← Профиль") }
                    when (selectedPage) {
                        "История оплат" -> ProfilePayments(api, onPlans, onLink)
                        "Почта" -> ProfileEmail(api, onRefresh)
                        "Вход по коду" -> ProfileTotp(api, profile?.totpEnabled == true, onRefresh)
                        "Язык" -> ProfileLanguage(api, langs, profile?.language, onRefresh, goBack)
                    }
                    return@Column
                }
                if (imported || profile == null) {
                    PageHeading("Профиль")
                    if (state.profileLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (imported) "Войдите по почте или через Telegram, чтобы открыть данные аккаунта." else
                        if (state.profileLoading) "Загружаем профиль…" else "Не удалось получить профиль.")
                    if (imported) onConfirmAccount?.let { GradientButton("Подтвердить вход", it) }
                    else BrandTextButton(onClick = onRefresh, enabled = !state.profileLoading) { Text("Обновить данные") }
                } else {
                    if (block("person")["on"] == false) PageHeading("Профиль")
                    for (kind in profileOrder) when (kind) {
                        "person" -> if (block(kind)["on"] != false) {
                            ProfileHero(profile, photo, onBack)
                            if (quick) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                if (details?.balanceEnabled != false) ProfileQuick("Пополнить", TabIcons.Cabinet, Modifier.weight(1f), onBalance)
                                if (friends && !friendsCard) ProfileQuick("Друзья", TabIcons.Account, Modifier.weight(1f), onFriends)
                                if (supportAction != null) ProfileQuick("Поддержка", TabIcons.Support, Modifier.weight(1f), supportAction, (details?.supportUnread ?: 0) > 0)
                                ProfileQuick("Оплаты", TabIcons.News, Modifier.weight(1f), { page = "История оплат" })
                            }
                        }
                        "balance" -> {
                            val sub = state.subscription
                            val balanceEnabled = details?.balanceEnabled != false
                            val balance = state.balance
                            val showSub = block(kind)["on"] != false
                            val showCash = balance != null && (showSub || details?.balanceHeld != null)
                            if (showSub || showCash) ProfileList {
                                if (showSub) {
                                    val remaining = daysLeft(sub?.endDate)
                                    val status = when {
                                        sub == null -> "Нет подписки"
                                        details?.blocked == true -> "Заблокирована"
                                        !sub.isUsable -> "Неактивна"
                                        remaining == null -> "Активна"
                                        remaining == 0L -> "До конца дня"
                                        else -> "Осталось $remaining дн."
                                    }
                                    ProfileRow(if (sub?.isTrial == true) "Пробный период" else "Подписка", TabIcons.Bolt, status, onClick = onPlans.takeUnless { details?.blocked == true })
                                }
                                if (showCash && balance != null) ProfileRow(
                                    if (balanceEnabled) "Баланс" else "Остаток на балансе", TabIcons.Cabinet, balance.label,
                                    subtitle = details?.balanceHeld?.let { "Удержано: $it" },
                                    onClick = onBalance.takeIf { balanceEnabled },
                                )
                            }
                        }
                        "friends" -> if (friends && (friendsCard || !quick)) ProfileList {
                            ProfileRow("Друзья", TabIcons.Account, subtitle = "Пригласить по ссылке или QR-коду", onClick = onFriends)
                        }
                        "help" -> if (!quick || (supportTickets && supportUrl != null)) ProfileList {
                            if (!quick && supportAction != null) ProfileRow("Поддержка", TabIcons.Support, onClick = supportAction)
                            if (supportTickets && supportUrl != null) ProfileRow("Чат поддержки", TabIcons.Support, onClick = { onLink(supportUrl) })
                            if (!quick) ProfileRow("История оплат", TabIcons.News, onClick = { page = "История оплат" })
                        }
                        "account" -> {
                            ProfileSectionTitle("Аккаунт")
                            ProfileList {
                                val canEditEmail = details?.emailEditable == true || (details == null && profile.email == null)
                                ProfileRow(
                                    "Почта", TabIcons.Mail,
                                    if (details?.emailUnconfirmed == true) "подтвердите" else profile.email ?: "не указана",
                                    subtitle = if (canEditEmail) null else "Отправка писем недоступна",
                                    onClick = { page = "Почта" }.takeIf { canEditEmail },
                                )
                                if (canUseSite && site.str("email_auth", "password") == "password") ProfileRow(
                                    "Пароль для сайта", TabIcons.Lock, if (profile.hasPassword == true) "задан" else "не задан",
                                    onClick = onPassword.takeIf { !state.busy && !profile.email.isNullOrBlank() },
                                )
                                if (canUseSite && profile.totpEnabled != null) ProfileRow(
                                    "Вход по коду", TabIcons.Key, if (profile.totpEnabled == true) "включён" else "выключен",
                                    onClick = { page = "Вход по коду" },
                                )
                                if (langs.size > 1) ProfileRow("Язык", TabIcons.Cabinet, profileLanguage(profile.language), onClick = { page = "Язык" })
                                ProfileRow("Telegram", TabIcons.Send, profile.telegramUsername?.let { "@$it" } ?: when (profile.telegramLinked) {
                                    true -> "привязан"; false -> "не привязан"; null -> "—"
                                }, onClick = onTelegram.takeIf { profile.telegramLinked == false && !state.busy })
                                socialMethods.forEach { method ->
                                    val detail = method.account?.ifBlank { "Привязан" }
                                        ?: if (method.canLink) "Привязать" else "Не привязан"
                                    ProfileRow(method.provider.title, TabIcons.Key, detail,
                                        onClick = {
                                            socialError = null
                                            socialCode = null
                                            socialBrowserUrl = null
                                            linkedProvider = method.provider
                                        }.takeIf { method.canLink && method.account == null && !state.busy })
                                }
                                socialError?.let { Text(it, color = colors.error, modifier = Modifier.padding(12.dp)) }
                            }
                        }
                        "documents" -> if (documents.isNotEmpty()) {
                            ProfileSectionTitle("Документы")
                            ProfileList {
                                for (doc in documents) {
                                    val title = doc.str("title")
                                    val url = profileLink(doc.str("url"))
                                    if (title.isNotBlank() && url != null) ProfileRow(title, TabIcons.News, onClick = { onLink(url) })
                                }
                            }
                        }
                    }
                    BrandTextButton(onClick = onRefresh, enabled = !state.profileLoading) { Text("Обновить данные") }
                }
                OutlinedButton(onClick = onLogout, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта", color = colors.error) }
            }
        }
    }
}

@Composable
private fun ProfileHero(profile: AccountProfile, photo: ImageBitmap?, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val height = if (photo == null) 210.dp else 320.dp
    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(24.dp)).background(colors.surfaceVariant)) {
        if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(TabIcons.Account, null, Modifier.align(Alignment.Center).offset(y = (-12).dp).size(92.dp), colors.onSurfaceVariant.copy(alpha = 0.62f))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to colors.background)))
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = onBack, modifier = Modifier.background(colors.surface, CircleShape)) { Text("‹", fontSize = 28.sp) }
            Box(Modifier.background(colors.surface, CircleShape)) { AppearanceToggle() }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
            Text("Профиль", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = colors.onBackground)
            profile.telegramUsername?.let { Text("@$it", color = colors.onSurfaceVariant) }
        }
    }
}

@Composable
private fun ProfileQuick(title: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit, unread: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.heightIn(min = 65.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 2.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box {
            Icon(icon, null, modifier = Modifier.size(22.dp), tint = colors.onSurface)
            if (unread) Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp).size(7.dp).background(colors.primary, CircleShape))
        }
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ProfileSectionTitle(title: String) {
    Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
}

@Composable
private fun ProfileList(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant), content = content)
}

@Composable
private fun ProfileRow(title: String, icon: ImageVector, value: String? = null, subtitle: String? = null, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val action = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(Modifier.fillMaxWidth().then(action).heightIn(min = 54.dp).padding(horizontal = 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        if (value != null) Text(value, fontSize = 13.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 165.dp))
        if (onClick != null) Text("›", fontSize = 20.sp, color = colors.onSurfaceVariant)
    }
    HorizontalDivider(color = colors.outline.copy(alpha = 0.16f), modifier = Modifier.padding(horizontal = 12.dp))
}

private fun profileLanguage(code: String): String = when (code) {
    "ru" -> "Русский"
    "en" -> "English"
    else -> code
}

private fun profileLink(url: String): String? = when {
    url.startsWith("https://") -> url
    url.startsWith("/") && !url.startsWith("//") -> "https://unclemisha.ru$url"
    else -> null
}

private suspend fun <T> profileQuietly(action: suspend () -> T): T? = try {
    action()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    null
}

private class ProfileTask(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? ApiException)?.message ?: "Не удалось загрузить данные. Попробуйте ещё раз."
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun rememberProfileTask(): ProfileTask {
    val scope = rememberCoroutineScope()
    return remember(scope) { ProfileTask(scope) }
}

@Composable
private fun ProfileTaskStatus(task: ProfileTask) {
    if (task.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    task.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun ProfilePayments(api: RwBackend, onPlans: () -> Unit, onLink: (String) -> Unit) {
    val task = rememberProfileTask()
    var items by remember { mutableStateOf<List<Map<String, Any?>>?>(null) }
    var bonuses by remember { mutableStateOf(emptyList<Map<String, Any?>>()) }
    var next by remember { mutableStateOf<String?>(null) }
    fun load(cursor: String?) = task.run {
        val response = api.paymentHistory(cursor)
        val rows = response["items"].asList().map { it.asObj() }
        items = if (cursor == null) rows else (items.orEmpty() + rows).distinctBy { it.str("id") }
        if (cursor == null) bonuses = response["bonuses"].asList().map { it.asObj() }
        next = response.strOrNull("next")
    }
    LaunchedEffect(Unit) { load(null) }
    ProfileTaskStatus(task)
    val payments = items
    if (payments != null && payments.isEmpty() && bonuses.isEmpty()) {
        Text("Оплат пока нет.")
        GradientButton("Выбрать тариф", onPlans)
    }
    if (payments != null && (payments.isNotEmpty() || bonuses.isNotEmpty())) ProfileList {
        val history = (payments.map { false to it } + bonuses.map { true to it }).sortedByDescending {
            it.second.strOrNull("paid_at") ?: it.second.str("created_at")
        }
        for ((bonus, item) in history) {
            val purchase = item["purchase"].asObj()
            val title = if (bonus) when (item.str("kind")) {
                "email_bonus" -> "Бонус за почту"
                "channel_bonus" -> "Бонус за подписку на канал"
                "telegram_bonus" -> "Бонус за Telegram"
                else -> "Начисление на баланс"
            } else purchase.strOrNull("label") ?: purchase.strOrNull("tariff") ?: when (purchase.str("kind")) {
                "topup" -> "Пополнение баланса"
                "renew" -> "Продление подписки"
                else -> item.strOrNull("method") ?: "Оплата"
            }
            val status = if (bonus) "Начислено" else when (item.str("status")) {
                "paid", "succeeded" -> "Оплачено"
                "pending", "created" -> "Ожидает оплаты"
                "canceled" -> "Отменено"
                "failed" -> "Ошибка оплаты"
                "refunded" -> "Возвращено"
                else -> ""
            }
            val date = (item.strOrNull("paid_at") ?: item.str("created_at")).substringBefore('T')
            val payUrl = profileLink(item.str("pay_url"))
            ProfileRow(title, TabIcons.News, RwMapper.money(item["amount"]),
                subtitle = listOf(date, status).filter(String::isNotBlank).joinToString(" · "),
                onClick = payUrl?.let { url -> { onLink(url) } })
        }
    }
    if (task.error != null || next != null) GradientButton(
        if (task.error != null) "Повторить" else "Показать ещё", { load(next) }, enabled = !task.busy,
    )
}

@Composable
private fun ProfileField(value: String, onChange: (String) -> Unit, label: String, kind: KeyboardType, enabled: Boolean) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = kind),
        visualTransformation = if (kind == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
private fun ProfileEmail(api: RwBackend, onRefresh: () -> Unit) {
    val task = rememberProfileTask()
    var settings by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var address by remember { mutableStateOf("") }
    var proof by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var proofRequested by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        task.run {
            settings = api.emailSettings()
            sent = settings?.get("pending").asObj().strOrNull("email")
        }
    }
    ProfileTaskStatus(task)
    notice?.let { Text(it) }
    val info = settings
    if (info == null) {
        if (task.error != null) GradientButton("Повторить", { task.run { settings = api.emailSettings() } })
        return
    }
    val current = info.strOrNull("email")
    Text("Текущая почта", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(current ?: "Почта не указана", fontWeight = FontWeight.SemiBold)
    val pending = sent
    if (pending != null) {
        Text("Введите код из письма на $pending.")
        ProfileField(code, { code = sixAsciiDigits(it) }, "Код из письма", KeyboardType.Number, !task.busy)
        GradientButton("Подтвердить", { task.run {
            api.confirmProfileEmail(pending, code)
            sent = null
            code = ""
            notice = "Почта подтверждена."
            onRefresh()
            settings = api.emailSettings()
        } }, enabled = !task.busy && code.length == 6)
        BrandTextButton(onClick = { sent = null; code = "" }, enabled = !task.busy) { Text("Указать другой адрес") }
        return
    }
    val withoutCode = info.bool("without_code")
    if (!info.bool("available") && !withoutCode) {
        Text("Сейчас отправка писем для смены почты недоступна.")
        return
    }
    if (info.bool("unconfirmed") && current != null) {
        BrandTextButton(onClick = { task.run { sent = api.changeEmail(current, "", emptyMap()) } }, enabled = !task.busy) {
            Text("Прислать код подтверждения текущей почты")
        }
    }
    val method = info.str("proof")
    val oldEmail = method.isBlank() && info.bool("confirm_current")
    ProfileField(address, { address = it.take(254) }, "Новая почта", KeyboardType.Email, !task.busy)
    if (oldEmail) BrandTextButton(onClick = { task.run { api.requestEmailProof(); proofRequested = true } }, enabled = !task.busy) {
        Text(if (proofRequested) "Отправить код ещё раз на текущую почту" else "Прислать код на текущую почту")
    }
    if (method.isNotBlank() || oldEmail) {
        val password = method == "password"
        val label = when {
            password -> "Пароль для сайта"
            oldEmail -> "Код с текущей почты"
            else -> "Код из приложения-аутентификатора"
        }
        ProfileField(proof, { proof = if (password) it else sixAsciiDigits(it) }, label, if (password) KeyboardType.Password else KeyboardType.Number, !task.busy)
    }
    val proofValid = when {
        method == "password" -> proof.isNotEmpty()
        method == "totp" || oldEmail -> proof.length == 6
        else -> method.isEmpty()
    }
    GradientButton(if (withoutCode) "Сохранить почту" else "Прислать код на новую почту", { task.run {
        sent = api.changeEmail(address, proof, info)
        proof = ""
        proofRequested = false
        if (sent == null) {
            notice = "Почта сохранена."
            onRefresh()
            settings = api.emailSettings()
        }
    } }, enabled = !task.busy && '@' in address.trim() && proofValid)
}

private fun sixAsciiDigits(value: String) = value.filter { it in '0'..'9' }.take(6)

@Composable
private fun ProfileTotp(api: RwBackend, initialEnabled: Boolean, onRefresh: () -> Unit) {
    val task = rememberProfileTask()
    var enabled by remember { mutableStateOf(initialEnabled) }
    var setup by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var turningOff by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    val current = setup
    Text(if (enabled) "Вход по коду включён" else "Вход по коду выключен", fontWeight = FontWeight.SemiBold)
    Text("При входе RW может запросить шестизначный код из приложения-аутентификатора.")
    ProfileTaskStatus(task)
    when {
        current != null -> {
            val secret = current.str("secret")
            val uri = current.str("uri")
            Text("Отсканируйте QR-код в приложении-аутентификаторе или введите ключ вручную.")
            if (uri.startsWith("otpauth://totp/")) SubscriptionQr(uri)
            SelectionContainer { Text(secret.chunked(4).joinToString(" ")) }
            ProfileField(code, { code = sixAsciiDigits(it) }, "Код из приложения", KeyboardType.Number, !task.busy)
            GradientButton("Включить вход по коду", { task.run {
                api.enableProfileTotp(secret, code)
                setup = null
                code = ""
                enabled = true
                onRefresh()
            } }, enabled = !task.busy && code.length == 6 && secret.isNotBlank())
        }
        turningOff -> {
            ProfileField(code, { code = sixAsciiDigits(it) }, "Код из приложения", KeyboardType.Number, !task.busy)
            GradientButton("Выключить вход по коду", { task.run {
                api.disableProfileTotp(code)
                turningOff = false
                code = ""
                enabled = false
                onRefresh()
            } }, enabled = !task.busy && code.length == 6)
        }
        enabled -> OutlinedButton(onClick = { turningOff = true }, enabled = !task.busy) { Text("Выключить") }
        else -> GradientButton("Включить", { task.run { setup = api.setupProfileTotp() } }, enabled = !task.busy)
    }
    if (current != null || turningOff) BrandTextButton(onClick = { setup = null; turningOff = false; code = "" }, enabled = !task.busy) { Text("Отмена") }
}

@Composable
private fun ProfileLanguage(api: RwBackend, languages: List<String>, current: String?, onRefresh: () -> Unit, onBack: () -> Unit) {
    val task = rememberProfileTask()
    Text("Язык аккаунта RW")
    ProfileTaskStatus(task)
    for (language in languages) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = language == current, onClick = {
                task.run { api.setProfileLocale(language); onRefresh(); onBack() }
            }, enabled = !task.busy && language != current)
            Text(profileLanguage(language))
        }
    }
}
