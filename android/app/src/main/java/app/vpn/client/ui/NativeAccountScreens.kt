package app.vpn.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.ExtraOption
import app.vpn.core.AccountProfile
import app.vpn.core.Subscription
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign

@Composable
fun RwActionDialogs(state: UiState, onConfirm: () -> Unit, onCancel: () -> Unit, onEmailConfirm: (String) -> Unit) {
    state.confirmationText?.let { text ->
        AlertDialog(onDismissRequest = { if (!state.busy) onCancel() }, title = { Text("Подтвердите действие") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = onConfirm, enabled = !state.busy) { Text(if (state.busy) "Подтверждаем…" else "Подтвердить") } },
            dismissButton = { TextButton(onClick = onCancel, enabled = !state.busy) { Text("Отмена") } })
    }
    if (state.emailCodeRequired) {
        var code by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { if (!state.busy) onCancel() }, title = { Text("Подтвердите почту") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Введите шестизначный код из письма RW.")
                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) }, label = { Text("Код из письма") }, singleLine = true)
            } },
            confirmButton = { TextButton(onClick = { onEmailConfirm(code) }, enabled = !state.busy && code.length == 6) { Text("Подтвердить почту") } },
            dismissButton = { TextButton(onClick = onCancel, enabled = !state.busy) { Text("Позже") } })
    }
}

@Composable
fun LoginDetailsReminder(profile: AccountProfile, onOpenProfile: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text("Настройте вход по почте") },
        text = {
            Text(if (profile.email.isNullOrBlank()) {
                "Добавьте электронную почту и подтвердите адрес по инструкции из письма. Затем задайте пароль, если его ещё нет. Так вы сможете войти с другого устройства."
            } else {
                "Задайте пароль для входа с вашей электронной почтой."
            })
        },
        confirmButton = { TextButton(onClick = onOpenProfile) { Text("Открыть профиль") } },
        dismissButton = { TextButton(onClick = onLater) { Text("Позже") } },
    )
}

@Composable
private fun NativeAccountPage(title: String, loading: Boolean, onBack: () -> Unit, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text("← Назад") }
                AppearanceToggle()
            }
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
            TextButton(onClick = onRefresh, enabled = !loading) { Text("Обновить данные") }
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            content()
        }
    }
}

