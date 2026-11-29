package app.vpn.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.DeviceInfo
import app.vpn.core.DeviceOffer

/** Устройства выбранной подписки: список, удаление с подтверждением и покупка новых с баланса. */
@Composable
fun DevicesSection(state: UiState, onLoad: () -> Unit, onDelete: (DeviceInfo) -> Unit, onBuy: (DeviceOffer) -> Unit, onClear: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val subscription = state.subscription ?: return
    var deleting by remember(subscription.id) { mutableStateOf<DeviceInfo?>(null) }
    var offer by remember(subscription.id) { mutableStateOf<DeviceOffer?>(null) }
    var confirmClear by remember(subscription.id) { mutableStateOf(false) }
    val compact = onClear != null
    val panelShape = RoundedCornerShape(18.dp)
    LaunchedEffect(subscription.id) { onLoad() }

    val panel = if (compact) Modifier.clip(panelShape).background(colors.surfaceVariant)
        .border(1.dp, colors.outline.copy(alpha = 0.22f), panelShape).padding(12.dp) else Modifier
    Column(Modifier.fillMaxWidth().then(panel), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        if (!compact) Text("Мои устройства", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = colors.onBackground)
        val limit = subscription.deviceLimit
        val used = state.devices.size
        if (onClear != null) {
            val count = if (state.devicesLoaded || used > 0) used.toString() else "—"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Устройства $count из " + if (limit > 0) "$limit" else "∞",
                    modifier = Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                BrandTextButton(onClick = { confirmClear = true }, enabled = !state.busy && !state.devicesLoading && used > 0) {
                    Text("Очистить список", fontSize = 12.sp)
                }
            }
        }
        if (!compact) {
            Text(if (limit > 0) "Подключено $used из $limit" else "Подключено: $used", color = colors.onBackground)
            if (limit > 0) LinearProgressIndicator(progress = { (used.toFloat() / limit).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
        if (state.devicesLoading && state.devices.isEmpty()) CircularProgressIndicator()
        state.devicesError?.let { Text(it, color = colors.error) }
        if (state.devicesLoaded && state.devices.isEmpty() && state.devicesError == null) Text("Нет подключённых устройств", color = colors.onSurfaceVariant)
        for ((index, device) in state.devices.withIndex()) {
            val mine = device.hwid == state.currentHwid
            val shape = RoundedCornerShape(18.dp)
            if (compact && index > 0) HorizontalDivider(color = colors.outline.copy(alpha = 0.25f))
            val row = if (compact) Modifier.padding(vertical = 2.dp) else Modifier.clip(shape).background(colors.surfaceVariant)
                .border(if (mine) 2.dp else 1.dp, if (mine) colors.primary else colors.onSurface.copy(alpha = 0.14f), shape)
                .padding(horizontal = 14.dp, vertical = 10.dp)
            Row(
                Modifier.fillMaxWidth().then(row),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(device.name, fontWeight = FontWeight.Bold, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(device.app.orEmpty().ifBlank { device.platform }, if (mine) "это устройство" else "").filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 13.sp, color = colors.onSurfaceVariant,
                    )
                }
                BrandTextButton(onClick = { deleting = device }, enabled = !state.busy) { Text("Отключить", color = colors.error, fontSize = 12.sp) }
            }
        }
        if (!compact && state.deviceOffers.isNotEmpty()) {
            Text("Докупить устройства", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = colors.onBackground, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in state.deviceOffers.take(4)) {
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(colors.primary)
                            .clickable(enabled = !state.busy) { offer = item }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("+${item.count}", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = colors.onPrimary)
                        Text(item.priceLabel, fontSize = 12.sp, color = colors.onPrimary, maxLines = 2)
                    }
                }
            }
        }
    }

    if (confirmClear && onClear != null) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Очистить список устройств?") },
        text = { Text("VPN отключится. Все устройства будут удалены из этой подписки. При новом подключении они смогут зарегистрироваться снова.") },
        confirmButton = { BrandTextButton(onClick = { confirmClear = false; onClear() }, enabled = !state.busy) { Text("Очистить") } },
        dismissButton = { BrandTextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
    )

    deleting?.let { device ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Отключить устройство?") },
            text = { Text("«${device.name}» отключится. Место в лимите освободится. Приложение на этом устройстве сможет подключиться снова, если лимит позволит.") },
            confirmButton = { Button(onClick = { onDelete(device); deleting = null }, enabled = !state.busy) { Text("Отключить") } },
            dismissButton = { BrandTextButton(onClick = { deleting = null }) { Text("Отмена") } },
        )
    }
    offer?.let { item ->
        AlertDialog(
            onDismissRequest = { offer = null },
            title = { Text("Добавить устройств: ${item.count}?") },
            text = { Text("Стоимость: ${item.priceLabel}. Сумма спишется с баланса. Точная цена может зависеть от остатка подписки.") },
            confirmButton = { Button(onClick = { onBuy(item); offer = null }) { Text("Купить") } },
            dismissButton = { OutlinedButton(onClick = { offer = null }) { Text("Отмена") } },
        )
    }
}
