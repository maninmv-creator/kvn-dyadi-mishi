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
import app.vpn.client.data.RwBackend
import app.vpn.core.ExtraOption
import app.vpn.core.AccountProfile
import app.vpn.core.Subscription
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import app.vpn.core.RouletteResult
import app.vpn.core.RouletteSector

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
    api: RwBackend,
    onRefresh: () -> Unit,
    onLinkTelegram: () -> Unit,
    onPassword: (String, String) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenPlans: () -> Unit,
    onOpenFriends: () -> Unit,
    onOpenSupport: () -> Unit,
    onOpenLink: (String) -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
    onShare: (String) -> Unit,
    onConfirmAccount: (() -> Unit)? = null,
) {
    LaunchedEffect(Unit) { onRefresh() }
    var editPassword by remember { mutableStateOf(false) }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var repeatedPassword by remember { mutableStateOf("") }
    var askLogout by remember { mutableStateOf(false) }
    val profile = state.profile
    if (editPassword) AlertDialog(
        onDismissRequest = { editPassword = false; currentPassword = ""; newPassword = ""; repeatedPassword = "" },
        title = { Text(if (profile?.hasPassword == true) "Изменить пароль" else "Установить пароль") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (profile?.hasPassword == true) OutlinedTextField(value = currentPassword, onValueChange = { currentPassword = it }, label = { Text("Текущий пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            OutlinedTextField(value = newPassword, onValueChange = { newPassword = it }, label = { Text("Новый пароль, от 10 до 256 символов") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            OutlinedTextField(value = repeatedPassword, onValueChange = { repeatedPassword = it }, label = { Text("Повторите новый пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        } },
        confirmButton = { TextButton(onClick = {
            val old = currentPassword; val fresh = newPassword
            editPassword = false; currentPassword = ""; newPassword = ""; repeatedPassword = ""
            onPassword(old, fresh)
        }, enabled = !state.busy && newPassword.codePointCount(0, newPassword.length) in 10..256 && newPassword == repeatedPassword && (profile?.hasPassword != true || currentPassword.isNotEmpty())) { Text("Сохранить пароль") } },
        dismissButton = { TextButton(onClick = { editPassword = false; currentPassword = ""; newPassword = ""; repeatedPassword = "" }) { Text("Отмена") } },
    )
    if (askLogout) AlertDialog(onDismissRequest = { askLogout = false }, title = { Text("Выйти из аккаунта?") }, text = { Text("VPN отключится, а сохранённые данные аккаунта будут удалены с этого устройства.") }, confirmButton = { TextButton(onClick = { askLogout = false; onLogout() }) { Text("Выйти") } }, dismissButton = { TextButton(onClick = { askLogout = false }) { Text("Отмена") } })
    RwMiniProfile(
        state, api, onRefresh, onBack, onOpenPlans, onOpenBalance, onOpenFriends, onOpenSupport, onOpenLink,
        onPassword = { editPassword = true }, onTelegram = onLinkTelegram,
        onLogout = { askLogout = true }, onConfirmAccount = onConfirmAccount, onShare = onShare,
    )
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
    NativeAccountPage("Подключить друзей", state.communityLoading, onBack, onLoad) {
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
    LaunchedEffect(Unit) { onLoad() }
    val info = state.rouletteInfo
    val result = state.rouletteResult
    val eligibilityMessage = info?.eligibilityMessage
    var selected by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var displayedResult by remember { mutableStateOf(result) }
    var seconds by remember(info) { mutableStateOf(info?.secondsLeft ?: 0L) }
    val drawing = result?.id != displayedResult?.id

    LaunchedEffect(info) {
        if (selected !in info?.subscriptions.orEmpty().map { it.id }) selected = info?.subscriptions?.firstOrNull()?.id
        while (seconds > 0) {
            kotlinx.coroutines.delay(1000)
            seconds--
        }
        if (info != null && !info.canSpin && info.enabled && info.secondsLeft > 0) onLoad()
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(if (info?.pendingReward == true) "Получить приз?" else "Вращать рулетку?") },
        text = { Text("Рулетка использует одну доступную попытку. Призы в виде дней применяются к выбранной подписке.") },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                onSpin(selected)
            }, enabled = !state.busy) { Text("Продолжить") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
    )

    NativeAccountPage("Рулетка удачи", state.communityLoading, onBack, onLoad) {
        state.communityError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (info == null) {
            Text(if (state.communityLoading) "Загружаем рулетку…" else "Не удалось получить данные. Нажмите «Обновить данные».")
        } else {
            info.availableSpins?.let { spins ->
                AccountCard("Доступные вращения") { Text(spins.toString(), fontSize = 25.sp, fontWeight = FontWeight.Bold) }
            }
            AccountCard("Вращение") {
                if (info.sectors.isNotEmpty()) RouletteReel(info.sectors, result, displayedResult) { displayedResult = it }
                else LaunchedEffect(result) { displayedResult = result }

                Text(
                    if (state.busy || drawing) "Определяем результат…" else displayedResult?.label ?: "Испытайте удачу",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (!drawing) displayedResult?.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (!info.enabled) Text("Рулетка временно отключена")
                else if (eligibilityMessage != null) Text(eligibilityMessage)
                else if (!info.canSpin && seconds > 0) Text("До следующей попытки: ${seconds / 3600} ч ${(seconds % 3600) / 60} мин ${seconds % 60} сек")
                else if (!info.canSpin) Text("Пока нет доступных вращений")
                if (info.subscriptions.size > 1) {
                    Text("К какой подписке применить приз:")
                    info.subscriptions.forEach { sub ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected == sub.id, onClick = { selected = sub.id }, enabled = !state.busy && !drawing)
                            Text(sub.name)
                        }
                    }
                }
                GradientButton(if (info.pendingReward) "Получить приз" else "Вращать", { confirm = true },
                    enabled = info.enabled && info.canSpin && !state.busy && !drawing)
            }
            if (info.history.isNotEmpty()) AccountCard("История вращений") {
                info.history.forEach { label -> androidx.compose.foundation.text.selection.SelectionContainer { Text(label) } }
            }
        }
    }
}

