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
import app.vpn.core.Subscription

@Composable
private fun NativeAccountPage(title: String, loading: Boolean, onBack: () -> Unit, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Color(0xFF100D0A)).verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TextButton(onClick = onBack) { Text("← Назад") }
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFF4EADC))
            TextButton(onClick = onRefresh, enabled = !loading) { Text("Обновить данные") }
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            content()
        }
    }
}

@Composable
private fun AccountCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF1B140E), contentColor = Color(0xFFF4EADC))) {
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
            Text("На этот адрес придёт письмо для подтверждения. Откройте письмо, подтвердите адрес и обновите данные профиля.")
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
    NativeAccountPage("Профиль", state.cabinetLoading, onBack, onRefresh) {
        if (profile == null) {
            Text(if (state.cabinetLoading) "Загружаем профиль…" else "Не удалось получить профиль. Проверьте интернет и нажмите «Обновить данные».", color = Color(0xFFF4EADC))
        } else {
            AccountCard("Электронная почта") {
                Text(profile.email ?: "Не привязана", fontSize = 17.sp)
                if (profile.email.isNullOrBlank()) OutlinedButton(onClick = { editEmail = true }, enabled = !state.busy) { Text("Привязать email") }
            }
            AccountCard("Telegram") {
                Text(when (profile.telegramLinked) { true -> profile.telegramUsername?.takeIf { it.isNotBlank() }?.let { "@" + it.removePrefix("@") } ?: "Аккаунт привязан"; false -> "Аккаунт не привязан"; null -> "Статус привязки неизвестен" }, fontSize = 17.sp)
                if (profile.telegramLinked == false) {
                    Text("Привяжите Telegram для входа через бота и сообщений сервиса. После подтверждения в боте вернитесь и обновите данные.", fontSize = 15.sp, lineHeight = 22.sp)
                    OutlinedButton(onClick = onLinkTelegram, enabled = !state.busy) { Text("Привязать Telegram") }
                }
            }
            AccountCard("Аккаунт") {
                Text("ID: ${profile.id}", fontSize = 14.sp)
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
        state.balance?.let { balance -> GradientButton(balance.label, onOpenBalance, label = "Баланс") }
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
        when {
            catalog == null -> Text(if (state.cabinetLoading) "Загружаем доступные опции…" else "Не удалось получить список опций. Нажмите «Обновить данные».", color = Color(0xFFF4EADC))
            !catalog.enabled || catalog.items.isEmpty() -> Text("Сейчас нет доступных дополнительных опций.", color = Color(0xFFF4EADC))
            else -> catalog.items.forEach { option ->
                AccountCard(option.title) {
                    if (option.description.isNotBlank()) Text(option.description, fontSize = 15.sp, lineHeight = 22.sp)
                    Text(if (option.kind == "devices") "Базовая стоимость: ${option.basePriceLabel} за 30 дней" else option.basePriceLabel, fontSize = 16.sp)
                    selected?.let { Text("Для выбранной подписки: ${option.priceLabelFor(it)}", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                    GradientButton("Выбрать опцию", { selected?.let { pending = option to it } }, enabled = !state.busy && selected != null)
                }
            }
        }
        state.balance?.let { GradientButton(it.label, onBalance, label = "Баланс") }
        OutlinedButton(onClick = onBalance, modifier = Modifier.fillMaxWidth()) { Text("Пополнить баланс") }
    }
}
