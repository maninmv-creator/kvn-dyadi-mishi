package app.vpn.client.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.DeviceInfo
import app.vpn.core.DeviceOffer
import app.vpn.core.PaymentMethod
import app.vpn.core.Tariff
import app.vpn.core.TariffPeriod

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

private val subscriptionUpdateFormatter = java.time.format.DateTimeFormatter
    .ofPattern("dd.MM.yyyy, HH:mm", java.util.Locale.forLanguageTag("ru"))

internal fun subscriptionUpdateLabel(timestampMs: Long): String =
    subscriptionUpdateFormatter.withZone(java.time.ZoneId.systemDefault())
        .format(java.time.Instant.ofEpochMilli(timestampMs))

@Composable
fun CabinetScreen(
    state: UiState,
    onSelectSubscription: (String) -> Unit,
    onBuy: (Tariff, TariffPeriod) -> Unit,
    onTopUp: (Long, PaymentMethod) -> Unit,
    onPromo: (String) -> Unit,
    onTrial: () -> Unit,
    onLogout: () -> Unit,
    onLoadDevices: () -> Unit,
    onDeleteDevice: (DeviceInfo) -> Unit,
    onBuyDevices: (DeviceOffer) -> Unit,
    initialSection: Int = 1,
    onRefresh: () -> Unit = {},
) {
    var amount by rememberSaveable { mutableStateOf("") }
    var promo by rememberSaveable { mutableStateOf("") }
    var section by rememberSaveable(initialSection) { mutableStateOf(initialSection) }
    var pendingPurchase by remember { mutableStateOf<Pair<Tariff, TariffPeriod>?>(null) }
    LaunchedEffect(initialSection) { onRefresh() }
    pendingPurchase?.let { (tariff, period) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingPurchase = null },
            title = { Text("Подтвердите оплату") },
            text = { Text("${tariff.name} · ${period.label}\n${period.priceLabel} будет списано с баланса аккаунта. Если средств недостаточно, сначала пополните баланс.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { pendingPurchase = null; onBuy(tariff, period) }, enabled = !state.busy) { Text("Оплатить ${period.priceLabel}") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingPurchase = null }) { Text("Отмена") } },
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Подписки и оплата", fontWeight = FontWeight.Bold, fontSize = 20.sp)
        if (state.cabinetLoading || state.refreshing) androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        BrandTextButton(onClick = onRefresh, enabled = !state.cabinetLoading) { Text("Обновить данные") }

        Section("Подписка") {
            if (state.subscriptions.isEmpty()) Text(if (state.refreshing) "Загружаем подписки…" else "Подписки пока нет")
            for (sub in state.subscriptions) {
                val selected = sub.id == state.selectedSubscriptionId
                val days = daysLeft(sub.endDate)
                Column(Modifier.fillMaxWidth().clickable { onSelectSubscription(sub.id) }.padding(vertical = 4.dp)) {
                    Text(
                        sub.displayName,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text(
                        buildString {
                            if (days != null) append(if (days < 0) "Срок истёк" else "Дней: $days")
                            if (sub.deviceLimit > 0) append(" · Устройств: ${sub.deviceLimit}")
                        },
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (selected) state.subscriptionUpdatedAt?.let { timestamp ->
                        Text("Обновлено " + subscriptionUpdateLabel(timestamp), fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            state.trial?.takeIf { it.available && !it.requiresPayment && (!it.appSignupOffer || !state.hadPlan) }?.let { trial ->
                Button(onClick = onTrial, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (trial.appSignupOffer) trial.appSignupLabel else "Попробовать бесплатно: ${trial.days} дн.")
                }
            }
        }

        CabinetTabs(listOf("Устройства", "Тарифы", "Пополнить"), section) { section = it }

        when (section) {
            0 -> DevicesSection(state, onLoadDevices, onDeleteDevice, onBuyDevices)
            1 -> {
                val options = state.options
                when {
                    options == null -> Text(if (state.cabinetLoading) "Загружаем тарифы…" else "Не удалось загрузить тарифы. Нажмите «Обновить данные».", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    !options.supported -> Text("Покупка доступна в боте. В приложении поддерживается продажа по тарифам.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    options.tariffs.isEmpty() -> Text("Сейчас нет доступных тарифов", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> TariffPicker(options.tariffs, state.subscription?.tariffId, state.busy) { tariff, period -> pendingPurchase = tariff to period }
                }
            }
            else -> {
                Section("Баланс") {
                    state.balance?.let { Text(it.label, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                    if (state.methods.isEmpty()) {
                        Text(if (state.cabinetLoading) "Загружаем способы оплаты…" else "Способы оплаты недоступны", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        OutlinedTextField(
                            value = amount, onValueChange = { v -> amount = v.filter { it.isDigit() }.take(7) }, label = { Text("Сумма, ${state.balance?.currencySymbol ?: "₽"}") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                        )
                        for (method in state.methods) {
                            OutlinedButton(
                                onClick = { amount.toLongOrNull()?.let { onTopUp(it, method) } },
                                enabled = !state.busy && (amount.toLongOrNull() ?: 0) > 0,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(method.name) }
                        }
                    }
                }
                Section("Промокод") {
                    OutlinedTextField(value = promo, onValueChange = { promo = it.take(50) }, label = { Text("Код") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { onPromo(promo); promo = "" }, enabled = !state.busy && promo.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Применить") }
                }
            }
        }

        BrandTextButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта", color = MaterialTheme.colorScheme.error) }
        state.coreVersion?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp)) }
    }
}

/** Переключатель разделов кабинета. */
@Composable
private fun CabinetTabs(titles: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val gradient = Brush.horizontalGradient(listOf(colors.secondary, colors.primary))
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surfaceVariant).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        titles.forEachIndexed { index, title ->
            val active = index == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .then(if (active) Modifier.background(gradient) else Modifier)
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(title, fontSize = 14.sp, maxLines = 1, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold, color = if (active) colors.onPrimary else colors.onSurface)
            }
        }
    }
}

/** Выбор тарифа: сверху капсулы тарифов, ниже карточки сроков и кнопка оплаты. */
@Composable
private fun TariffPicker(tariffs: List<Tariff>, currentId: String?, busy: Boolean, onBuy: (Tariff, TariffPeriod) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val initial = tariffs.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    var tariffIndex by rememberSaveable { mutableStateOf(initial) }
    var periodIndex by rememberSaveable { mutableStateOf(0) }
    val tariff = tariffs.getOrElse(tariffIndex) { tariffs.first() }
    val period = tariff.periods.getOrNull(periodIndex) ?: tariff.periods.firstOrNull()
    val gradient = Brush.horizontalGradient(listOf(colors.secondary, colors.primary))

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("Выберите тариф", fontWeight = FontWeight.Bold, fontSize = 28.sp, color = colors.onBackground)
            Text("Стоимость зависит от срока и тарифа.", fontSize = 14.sp, color = colors.onSurfaceVariant)
        }
        if (tariffs.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tariffs.forEachIndexed { index, item ->
                    val active = index == tariffIndex
                    val shape = RoundedCornerShape(24.dp)
                    Box(
                        Modifier.clip(shape)
                            .then(if (active) Modifier.background(gradient) else Modifier.background(colors.surfaceVariant).border(1.dp, colors.onSurface.copy(alpha = 0.15f), shape))
                            .clickable {
                                tariffIndex = index
                                periodIndex = 0
                            }
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    ) {
                        Text(item.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = if (active) colors.onPrimary else colors.onSurfaceVariant)
                    }
                }
            }
        }
        tariff.periods.forEachIndexed { index, item ->
            val active = index == periodIndex
            val shape = RoundedCornerShape(22.dp)
            Row(
                Modifier.fillMaxWidth()
                    .clip(shape)
                    .background(Brush.verticalGradient(listOf(lerp(colors.surfaceVariant, Color.White, 0.08f), colors.surfaceVariant)))
                    .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.onSurface.copy(alpha = 0.14f), shape)
                    .clickable { periodIndex = index }
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${tariff.name} на ${item.label}", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = colors.onSurface)
                    Text("${item.priceLabel} / ${item.days} дн.", fontSize = 15.sp, color = colors.onSurfaceVariant)
                    Text("${tariff.trafficLabel} · До ${tariff.deviceLimit} устройств", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.tertiary)
                }
                if (active) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                        Text("✓", color = colors.onPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        tariff.description?.takeIf { it.isNotBlank() }?.let { description ->
            Text(
                description, fontSize = 14.sp, color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surfaceVariant).padding(14.dp),
            )
        }
        if (period != null) {
            val shape = RoundedCornerShape(20.dp)
            Box(
                Modifier.fillMaxWidth().height(58.dp).clip(shape)
                    .background(if (busy) SolidColor(colors.onSurface.copy(alpha = 0.2f)) else gradient)
                    .clickable(enabled = !busy, role = Role.Button) { onBuy(tariff, period) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "${if (tariff.id == currentId) "Продлить" else "Купить"} за ${period.priceLabel}",
                    fontWeight = FontWeight.Bold, fontSize = 17.sp, color = colors.onPrimary,
                )
            }
        }
    }
}
