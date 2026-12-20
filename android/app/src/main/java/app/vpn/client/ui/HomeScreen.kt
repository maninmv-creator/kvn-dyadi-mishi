package app.vpn.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.client.vpn.Tunnel
import app.vpn.client.vpn.TunnelState
import app.vpn.core.ActiveVpnHost
import app.vpn.core.RemoteConfig
import app.vpn.core.ExpiryPlanner
import app.vpn.core.matchesSearch
import app.vpn.core.ServerNode
import app.vpn.core.ServerPing
import app.vpn.core.Speed
import app.vpn.core.parseIsoEpochSeconds

@Composable
private fun InfoCard(title: String, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val base = Modifier.fillMaxWidth()
    Card(
        modifier = if (onClick != null) base.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick) else base,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

fun daysLeft(iso: String?): Long? {
    val end = parseIsoEpochSeconds(iso) ?: return null
    return Math.floorDiv(end - System.currentTimeMillis() / 1000, 86_400L)
}

private const val GIB = 1024.0 * 1024 * 1024

@Composable
fun HomeScreen(
    config: RemoteConfig,
    state: UiState,
    tunnel: TunnelState,
    logoUrl: String,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenBypass: () -> Unit,
    onSelectServer: (ServerNode) -> Unit,
    onPing: () -> Unit,
    onPingOne: (ServerNode) -> Unit,
    onBuy: () -> Unit,
    onOpenRoulette: (() -> Unit)?,
    onOpenOptions: (() -> Unit)?,
    onCopyConnection: (String) -> Unit,
    onShareConnection: (String) -> Unit,
    onOpenReferrals: (() -> Unit)?,
    onClearDevices: () -> Unit,
    onLoadDevices: () -> Unit,
    onDeleteDevice: (app.vpn.core.DeviceInfo) -> Unit,
    onBuyDevices: (app.vpn.core.DeviceOffer) -> Unit,
    onOpenBalance: () -> Unit,
    onTrial: () -> Unit,
    onSupport: (String) -> Unit,
    onOpenSupport: () -> Unit,
    onOpenUpdates: () -> Unit,
    onNetworkNotice: (String) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    val success = config.c("success")
    val danger = config.c("danger")

    val space = false
    val textColor = if (space) Color.White else MaterialTheme.colorScheme.onBackground
    val mutedColor = if (space) Color(0xFFBAA58B) else MaterialTheme.colorScheme.onSurfaceVariant
    val hasSubscriptionCard = state.subscription != null && "expiry" in config.homeBlocks
    val needsPlan = !state.subscriptionOnly && state.needsPlan && state.nodes.isEmpty()
    val hadPlan = state.hadPlan
    val hasServers = "server" in config.homeBlocks && !(needsPlan && state.nodes.isEmpty())
    BackHandler(enabled = expanded) { expanded = false }

    Box(Modifier.fillMaxSize()) {
        HolidayScreenGarlands(tunnel is TunnelState.Connected, Modifier.matchParentSize())
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                HomeHeading(config.appName, notify = onNetworkNotice) {
                    SubscriptionStatus(state, mutedColor)
                }
                RemnaClientId(state, when (tunnel) {
                    is TunnelState.Connected -> (tunnel.activeHost ?: "ожидаем трафик")
                    TunnelState.Connecting -> "подключаемся…"
                    else -> state.selectedNode?.name?.takeUnless(ActiveVpnHost::isAutomatic)
                        ?: "VPN выключен"
                })
                CompactTrafficAndPing(state, mutedColor)
            }
            if (state.fromCache) Text("Нет связи с сервером подписки, показаны сохранённые серверы", fontSize = 12.sp, color = mutedColor)

            state.update?.let { update ->
                Card(
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onOpenUpdates),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                ) {
                    Text("Доступна версия ${update.versionName}. Нажмите, чтобы обновить.", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(14.dp))
                }
            }
            if (!state.subscriptionOnly) ExpiryBanner(config, state, onBuy)

            for (block in config.homeBlocks) when (block) {
                "connect" -> {
                    ConnectButton(config, tunnel, logoUrl, textColor, mutedColor, needsPlan, hadPlan, onBuy, onConnect, onDisconnect, onNetworkNotice)
                    if (tunnel is TunnelState.Connected) {
                        SpeedPulse(state.speed ?: Speed(0, 0))
                    } else if (tunnel is TunnelState.Failed && tunnel.blocksTraffic) {
                        OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                            Text("Отключить VPN и разблокировать интернет")
                        }
                    } else {
                        GradientButton(BYPASS_BUTTON_TEXT, onOpenBypass, multiline = true)
                    }
                    if (needsPlan) PlanOffers(state, onBuy, onTrial)
                }
                "traffic" -> Unit // Трафик и пинг показаны под ID без отдельной карточки.
                "expiry" -> HomeAccountSummary(state, onClearDevices, onOpenBalance, onLoadDevices, onDeleteDevice, onBuyDevices, onBuy, onOpenOptions)
                "buy" -> if (!state.subscriptionOnly) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    onOpenRoulette?.let { GradientButton("Рулетка удачи", it, highlight = true) }
                    if (!hasSubscriptionCard) {
                        GradientButton(config.text("buy"), onBuy)
                        onOpenOptions?.let { GradientButton("Опции", it) }
                    }
                }
                "support" -> {
                    ManualSetupCard(state.subscription?.subscriptionUrl?.takeIf { it.startsWith("https://", ignoreCase = true) || !state.subscriptionOnly }, onCopyConnection, onShareConnection)
                    if (!state.subscriptionOnly) onOpenReferrals?.let { GradientButton("Рефералы", it) }
                    val url = state.supportLink(config)
                    if (config.supportTickets && !state.subscriptionOnly) {
                        BrandTextButton(onClick = onOpenSupport, modifier = Modifier.fillMaxWidth()) { Text(config.text("support")) }
                    } else if (url.isNotEmpty()) {
                        BrandTextButton(onClick = { onSupport(url) }, modifier = Modifier.fillMaxWidth()) { Text(config.text("support")) }
                    }
                }
                "server" -> if (hasServers) {
                    ServerPanel(
                        state, expanded, space,
                        onToggleAll = { expanded = !expanded },
                        onSelect = { node -> onSelectServer(node); expanded = false },
                        onPing = onPing, onPingOne = onPingOne,
                    )
                }
                else -> Unit // Статус показан под кнопкой.
            }
            if (needsPlan && "connect" !in config.homeBlocks) PlanOffers(state, onBuy, onTrial)
        }
    }

    LaunchedEffect(state.nodes.size, config.pingAuto) { if (config.pingAuto && state.nodes.isNotEmpty()) onPing() }
}