@Composable
private fun AccountCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
fun NativeProfileScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onLinkTelegram: () -> Unit,
    onLinkEmail: (String) -> Unit,
    onPassword: (String, String) -> Unit,
    onOpenBalance: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
    onConfirmAccount: (() -> Unit)? = null,
) {
    LaunchedEffect(Unit) { onRefresh() }
    var editEmail by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var editPassword by remember { mutableStateOf(false) }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var repeatedPassword by remember { mutableStateOf("") }
    var askLogout by remember { mutableStateOf(false) }
    val profile = state.profile
    if (editEmail) AlertDialog(
        onDismissRequest = { editEmail = false; email = "" },
        title = { Text("Привязать электронную почту") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Укажите адрес электронной почты. Если потребуется подтверждение, следуйте инструкции из письма. Код подтверждения можно ввести в приложении.")
            OutlinedTextField(value = email, onValueChange = { email = it.take(254) }, label = { Text("Email") }, singleLine = true)
        } },
        confirmButton = { TextButton(onClick = { val value = email.trim(); editEmail = false; email = ""; onLinkEmail(value) }, enabled = !state.busy && Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(email.trim())) { Text("Отправить письмо") } },
        dismissButton = { TextButton(onClick = { editEmail = false; email = "" }) { Text("Отмена") } },
    )
    if (editPassword) AlertDialog(
        onDismissRequest = { editPassword = false; currentPassword = ""; newPassword = ""; repeatedPassword = "" },
        title = { Text(if (profile?.hasPassword == true) "Изменить пароль" else "Установить пароль") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (profile?.hasPassword == true) OutlinedTextField(value = currentPassword, onValueChange = { currentPassword = it.take(128) }, label = { Text("Текущий пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            OutlinedTextField(value = newPassword, onValueChange = { newPassword = it.take(128) }, label = { Text("Новый пароль, от 8 символов") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            OutlinedTextField(value = repeatedPassword, onValueChange = { repeatedPassword = it.take(128) }, label = { Text("Повторите новый пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        } },
        confirmButton = { TextButton(onClick = {
            val old = currentPassword; val fresh = newPassword
            editPassword = false; currentPassword = ""; newPassword = ""; repeatedPassword = ""
            onPassword(old, fresh)
        }, enabled = !state.busy && newPassword.length >= 8 && newPassword == repeatedPassword && (profile?.hasPassword != true || currentPassword.isNotEmpty())) { Text("Сохранить пароль") } },
        dismissButton = { TextButton(onClick = { editPassword = false; currentPassword = ""; newPassword = ""; repeatedPassword = "" }) { Text("Отмена") } },
    )
    if (askLogout) AlertDialog(onDismissRequest = { askLogout = false }, title = { Text("Выйти из аккаунта?") }, text = { Text("VPN отключится, а сохранённые данные аккаунта будут удалены с этого устройства.") }, confirmButton = { TextButton(onClick = { askLogout = false; onLogout() }) { Text("Выйти") } }, dismissButton = { TextButton(onClick = { askLogout = false }) { Text("Отмена") } })
    NativeAccountPage("Профиль", state.profileLoading, onBack, onRefresh) {
        if (state.subscription?.id == "imported") {
            AccountCard("Подключение по ключу") {
                Text("VPN доступен по ключу. Войдите по почте и паролю или через Telegram, чтобы открыть данные аккаунта.")
                onConfirmAccount?.let { confirm ->
                    OutlinedButton(onClick = confirm) { Text("Подтвердить вход") }
                }
            }
        } else if (profile == null) {
            Text(if (state.profileLoading) "Загружаем профиль…" else "Не удалось получить профиль. Проверьте интернет и нажмите «Обновить данные».", color = MaterialTheme.colorScheme.onSurface)
        } else {
            AccountCard("Электронная почта") {
                Text(profile.email ?: "Не привязана", fontSize = 17.sp)
                if (profile.email.isNullOrBlank()) {
                    OutlinedButton(onClick = { editEmail = true }, enabled = !state.busy) { Text("Привязать email") }
                    TextButton(onClick = onRefresh, enabled = !state.profileLoading) { Text("Я подтвердил почту") }
                }
            }
            AccountCard("Telegram") {
                Text(when (profile.telegramLinked) { true -> profile.telegramUsername?.takeIf { it.isNotBlank() }?.let { "@" + it.removePrefix("@") } ?: "Аккаунт привязан"; false -> "Аккаунт не привязан"; null -> "Статус привязки неизвестен" }, fontSize = 17.sp)
                if (profile.telegramLinked == false) {
                    Text("Привяжите Telegram для входа через бота и сообщений сервиса. После подтверждения в боте вернитесь и обновите данные.", fontSize = 15.sp, lineHeight = 22.sp)
                    OutlinedButton(onClick = onLinkTelegram, enabled = !state.busy) { Text("Привязать Telegram") }
                }
            }
            AccountCard("Аккаунт") {
                Text("ID Remnawave: ${profile.remnawaveUuid ?: "ещё не назначен"}", fontSize = 14.sp)
                Text("Язык: ${if (profile.language == "ru") "Русский" else profile.language.uppercase()}")
                Text("Валюта: ${if (profile.currency.equals("rub", true)) "Российский рубль" else profile.currency.uppercase()}")
                profile.createdAt?.let { Text("Дата регистрации: " + it.substringBefore('T')) }
                profile.totpEnabled?.let { Text("Двухфакторная защита: " + if (it) "включена" else "выключена") }
                profile.autoRenewEnabled?.let { Text("Автопродление: " + if (it) "включено" else "выключено") }
            }
            AccountCard("Пароль для входа") {
                Text(if (profile.hasPassword == true) "Пароль установлен" else "Пароль ещё не установлен")
                if (!profile.email.isNullOrBlank()) OutlinedButton(onClick = { editPassword = true }, enabled = !state.busy && profile.hasPassword != null) { Text(if (profile.hasPassword == true) "Изменить пароль" else "Установить пароль") }
                else Text("Сначала привяжите электронную почту.", fontSize = 14.sp)
            }
        }
        if (state.subscription?.id != "imported") state.balance?.let { balance -> GradientButton(balance.label, onOpenBalance, label = "Баланс") }
        OutlinedButton(onClick = { askLogout = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
    }
}

@Composable
fun NativeOptionsScreen(state: UiState, onRefresh: () -> Unit, onSelect: (String) -> Unit, onBuy: (ExtraOption, Subscription) -> Unit, onBalance: () -> Unit, onBack: () -> Unit) {
    LaunchedEffect(Unit) { onRefresh() }
    var pending by remember { mutableStateOf<Pair<ExtraOption, Subscription>?>(null) }
    val subscriptions = state.subscriptions.filter { it.isUsable }
    val selected = state.subscription?.takeIf { it.isUsable } ?: subscriptions.firstOrNull()
    pending?.let { (option, sub) ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Подтвердите покупку опции") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(option.title)
                Text("Подписка: ${sub.displayName}")
                Text("Расчётная стоимость: ${option.priceLabelFor(sub)}")
                Text("Оплата с баланса. Сервер учитывает актуальный срок подписки и персональную скидку. Для дополнительных устройств стоимость рассчитывается пропорционально оставшимся дням.", fontSize = 14.sp)
            } },
            confirmButton = { TextButton(onClick = { pending = null; onBuy(option, sub) }, enabled = !state.busy) { Text("Оплатить с баланса") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Отмена") } },
        )
    }
    NativeAccountPage("Опции", state.cabinetLoading || state.refreshing, onBack, onRefresh) {
        AccountCard("Выберите подписку") {
            if (subscriptions.isEmpty()) Text(if (!state.subscriptionsLoaded || state.refreshing) "Загружаем подписки…" else "Для покупки опций нужна действующая подписка.")
            subscriptions.forEach { sub ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selected?.id == sub.id, onClick = { onSelect(sub.id) }, enabled = !state.busy)
                    Text(sub.displayName, fontSize = 16.sp)
                }
            }
        }
        val catalog = state.extraOptions
        val items = catalog?.items.orEmpty().filter { it.subscriptionId == null || it.subscriptionId == selected?.id }
        when {
            catalog == null -> Text(if (state.cabinetLoading) "Загружаем доступные опции…" else "Не удалось получить список опций. Нажмите «Обновить данные».", color = MaterialTheme.colorScheme.onSurface)
            !catalog.enabled || items.isEmpty() -> Text("Сейчас нет доступных дополнительных опций.", color = MaterialTheme.colorScheme.onSurface)
            else -> items.forEach { option ->
                AccountCard(option.title) {
                    if (option.description.isNotBlank()) Text(option.description, fontSize = 15.sp, lineHeight = 22.sp)
                    Text(if (option.kind == "devices" && !option.exactPrice) "Базовая стоимость: ${option.basePriceLabel} за 30 дней" else option.basePriceLabel, fontSize = 16.sp)
                    selected?.let { Text("Для выбранной подписки: ${option.priceLabelFor(it)}", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                    GradientButton("Выбрать опцию", { selected?.let { pending = option to it } }, enabled = !state.busy && selected != null)
                }
            }
        }
        state.balance?.let { GradientButton(it.label, onBalance, label = "Баланс") }
        OutlinedButton(onClick = onBalance, modifier = Modifier.fillMaxWidth()) { Text("Пополнить баланс") }
    }
}

@Composable
fun NativeReferralsScreen(
    state: UiState,
    onLoad: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onBack: () -> Unit,
) {
    var qrTitle by remember { mutableStateOf<String?>(null) }
    val referral = state.referralInfo
    val qrUrl = when (qrTitle) {
        "Сайт" -> referral?.siteUrl
        "Telegram-бот" -> referral?.botUrl
        else -> null
    }
    if (!qrUrl.isNullOrBlank()) AlertDialog(
        onDismissRequest = { qrTitle = null },
        title = { Text("Реферальный QR-код · $qrTitle") },
        text = { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SubscriptionQr(qrUrl)
            Text("Отсканируйте QR-код камерой другого телефона, чтобы открыть вашу реферальную ссылку.")
        } },
        confirmButton = { TextButton(onClick = { qrTitle = null }) { Text("Закрыть") } },
    )
    LaunchedEffect(Unit) { onLoad() }
    NativeAccountPage("Рефералы", state.communityLoading, onBack, onLoad) {
        state.communityError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val info = state.referralInfo
        if (info == null) Text(if (state.communityLoading) "Загружаем реферальную программу…" else "Данные пока недоступны. Нажмите «Обновить данные».", color = MaterialTheme.colorScheme.onSurface)
        else {
            AccountCard("Приглашайте друзей") { Text(info.description, fontSize = 16.sp, lineHeight = 24.sp) }
            listOf("Сайт" to info.siteUrl, "Telegram-бот" to info.botUrl).forEach { (title, url) ->
                AccountCard(title) {
                    if (url.isNullOrBlank()) Text("Ссылка пока недоступна")
                    else {
                        Text(url, fontSize = 15.sp, lineHeight = 22.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { onCopy(url) }, modifier = Modifier.weight(1f)) { Text("Скопировать") }
                            OutlinedButton(onClick = { onShare(url) }, modifier = Modifier.weight(1f)) { Text("Отправить") }
                        }
                        OutlinedButton(onClick = { qrTitle = title }, modifier = Modifier.fillMaxWidth()) { Text("Показать QR-код") }
                    }
                }
            }
            AccountCard("Ваши результаты") {
                Text("Приглашено: ${info.invited}")
                if (info.purchased >= 0) Text("Совершили оплату: ${info.purchased}")
                Text("Начислено: ${info.earned}")
                if (info.earnedDays > 0) Text("Дней подписки начислено: ${info.earnedDays}")
            }
        }
    }
}

