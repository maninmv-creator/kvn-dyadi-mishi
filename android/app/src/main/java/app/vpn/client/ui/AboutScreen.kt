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
import app.vpn.core.LegalDocs
import app.vpn.core.RemoteConfig

private class MoreItem(val title: String, val icon: ImageVector, val badge: String? = null, val onClick: () -> Unit)

/** Группа пунктов в два столбца. Длинное название переносится на вторую строку, поэтому плитки одной высоты. */
@Composable
private fun MoreGroup(title: String, items: List<MoreItem>) {
    if (items.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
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

/** Экран документа внутри раздела «О проекте». */
@Composable
private fun DocumentView(title: String, text: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BrandTextButton(onClick = onBack) { Text("← Назад") }
        Text(title, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = MaterialTheme.colorScheme.onBackground)
        Text(text, color = MaterialTheme.colorScheme.onBackground)
    }
}

/** Вкладка «Ещё»: сведения о проекте, пункты по группам и выход из аккаунта. */
@Composable
fun MoreScreen(
    config: RemoteConfig,
    legal: LegalDocs?,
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
    onOpenCabinetBrowser: (() -> Unit)? = null,
    onOpenAnnouncements: (() -> Unit)? = null,
    onOpenAndroidTv: (() -> Unit)? = null,
) {
    var document by remember { mutableStateOf<Pair<String, String>?>(null) }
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
    val open = document
    if (open != null) {
        DocumentView(open.first, open.second) { document = null }
        return
    }
    val colors = MaterialTheme.colorScheme
    val site = config.aboutSiteUrl.ifBlank { legal?.siteUrl.orEmpty() }
    val contact = config.aboutContactUrl.ifBlank { legal?.supportUrl.orEmpty() }
    val privacyText = config.privacyText.ifBlank { legal?.privacyText.orEmpty() }
    val privacyUrl = config.privacyUrl.ifBlank { legal?.privacyUrl.orEmpty() }
    val offerText = config.offerText.ifBlank { legal?.offerText.orEmpty() }
    val offerUrl = config.offerUrl.ifBlank { legal?.offerUrl.orEmpty() }

    val toggleAppearance = LocalThemeToggle.current
    val appItems = buildList {
        add(MoreItem("Сменить светлую / тёмную тему", TabIcons.More, onClick = toggleAppearance))
        onOpenAndroidTv?.let { add(MoreItem("Android TV", TabIcons.Cabinet, onClick = it)) }
        onOpenAnnouncements?.let { add(MoreItem("Объявления", TabIcons.News, onClick = it)) }
        onOpenCabinetBrowser?.let { add(MoreItem("Личный кабинет", TabIcons.Cabinet, onClick = it)) }
    }
    val contactItems = buildList {
        add(MoreItem("Контакты", TabIcons.Support) { contactsOpen = true })
    }
    val docItems = buildList {
        if (privacyText.isNotBlank() || privacyUrl.isNotBlank()) {
            add(MoreItem("Политика конфиденциальности", TabIcons.Lock) {
                if (privacyText.isNotBlank()) document = "Политика конфиденциальности" to privacyText else onOpenLink(privacyUrl)
            })
        }
        if (offerText.isNotBlank() || offerUrl.isNotBlank()) {
            add(MoreItem("Публичная оферта", TabIcons.News) {
                if (offerText.isNotBlank()) document = "Публичная оферта" to offerText else onOpenLink(offerUrl)
            })
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PageHeading("Ещё")
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Image(appLogoPainter(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(84.dp).cyberAnchor())
                Text(config.appName, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = colors.onBackground)
                if (config.aboutDescription.isNotBlank()) Text(config.aboutDescription, fontSize = 14.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            }
            onOpenBypass?.let { GradientButton(BYPASS_BUTTON_TEXT, it, multiline = true) }
            onAddQuickTile?.let { GradientButton("Добавить VPN в шторку Android", it, multiline = true) }
            onOpenUpdates?.let { GradientButton("Обновления", it, label = updateBadge, multiline = true) }
            MoreGroup("Приложение", appItems)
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
            MoreGroup("Связь", contactItems)
            MoreGroup("Документы", docItems)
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
                    Text("Выйти из аккаунта", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.error)
                }
            }
            Text(versionLabel, fontSize = 12.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
            Text("Created by Mikhail Manin, 2026", fontSize = 12.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
        }
    }
    if (askLogout && onLogout != null) {
        AlertDialog(
            onDismissRequest = { askLogout = false },
            title = { Text("Выйти из аккаунта?") },
            text = { Text("VPN отключится. Чтобы снова подключиться, нужно будет войти.") },
            confirmButton = {
                TextButton(onClick = {
                    askLogout = false
                    onLogout()
                }) { Text("Выйти", color = colors.error) }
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
    val text = when {
        node == null -> "Пинг: выберите сервер"
        node.id in state.pinging -> "Пинг: проверяем…"
        !state.pings.containsKey(node.id) -> "Пинг: ожидаем проверку"
        state.pings[node.id] == null -> "Пинг: нет ответа"
        else -> "Пинг: ${state.pings[node.id]} мс"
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

const val BYPASS_BUTTON_TEXT = "Выбери российские приложения, которые должны работать без VPN"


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