@Composable
private fun SubscriptionStatus(state: UiState, color: Color) {
    val updated = state.subscriptionUpdatedAt
    val text = when {
        state.refreshing -> "Обновляем…"
        updated != null -> "Обновлено " + subscriptionUpdateLabel(updated)
        else -> return
    }
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color)
}

/** По умолчанию виден только выбранный сервер, остальные раскрываются кнопкой. */
@Composable
private fun ServerPanel(
    state: UiState,
    showAll: Boolean,
    space: Boolean,
    onToggleAll: () -> Unit,
    onSelect: (ServerNode) -> Unit,
    onPing: () -> Unit,
    onPingOne: (ServerNode) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val surface = if (space) Color(0xEB081626) else colors.surfaceVariant
    val content = if (space) Color(0xFFE8F6FF) else colors.onSurface
    val muted = if (space) Color(0xFFBAA58B) else colors.onSurfaceVariant
    val ordered = ServerPing.displayOrder(state.nodes, state.pings)
    val selected = state.selectedNode
    var query by remember(showAll, state.selectedSubscriptionId) { mutableStateOf("") }
    val visible = if (showAll) ordered.filter { it.matchesSearch(query) } else (listOfNotNull(selected) + ordered.filter { it.id != selected?.id }).take(VISIBLE_SERVERS)
    CompositionLocalProvider(LocalContentColor provides content) {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(surface).border(1.dp, colors.outline.copy(alpha = 0.22f), shape).animateContentSize().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ServerRefreshButton(state, onPing)
            if (showAll) ServerSearch(query) { query = it }
            if (state.skippedNodes > 0) Text("Не поддерживается серверов: ${state.skippedNodes}", fontSize = 12.sp, color = muted, modifier = Modifier.padding(horizontal = 6.dp))
            if (visible.isEmpty()) {
                Text(if (query.isNotBlank()) "Ничего не найдено" else if (state.refreshing) "Загружаем серверы…" else "Нет доступных серверов", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(10.dp))
            }
            Column {
                for (node in visible) key(node.id) {
                    ServerRow(
                        node = node,
                        selected = node.id == state.selectedNode?.id,
                        pingKnown = state.pings.containsKey(node.id),
                        pingMs = state.pings[node.id],
                        pinging = node.id in state.pinging,
                        mutedColor = muted,
                        onSelect = onSelect,
                        onPing = onPingOne,
                    )
                }
            }
            if (ordered.size > VISIBLE_SERVERS) {
                BrandTextButton(onClick = onToggleAll, modifier = Modifier.fillMaxWidth()) {
                    Text(if (showAll) "Свернуть" else "Показать все: ${ordered.size}", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private const val VISIBLE_SERVERS = 1

/** Баннер виден, даже если системные уведомления запрещены. */
@Composable
private fun ExpiryBanner(config: RemoteConfig, state: UiState, onBuy: () -> Unit) {
    val sub = state.subscription ?: return
    if (!config.notificationsEnabled) return
    val end = parseIsoEpochSeconds(sub.endDate) ?: return
    val now = System.currentTimeMillis() / 1000
    val days = ExpiryPlanner.daysLeft(end, now)
    if (end > now && days > (config.expirySettings.daysBefore.maxOrNull() ?: 0)) return
    Card(
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onBuy),
        colors = CardDefaults.cardColors(containerColor = config.c("danger"), contentColor = config.c("onPrimary")),
    ) {
        Text(if (end <= now) "Подписка закончилась. Нажмите, чтобы продлить." else "До конца подписки дней: $days. Нажмите, чтобы продлить.", modifier = Modifier.padding(14.dp))
    }
}

@Composable
private fun CompactTrafficAndPing(state: UiState, color: Color) {
    val sub = state.subscription?.takeUnless { state.subscriptionOnly }
    val meta = state.meta
    val used = sub?.trafficUsedGb ?: meta?.takeIf { it.uploadBytes != null || it.downloadBytes != null }?.let { ((it.uploadBytes ?: 0) + (it.downloadBytes ?: 0)) / GIB }
    val total = sub?.trafficLimitGb ?: meta?.totalBytes?.let { it / GIB }
    val locale = java.util.Locale.forLanguageTag("ru")
    val traffic = when {
        used == null -> "нет данных"
        total == null -> String.format(locale, "%.1f ГБ", used)
        total <= 0.0 -> String.format(locale, "%.1f ГБ / ∞", used)
        else -> String.format(locale, "%.1f / %.0f ГБ", used, total)
    }
    val node = state.selectedNode
    val ping = when {
        node == null -> "—"
        node.id in state.pinging -> "проверяем…"
        !state.pings.containsKey(node.id) -> "ожидаем проверку"
        state.pings[node.id] == null -> "нет ответа"
        else -> "${state.pings[node.id]} мс"
    }
    val pingLabel = if (state.subscriptionOnly) "Пинг с устройства" else "Пинг"
    Text("Трафик: $traffic    $pingLabel: $ping", fontSize = 12.sp, lineHeight = 18.sp,
        color = color, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun ConnectButton(config: RemoteConfig, tunnel: TunnelState, logoUrl: String, textColor: Color, mutedColor: Color, needsPlan: Boolean, hadPlan: Boolean, onBuy: () -> Unit, onConnect: () -> Unit, onDisconnect: () -> Unit, notify: (String) -> Unit) {
    val active = tunnel is TunnelState.Connected || tunnel == TunnelState.Connecting
    val askPlan = needsPlan && !active
    // Без подписки разрешение на VPN не запрашиваем: подключаться пока нечему.
    val onClick = if (active) onDisconnect else if (askPlan) onBuy else onConnect
    val colors = MaterialTheme.colorScheme
    val title: String
    val subtitle: String
    val titleColor: androidx.compose.ui.graphics.Color
    val trial by Tunnel.engineTrial.collectAsState()
    val onEngineClick: (() -> Unit)? = if (tunnel is TunnelState.Connected && tunnel.engine in setOf("Rust","Go") && trial == null) ({
        if (!Tunnel.tryOtherEngine()) notify("При БС работает только Go.")
    }) else null
    when {
        askPlan -> {
            title = if (hadPlan) "Подписка закончилась" else "Нет активной подписки"
            subtitle = "Оформите подписку, чтобы подключиться"
            titleColor = textColor
        }
        tunnel is TunnelState.Connected -> {
            title = config.text("connected")
            subtitle = when {
                tunnel.engine in setOf("WireGuard","AmneziaWG") -> "Ядро: ${tunnel.engine}"
                trial == null -> "Ядро: Авто (${tunnel.engine})"
                trial?.endsAt == null -> "Ядро: ${tunnel.engine} · Переключаем…"
                else -> "Ядро: ${tunnel.engine} · Проба на 1 мин"
            }
            titleColor = config.c("success")
        }
        tunnel == TunnelState.Connecting -> {
            title = config.text("connecting")
            subtitle = "Устанавливаем защищённое соединение"
            titleColor = textColor
        }
        tunnel is TunnelState.Failed -> {
            title = tunnel.message
            subtitle = if (tunnel.blocksTraffic) "Трафик заблокирован. Нажмите на медведя, чтобы повторить."
                else "Нажмите на медведя, чтобы повторить"
            titleColor = config.c("danger")
        }
        else -> {
            title = config.text("connect")
            subtitle = config.text("disconnected")
            titleColor = textColor
        }
    }
    if (config.connectButton == "pill") {
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = titleColor, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text(subtitle, fontWeight = FontWeight.SemiBold, color = mutedColor, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().subtitleAction(onEngineClick))
        if (!askPlan) GradientButton(if (active) config.text("disconnect") else config.text("connect"), onClick)
    } else {
        val phase = when (tunnel) {
            is TunnelState.Connected -> OrbPhase.CONNECTED
            TunnelState.Connecting -> OrbPhase.CONNECTING
            else -> OrbPhase.IDLE
        }
        CyberOrb(phase, title, subtitle, titleColor, mutedColor, logoUrl, onClick, onSubtitleClick = onEngineClick)
    }
    if (tunnel is TunnelState.Connected && tunnel.engine == "Go" && trial == null) {
        tunnel.goReason?.let { reason ->
            Text("Почему Go?", color = mutedColor, fontSize = 13.sp,
                modifier = Modifier.clickable { notify(reason) }.padding(6.dp))
        }
    }
}
