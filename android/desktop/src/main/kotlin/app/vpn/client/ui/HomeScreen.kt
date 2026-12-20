package app.vpn.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.client.tunnel.TunnelMode
import app.vpn.client.tunnel.TunnelState
import app.vpn.core.ActiveVpnHost
import app.vpn.core.ExpiryPlanner
import app.vpn.core.RemoteConfig
import app.vpn.core.matchesSearch
import app.vpn.core.ServerNode
import app.vpn.core.ServerPing
import app.vpn.core.parseIsoEpochSeconds
@Composable
private fun Info(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
fun HomeScreen(
    config: RemoteConfig,
    state: UiState,
    tunnel: TunnelState,
    logoUrl: String,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onMode: (TunnelMode) -> Unit,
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
    onOpenUpdates: () -> Unit,
    onOpenSupport: () -> Unit,
    onOpenLink: (String) -> Unit,
    onNetworkNotice: (String) -> Unit = {},
) {
    val danger = config.c("danger")
    val space = false
    val textColor = if (space) Color.White else MaterialTheme.colorScheme.onBackground
    val mutedColor = if (space) Color(0xFFBAA58B) else MaterialTheme.colorScheme.onSurfaceVariant
    val hasSubscriptionCard = state.subscription != null && "expiry" in config.homeBlocks
    val needsPlan = !state.subscriptionOnly && state.needsPlan && state.nodes.isEmpty()
    val showServers = !(needsPlan && state.nodes.isEmpty())
    BoxWithConstraints(Modifier.fillMaxSize()) {
      HolidayScreenGarlands(tunnel is TunnelState.Connected, Modifier.matchParentSize())
      val paneWidth = (maxWidth * 0.29f).coerceAtMost(340.dp)
      CompositionLocalProvider(LocalContentColor provides textColor) {
        val compact = maxWidth < 900.dp || maxHeight < 460.dp
        val header: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    HomeHeading(config.appName, state.mode == TunnelMode.TUN &&
                        (tunnel is TunnelState.Connected || tunnel == TunnelState.Connecting), onNetworkNotice) {
                    val updated = state.subscriptionUpdatedAt
                    if (state.refreshing) {
                        Text("Обновляем…", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = mutedColor)
                    } else if (updated != null) {
                        Text(
                            "Обновлено " + subscriptionUpdateLabel(updated),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = mutedColor,
                        )
                    }
                    }
                    RemnaClientId(state, when (tunnel) {
                    is TunnelState.Connected -> (tunnel.activeHost ?: "ожидаем трафик")
                    TunnelState.Connecting -> "подключаемся…"
                    else -> state.selectedNode?.name?.takeUnless(ActiveVpnHost::isAutomatic)
                        ?: "VPN выключен"
                })
                }        }
        val account: @Composable () -> Unit = {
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
                for (block in config.homeBlocks) {
                    when (block) {
                        "status" -> Unit // Статус показан под кнопкой.
                        "connect" -> {
                            if (needsPlan) PlanOffers(state, onBuy, onTrial) else {
                                GradientButton(if (state.onlySelected) "Выбрать приложения для VPN" else BYPASS_BUTTON_TEXT, onOpenBypass, multiline = true)
                            }
                        }
                        "server" -> if (showServers) Info("Сервер") {
                            Text(state.selectedNode?.name ?: if (state.refreshing) "Загружаем…" else "Нет доступных серверов", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        "traffic" -> Info("Трафик") {
                            state.subscription?.takeUnless { state.subscriptionOnly }?.let { sub ->
                                if (sub.trafficLimitGb <= 0.0) {
                                    Text("%.1f ГБ, без лимита".format(sub.trafficUsedGb))
                                } else {
                                    Text("%.1f из %.0f ГБ".format(sub.trafficUsedGb, sub.trafficLimitGb))
                                    Spacer(Modifier.height(6.dp))
                                    LinearProgressIndicator(progress = { (sub.trafficUsedGb / sub.trafficLimitGb).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                                }
                            } ?: Text(state.meta?.takeIf { it.uploadBytes != null || it.downloadBytes != null }?.let {
                                val used = ((it.uploadBytes ?: 0) + (it.downloadBytes ?: 0)) / 1073741824.0
                                val total = it.totalBytes?.div(1073741824.0)
                                when {
                                    !state.subscriptionOnly || total == null -> "%.1f ГБ использовано".format(used)
                                    total <= 0.0 -> "%.1f ГБ, без лимита".format(used)
                                    else -> "%.1f из %.1f ГБ".format(used, total)
                                }
                            } ?: "Данные о трафике пока недоступны", fontSize = 12.sp)
                            SelectedServerPing(state)
                        }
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
                                BrandTextButton(onClick = { onOpenLink(url) }, modifier = Modifier.fillMaxWidth()) { Text(config.text("support")) }
                            }
                        }
                    }
                }
                if (needsPlan && "connect" !in config.homeBlocks) PlanOffers(state, onBuy, onTrial)
        }
        val connection: @Composable () -> Unit = {
            ConnectButton(config, state, tunnel, logoUrl, textColor, mutedColor, onBuy, onConnect, onDisconnect, compact)
            state.speed?.takeIf { tunnel is TunnelState.Connected }?.let { SpeedPulse(it) }
        }
        val serverPanel: @Composable (Modifier) -> Unit = { modifier ->
            ServerList(
                state, danger, mutedColor, config.pingAuto, onSelectServer, onPing, onPingOne,
                modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
        if (compact) {
            Column(
                Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxSize()
                    .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                header()
                connection()
                if (showServers) serverPanel(Modifier.fillMaxWidth().height(246.dp))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { account() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                header()
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(
                        Modifier.width(paneWidth).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { account() }
                    Column(
                        Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) { connection() }
                    if (showServers) serverPanel(Modifier.width(paneWidth).fillMaxHeight().padding(16.dp))
                    else Spacer(Modifier.width(paneWidth))
                }
            }
        }
      }
    }
}

/** Место под кабинет: сам он лежит поверх этой области, пока идёт загрузка здесь виден индикатор. */
@Composable
fun WebCabinetHost(path: String, parentHandle: Long, covered: Boolean, model: AppModel) {
    LaunchedEffect(path, covered) {
        if (covered) model.hideCabinet() else model.showCabinet(path, parentHandle)
    }
    DisposableEffect(Unit) {
        onDispose {
            model.hideCabinet()
            model.refresh()
        }
    }
    Box(
        Modifier.fillMaxSize().onGloballyPositioned { place ->
            val at = place.positionInWindow()
            model.placeCabinet(at.x.toInt(), at.y.toInt(), place.size.width, place.size.height)
        },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
fun ModePicker(mode: TunnelMode, hintColor: Color, onMode: (TunnelMode) -> Unit) {
    Column {
        ModeRow("Системный прокси", "Браузеры и большинство программ, без прав администратора", mode == TunnelMode.PROXY, hintColor) { onMode(TunnelMode.PROXY) }
        ModeRow("Весь трафик (TUN)", "Все программы и игры, Windows запросит подтверждение", mode == TunnelMode.TUN, hintColor) { onMode(TunnelMode.TUN) }
    }
}

@Composable
private fun ModeRow(title: String, hint: String, selected: Boolean, hintColor: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, fontSize = 14.sp)
            Text(hint, fontSize = 12.sp, color = hintColor)
        }
    }
}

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
private fun ConnectButton(config: RemoteConfig, state: UiState, tunnel: TunnelState, logoUrl: String, textColor: Color, mutedColor: Color, onBuy: () -> Unit, onConnect: () -> Unit, onDisconnect: () -> Unit, compact: Boolean) {
    val active = tunnel is TunnelState.Connected || tunnel == TunnelState.Connecting
    val askPlan = !state.subscriptionOnly && state.needsPlan && state.nodes.isEmpty() && !active
    val onClick = if (active) onDisconnect else if (askPlan) onBuy else onConnect
    val colors = MaterialTheme.colorScheme
    val title: String
    val subtitle: String
    val titleColor: androidx.compose.ui.graphics.Color
    when {
        askPlan -> {
            title = if (state.hadPlan) "Подписка закончилась" else "Нет активной подписки"
            subtitle = "Оформите подписку, чтобы подключиться"
            titleColor = textColor
        }
        tunnel is TunnelState.Connected -> {
            title = config.text("connected")
            subtitle = ""
            titleColor = config.c("success")
        }
        tunnel == TunnelState.Connecting -> {
            title = config.text("connecting")
            subtitle = "Устанавливаем защищённое соединение"
            titleColor = textColor
        }
        tunnel is TunnelState.Failed -> {
            title = tunnel.message
            subtitle = "Нажмите на медведя, чтобы повторить"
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
        if (subtitle.isNotEmpty()) Text(subtitle, fontWeight = FontWeight.SemiBold, color = mutedColor, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        if (!askPlan) GradientButton(if (active) config.text("disconnect") else config.text("connect"), onClick)
    } else {
        val phase = when (tunnel) {
            is TunnelState.Connected -> OrbPhase.CONNECTED
            TunnelState.Connecting -> OrbPhase.CONNECTING
            else -> OrbPhase.IDLE
        }
        CyberOrb(phase, title, subtitle, titleColor, mutedColor, logoUrl, onClick, orbSize = if (compact) 184 else 284, logoSize = if (compact) 136 else 224)
    }
}

@Composable
private fun ServerList(
    state: UiState,
    danger: Color,
    mutedColor: Color,
    autoPing: Boolean,
    onSelect: (ServerNode) -> Unit,
    onPing: () -> Unit,
    onPingOne: (ServerNode) -> Unit,
    modifier: Modifier,
) {
    LaunchedEffect(state.nodes.size, autoPing) { if (autoPing && state.nodes.isNotEmpty()) onPing() }
    Column(modifier.padding(16.dp)) {
        Text("Серверы", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        ServerRefreshButton(state, onPing, Modifier.padding(vertical = 8.dp))
        if (state.skippedNodes > 0) Text("Не поддерживается серверов: ${state.skippedNodes}", fontSize = 12.sp, color = mutedColor)
        var query by remember(state.selectedSubscriptionId) { mutableStateOf("") }
        if (state.nodes.size > 1 || query.isNotEmpty()) ServerSearch(query) { query = it }
        val nodes = ServerPing.displayOrder(state.nodes, state.pings).filter { it.matchesSearch(query) }
        if (nodes.isEmpty() && query.isNotBlank()) Text("Ничего не найдено")
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(nodes, key = { it.id }) { node ->
                ServerRow(
                        node = node,
                        selected = node.id == state.selectedNode?.id,
                        pingKnown = state.pings.containsKey(node.id),
                        pingMs = state.pings[node.id],
                        pinging = node.id in state.pinging,
                        mutedColor = mutedColor,
                        onSelect = onSelect,
                        onPing = onPingOne,
                    )
            }
        }
    }
}