@Composable
private fun RouletteReel(
    sectors: List<RouletteSector>,
    result: RouletteResult?,
    displayedResult: RouletteResult?,
    onSettled: (RouletteResult?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val gap = 8.dp
    val count = sectors.size
    val visibleIndex = sectors.indexOfFirst { it.id == displayedResult?.sectorId }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = visibleIndex)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tileWidth = minOf(132.dp, maxWidth)
        val step = with(LocalDensity.current) { (tileWidth.roundToPx() + gap.roundToPx()).toFloat() }
        val padding = (maxWidth - tileWidth) / 2
        LaunchedEffect(result?.id, sectors, step) {
            if (result?.id == displayedResult?.id) return@LaunchedEffect
            val winner = sectors.indexOfFirst { it.id == result?.sectorId }
            if (winner >= 0) {
                val current = list.firstVisibleItemIndex % count
                list.scrollToItem(current)
                val target = (4 + 1) * count + winner
                list.animateScrollBy((target - current) * step, tween(2400, easing = FastOutSlowInEasing))
                list.scrollToItem(target)
            }
            onSettled(result)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("▼", color = colors.primary, fontSize = 18.sp)
            LazyRow(
                state = list,
                userScrollEnabled = false,
                contentPadding = PaddingValues(horizontal = padding),
                horizontalArrangement = Arrangement.spacedBy(gap),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant),
            ) {
                items(7 * count) { index ->
                    val sector = sectors[index % count]
                    val accent = runCatching { Color((0xFF000000 or sector.color.removePrefix("#").toLong(16)).toInt()) }
                        .getOrDefault(colors.primary)
                    val landed = displayedResult != null && result?.id == displayedResult.id && !list.isScrollInProgress &&
                        list.firstVisibleItemIndex == index
                    Box(
                        Modifier.width(tileWidth).height(90.dp).padding(vertical = 8.dp)
                            .clip(RoundedCornerShape(12.dp)).background(if (landed) colors.primaryContainer else colors.surface)
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("✦", color = accent)
                            Text(sector.label, textAlign = TextAlign.Center, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
                                color = if (landed) colors.onPrimaryContainer else colors.onSurface)
                        }
                    }
                }
            }
            Text("▲", color = colors.primary, fontSize = 18.sp)
        }
    }
}