@Composable
fun NativeRouletteScreen(state: UiState, onLoad: () -> Unit, onSpin: (String?) -> Unit, onBack: () -> Unit) {
    val wheelCenterColor = MaterialTheme.colorScheme.surfaceVariant
    LaunchedEffect(Unit) { onLoad() }
    val info = state.rouletteInfo
    val eligibilityMessage = info?.eligibilityMessage
    var selected by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var targetAngle by remember { mutableStateOf(0f) }
    var animating by remember { mutableStateOf(false) }
    var seconds by remember(info) { mutableStateOf(info?.secondsLeft ?: 0L) }
    val angle by animateFloatAsState(targetAngle, tween(2200, easing = FastOutSlowInEasing), finishedListener = { animating = false })
    LaunchedEffect(info) {
        if (selected !in info?.subscriptions.orEmpty().map { it.id }) selected = info?.subscriptions?.firstOrNull()?.id
        while (seconds > 0) { kotlinx.coroutines.delay(1000); seconds-- }
        if (info != null && !info.canSpin && info.enabled && info.secondsLeft > 0) onLoad()
    }
    LaunchedEffect(state.rouletteResult?.id) {
        val result = state.rouletteResult ?: return@LaunchedEffect
        val sectors = info?.sectors.orEmpty()
        val index = sectors.indexOfFirst { it.id == result.sectorId }
        if (index >= 0 && sectors.isNotEmpty()) {
            val desired = (360f - (index + 0.5f) * (360f / sectors.size)) % 360f
            targetAngle += 1800f + (desired - targetAngle % 360f + 360f) % 360f
            animating = true
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(if (info?.pendingReward == true) "Получить приз?" else "Вращать рулетку?") }, text = { Text("Попытка бесплатная. Приз и время следующей попытки определяет сервер. Призы подписки будут применены к выбранной подписке.") }, confirmButton = { TextButton(onClick = { confirm = false; onSpin(selected) }, enabled = !state.busy) { Text("Продолжить") } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } })
    NativeAccountPage("Рулетка удачи", state.communityLoading, onBack, onLoad) {
        state.communityError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (eligibilityMessage != null) {
            AccountCard("Рулетка недоступна") { Text(eligibilityMessage) }
        } else if (info == null) Text(if (state.communityLoading) "Загружаем рулетку…" else "Не удалось получить данные. Нажмите «Обновить данные».", color = MaterialTheme.colorScheme.onSurface)
        else {
            if (info.sectors.isNotEmpty()) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("▼", color = MaterialTheme.colorScheme.primary, fontSize = 24.sp)
                    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(232.dp).rotate(angle)) {
                            val step = 360f / info.sectors.size
                            info.sectors.forEachIndexed { i, sector ->
                                val color = runCatching { Color((0xFF000000 or sector.color.removePrefix("#").toLong(16)).toInt()) }.getOrDefault(Color(0xFFD6A363))
                                drawArc(color, -90f + i * step, step, true)
                            }
                            drawCircle(wheelCenterColor, radius = 44.dp.toPx())
                        }
                        Text(if (state.busy || animating) "✦" else "VPN", fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                }
            }
            AccountCard("Приз") {
                Text(if (state.busy || animating) "Определяем результат…" else state.rouletteResult?.label ?: "Испытайте удачу — попытка бесплатная", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (!info.enabled) Text("Рулетка временно отключена")
                else if (!info.canSpin) Text("До следующей попытки: ${seconds / 3600} ч ${(seconds % 3600) / 60} мин ${seconds % 60} сек")
                if (info.subscriptions.isNotEmpty()) {
                    Text("К какой подписке применить приз:")
                    info.subscriptions.forEach { sub -> Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected == sub.id, onClick = { selected = sub.id }, enabled = !state.busy && !animating)
                        Text(sub.name)
                    } }
                }
                GradientButton(if (info.pendingReward) "Получить приз" else "Вращать бесплатно", { confirm = true }, enabled = info.enabled && info.canSpin && !state.busy && !animating)
            }
            AccountCard("Возможные призы") { info.sectors.forEach { Text("• ${it.label}", fontSize = 16.sp, lineHeight = 23.sp) } }
            if (info.history.isNotEmpty()) AccountCard("Последние выигрыши") { info.history.forEach { label -> androidx.compose.foundation.text.selection.SelectionContainer { Text(label) } } }
        }
    }
}
