package app.vpn.client.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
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
) {
    var document by remember { mutableStateOf<Pair<String, String>?>(null) }
    var askLogout by remember { mutableStateOf(false) }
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

    val appItems = buildList {
        if (onOpenUpdates != null) add(MoreItem("Обновления", TabIcons.Update, updateBadge, onOpenUpdates))
        if (onOpenBypass != null) add(MoreItem("Приложения без VPN", TabIcons.Sort, onClick = onOpenBypass))
    }
    val contactItems = buildList {
        if (site.isNotBlank()) add(MoreItem("Сайт", TabIcons.Send) { onOpenLink(site) })
        if (contact.isNotBlank()) add(MoreItem("Контакты", TabIcons.Support) { onOpenLink(contact) })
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
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Image(appLogoPainter(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(84.dp).cyberAnchor())
                Text(config.appName, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = colors.onBackground)
                if (config.aboutDescription.isNotBlank()) Text(config.aboutDescription, fontSize = 14.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            }
            MoreGroup("Приложение", appItems)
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
