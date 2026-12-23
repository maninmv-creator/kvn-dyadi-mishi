package app.vpn.client.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.RemoteConfig

private class MoreItem(val title: String, val icon: ImageVector, val badge: String? = null, val onClick: () -> Unit)

/** Группа пунктов в два столбца. Длинное название переносится на вторую строку, поэтому плитки одной высоты. */
@Composable
private fun MoreTiles(items: List<MoreItem>) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in items.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in row) MoreTile(item, Modifier.weight(1f))
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MoreTile(item: MoreItem, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.heightIn(min = 54.dp).clip(shape).background(colors.surfaceVariant).border(1.dp, colors.outline.copy(alpha = 0.4f), shape)
            .clickable(role = Role.Button, onClick = item.onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(item.icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            if (item.badge != null) Text(item.badge, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.error)
        }
    }
}

/** Вкладка «Ещё»: сведения о проекте, пункты по группам и выход из аккаунта. */
@Composable
fun MoreScreen(
    config: RemoteConfig,
    versionLabel: String,
    updateBadge: String?,
    onOpenUpdates: (() -> Unit)?,
    onOpenLink: (String) -> Unit,
    onLogout: (() -> Unit)? = null,
    onOpenBypass: (() -> Unit)? = null,
    autoStartEnabled: Boolean = true,
    onAutoStartChange: ((Boolean) -> Unit)? = null,
    trafficSettings: (@Composable () -> Unit)? = null,
    onAddQuickTile: (() -> Unit)? = null,
    onAddBearWidget: (() -> Unit)? = null,
    onOpenCabinetBrowser: (() -> Unit)? = null,
    onOpenAndroidTv: (() -> Unit)? = null,
    subscriptionOnly: Boolean = false,
    restoreAfterBoot: Boolean = false,
    onRestoreAfterBoot: ((Boolean) -> Unit)? = null,
) {
    var askLogout by remember { mutableStateOf(false) }
    var contactsOpen by remember { mutableStateOf(false) }
    if (contactsOpen) {
        BackHandler(onBack = { contactsOpen = false })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BrandTextButton(onClick = { contactsOpen = false }) { Text("← Назад") }
            Text("Контакты", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(48.dp))
            listOf(
                Triple("Телеграм-бот", "Подписка, оплата и управление в Telegram", "https://t.me/Uncle_Misha_M_bot"),
                Triple("Новостная группа", "Новости сервиса, объявления и общение", "https://t.me/KVN_from_Uncle_Misha"),
                Triple("Создатель проекта", "Михаил Манин — написать лично", "https://t.me/ManinMiha"),
            ).forEach { (title, description, url) ->
                androidx.compose.material3.OutlinedButton(onClick = { onOpenLink(url) }, modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp), shape = RoundedCornerShape(18.dp), colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(title, fontWeight = FontWeight.Bold)
                        Text(description, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        return
    }
    val colors = MaterialTheme.colorScheme

    val toggleAppearance = LocalThemeToggle.current
    val menuItems = buildList {
        add(MoreItem("Сменить светлую / тёмную тему", TabIcons.More, onClick = toggleAppearance))
        onOpenAndroidTv?.let { add(MoreItem("Передача подписки", TabIcons.Cabinet, onClick = it)) }
        onOpenCabinetBrowser?.let { add(MoreItem("Личный кабинет", TabIcons.Cabinet, onClick = it)) }
        add(MoreItem("Контакты", TabIcons.Support) { contactsOpen = true })
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PageHeading("Ещё")
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Image(connectBearPainter(festive = LocalFestive.current), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(84.dp).cyberAnchor())
                Text(config.appName, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = colors.onBackground)
                if (config.aboutDescription.isNotBlank()) Text(config.aboutDescription, fontSize = 14.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            }
            onOpenBypass?.let { GradientButton(BYPASS_BUTTON_TEXT, it, multiline = true) }
            onAddQuickTile?.let { GradientButton("Добавить VPN в шторку Android", it, multiline = true) }
            onAddBearWidget?.let { GradientButton("Добавить виджет с медведем", it, multiline = true) }
            onRestoreAfterBoot?.let { change ->
                Row(Modifier.fillMaxWidth().toggleable(value = restoreAfterBoot, role = Role.Switch, onValueChange = change)
                    .padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Восстанавливать VPN после перезагрузки", Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = restoreAfterBoot, onCheckedChange = null)
                }
            }
            onOpenUpdates?.let {
                GradientButton(
                    "Обновления",
                    it,
                    modifier = Modifier.border(1.dp, colors.error.copy(alpha = 0.7f), RoundedCornerShape(18.dp)),
                    highlight = true,
                    label = updateBadge,
                    multiline = true,
                )
            }
            MoreTiles(menuItems)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Новогоднее оформление", Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = LocalFestive.current, onCheckedChange = LocalFestiveChange.current)
            }
            trafficSettings?.let { settings ->
                Text("Режим VPN", fontWeight = FontWeight.SemiBold)
                settings()
            }
            if (onAutoStartChange != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Запуск вместе с Windows", fontWeight = FontWeight.SemiBold)
                        Text("С открытым окном, обновлением подписки и подключением. Для TUN Windows может запросить права администратора.", fontSize = 12.sp, color = colors.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(checked = autoStartEnabled, onCheckedChange = onAutoStartChange)
                }
            }
            if (onLogout != null) {
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(shape).background(colors.error.copy(alpha = 0.12f)).border(1.dp, colors.error.copy(alpha = 0.7f), shape)
                        .clickable(role = Role.Button) { askLogout = true },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(TabIcons.Logout, contentDescription = null, tint = colors.error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (subscriptionOnly) "Удалить подписку" else "Выйти из аккаунта", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.error)
                }
            }
            Text(versionLabel, fontSize = 12.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
            Text("Created by Mikhail Manin, 2026", fontSize = 12.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
        }
    }
    if (askLogout && onLogout != null) {
        AlertDialog(
            onDismissRequest = { askLogout = false },
            title = { Text(if (subscriptionOnly) "Удалить подписку с этого устройства?" else "Выйти из аккаунта?") },
            text = { Text(if (subscriptionOnly) "VPN отключится. Чтобы подключиться снова, понадобится ключ." else "VPN отключится. Чтобы снова подключиться, нужно будет войти.") },
            confirmButton = {
                TextButton(onClick = {
                    askLogout = false
                    onLogout()
                }) { Text(if (subscriptionOnly) "Удалить" else "Выйти", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { askLogout = false }) { Text("Отмена") } },
        )
    }
}


/** Shown once; exclusions always require an explicit user choice. */
@androidx.compose.runtime.Composable
fun BypassIntroDialog(onConfigure: () -> Unit, onLater: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onLater,
        title = { androidx.compose.material3.Text("Настройте приложения без VPN") },
        text = { androidx.compose.material3.Text("Чтобы российские сервисы работали привычно при включённом VPN, добавьте банковские приложения, MAX, Ozon и другие нужные сервисы в раздел «Приложения без VPN».\n\nБраузеры рекомендуем оставить под защитой VPN. Выбранные исключения будут подключаться напрямую, через ваш обычный интернет и IP-адрес. Список можно изменить в любое время.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onConfigure) { androidx.compose.material3.Text(BYPASS_BUTTON_TEXT) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onLater) { androidx.compose.material3.Text("Позже") } },
    )
}

@androidx.compose.runtime.Composable
fun SelectedServerPing(state: UiState) {
    val node = state.selectedNode
    val label = if (state.subscriptionOnly) "Пинг с устройства" else "Пинг"
    val text = when {
        node == null -> "$label: выберите сервер"
        node.id in state.pinging -> "$label: проверяем…"
        !state.pings.containsKey(node.id) -> "$label: ожидаем проверку"
        state.pings[node.id] == null -> "$label: нет ответа"
        else -> "$label: ${state.pings[node.id]} мс"
    }
    androidx.compose.material3.Text(text, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
}


@Composable
fun TelegramLinkDialog(onLink: () -> Unit, onLater: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onLater,
        title = { Text("Привяжите Telegram") },
        text = { Text("Добавьте Telegram к своему аккаунту, чтобы входить через бота и получать сообщения сервиса. Откроется ваш Telegram-бот: подтвердите привязку, затем вернитесь в приложение. Новый аккаунт создавать не нужно.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onLink) { Text("Привязать Telegram") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onLater) { Text("Позже") } },
    )
}

const val BYPASS_BUTTON_TEXT = "Выбери Российские приложения, которые должны работать без VPN"


@Composable
fun BypassGuideCard() {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Какие приложения выбрать", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text("Выбирайте только те приложения, которые не должны работать через VPN: например, банковские приложения, Ozon, MAX и другие российские сервисы.", fontSize = 16.sp, lineHeight = 24.sp, color = MaterialTheme.colorScheme.onSurface)
        Text("Браузеры, в том числе российские, оставьте под VPN — не добавляйте их в исключения.", fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Text("Если какое-то приложение не запускается при включённом VPN, добавьте его в этот список. Включённый переключатель означает, что приложение работает без VPN, через ваш обычный интернет и IP-адрес. После изменения списка включённый VPN кратко переподключится.", fontSize = 15.sp, lineHeight = 23.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
