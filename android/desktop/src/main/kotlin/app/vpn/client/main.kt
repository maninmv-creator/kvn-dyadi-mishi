package app.vpn.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import app.vpn.client.tunnel.TunnelState
import app.vpn.client.ui.AppModel
import app.vpn.client.ui.BrandBackground
import app.vpn.client.ui.BrandTheme
import app.vpn.client.ui.BypassScreen
import app.vpn.client.ui.IosTabBar
import app.vpn.client.ui.NewsScreen
import app.vpn.client.ui.SplashOverlay
import app.vpn.client.ui.TabIcons
import app.vpn.client.ui.TabItem
import app.vpn.client.ui.CabinetScreen
import app.vpn.client.ui.HomeScreen
import app.vpn.client.ui.LoginScreen
import app.vpn.client.ui.MoreScreen
import app.vpn.client.ui.MandatoryUpdateScreen
import app.vpn.client.ui.CyberBackdrop
import app.vpn.client.ui.CyberTheme
import app.vpn.client.ui.CyberToastHost
import app.vpn.client.ui.SupportScreen
import app.vpn.client.ui.UpdatesScreen
import app.vpn.client.ui.WebCabinetHost
import java.awt.Desktop
import java.net.URI
import javax.imageio.ImageIO

/** Открываем только https и tg: адреса приходят с сервера. */
private fun openExternal(url: String) {
    val uri = runCatching { URI(url) }.getOrNull() ?: return
    if (uri.scheme != "https" && uri.scheme != "tg") return
    runCatching { Desktop.getDesktop().browse(uri) }
}

fun main(args: Array<String>) {
    NativeRuntime.configureIpc()
    if (args.contentEquals(arrayOf("--startup-check"))) StartupCheck.main(args)
    else desktopApplication(args.any { it == "--startup" || it == "--background" })
}

private fun desktopApplication(autoConnect: Boolean) = application {
    val tray = rememberTrayState()
    val model = remember { AppModel({ title, text -> tray.sendNotification(Notification(title, text)) }, ::openExternal, autoConnectOnStartup = autoConnect) }
    val icon = remember { BitmapPainter(ImageIO.read(checkNotNull(AppModel::class.java.getResource("/icon.png"))).toComposeImageBitmap()) }
    var visible by remember { mutableStateOf(true) }

    val config by model.config.collectAsState()
    val state by model.state.collectAsState()
    val loggedIn by model.loggedIn.collectAsState()
    val tunnel by model.tunnel.collectAsState()

    LaunchedEffect(tunnel) {
        if (!visible && tunnel is TunnelState.Failed) tray.sendNotification(Notification("VPN не подключён", (tunnel as TunnelState.Failed).message))
    }
    Tray(
        icon = icon,
        state = tray,
        tooltip = config.appName + if (tunnel is TunnelState.Connected) " — VPN подключён" else " — VPN отключён",
        onAction = { visible = true },
        menu = {
            Item("Открыть", onClick = { visible = true })
            Item(if (tunnel is TunnelState.Connected) "Отключить VPN" else "Подключить VPN", onClick = { if (tunnel is TunnelState.Connected) model.disconnect() else model.connect() })
            Item("Выйти", onClick = { model.disconnect(); exitApplication() })
        },
    )

    Window(
        // Пока VPN включён, закрытие окна только сворачивает приложение в трей.
        onCloseRequest = { visible = false },
        visible = visible,
        title = config.appName,
        icon = icon,
        state = rememberWindowState(size = DpSize(860.dp, 680.dp)),
    ) {
        androidx.compose.runtime.DisposableEffect(window, loggedIn) {
            val listener = object : java.awt.event.WindowAdapter() {
                override fun windowGainedFocus(event: java.awt.event.WindowEvent) { if (loggedIn) model.refreshCabinet() }
            }
            window.addWindowFocusListener(listener)
            onDispose { window.removeWindowFocusListener(listener) }
        }
        val snackbar = remember { SnackbarHostState() }
        var tab by remember { mutableIntStateOf(0) }
        var splash by remember { mutableStateOf(true) }
        var showBypassIntro by remember { mutableStateOf(model.store.get("bypass_intro_seen_v1") != "true") }
        var dismissedUpdate by remember { mutableStateOf(-1L) }
        var cabinetPath by remember { mutableStateOf("/cabinet/dashboard") }
        val logoUrl = model.logoUrl
        val nativeCabinet = tab == 1 && cabinetPath in listOf("/cabinet/dashboard", "/cabinet/tariffs", "/cabinet/wallet")
        var telegramReminderDismissed by remember(loggedIn) { mutableStateOf(false) }


        LaunchedEffect(tab, loggedIn, visible, state.selectedNode?.id) {
            if (tab == 0 && loggedIn && visible) while (true) {
                model.state.value.selectedNode?.let(model::pingOne)
                kotlinx.coroutines.delay(30_000)
            }
        }
        LaunchedEffect(state.openHome) {
            if (state.openHome) {
                model.consumeOpenHome()
                tab = 0
                visible = true
                window.toFront()
                model.refresh()
            }
        }
        LaunchedEffect(state.message) {
            state.message?.let {
                model.consumeMessage()
                snackbar.showSnackbar(it)
            }
        }
        LaunchedEffect(state.paymentUrl) {
            state.paymentUrl?.let {
                model.consumePaymentUrl()
                openExternal(it)
            }
        }

        BrandTheme(config) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when {
                    state.configFailed -> Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Не удалось загрузить настройки приложения. Проверьте интернет.")
                        Button(onClick = model::loadConfig) { Text("Повторить") }
                    }
                    !state.configReady -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    else -> BrandBackground(model.backgroundUrl, config.backgroundDim) {
                        val cyber = config.backgroundUrl.isEmpty()
                        if (cyber && tab != 6) CyberBackdrop(tunnel is TunnelState.Connected, anchored = tab == 0 || tab == 4 || !loggedIn)
                        CyberTheme(cyber) {
                        Scaffold(
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                        bottomBar = {
                            if (loggedIn) {
                                IosTabBar(
                                    items = buildList {
                                        add(TabItem("Главная", TabIcons.Home))
                                        add(TabItem("Кабинет", TabIcons.Cabinet))
                                        add(TabItem("Новости", TabIcons.News))
                                        add(TabItem("Профиль", TabIcons.Account))
                                        add(TabItem("Ещё", TabIcons.More, badge = state.update != null))
                                    },
                                    selected = when {
                                        tab == 8 -> 0
                                        tab > 4 -> 4
                                        else -> tab
                                    },
                                    onSelect = { index ->
                                        if (index == 1) cabinetPath = "/cabinet/dashboard"
                                        if (index == 3) cabinetPath = "/cabinet/profile"
                                        tab = index
                                    },
                                )
                            }
                        },
                    ) { padding ->
                        Box(Modifier.padding(padding)) {
                            when {
                                tab == 6 -> BypassScreen(state, model::toggleBypass, model::refreshRunningApps) { tab = 0 }
                                !loggedIn -> LoginScreen(
                                    config, state, logoUrl,
                                    onEmail = model::loginEmail,
                                    onRegister = model::register,
                                    onTelegram = { model.loginTelegram(::openExternal) },
                                    onCancelTelegram = model::cancelTelegram,
                                    onKey = model::loginKey,
                                )
                                tab == 0 -> HomeScreen(
                                    config, state, tunnel, logoUrl,
                                    onConnect = model::connect,
                                    onDisconnect = model::disconnect,
                                    onMode = model::setMode,
                                    onOpenBypass = { tab = 6 },
                                    onSelectServer = model::selectNode,
                                    onPing = model::pingAll,
                                    onPingOne = model::pingOne,
                                    onFastest = model::selectFastest,
                                    onBuy = {
                                        cabinetPath = "/cabinet/tariffs"
                                        tab = 1
                                    },
                                    onOpenUpdates = { tab = 5 },
                                    onTrial = model::activateTrial,
                                    onOpenRoulette = if (model.usesWebCabinet) ({ cabinetPath = "/cabinet/roulette"; tab = 1 }) else null,
                                    onOpenOptions = if (config.botType == "stealthnet") ({ tab = 8 }) else null,
                                    onCopyConnection = { url -> java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(url), null) },
                                    onShareConnection = { url -> openExternal("https://t.me/share/url?url=" + java.net.URLEncoder.encode(url, Charsets.UTF_8)) },
                                    onOpenReferrals = if (model.usesWebCabinet) ({ cabinetPath = "/cabinet/referral"; tab = 1 }) else null,
                                    onClearDevices = model::clearDevices,
                                    onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                    onOpenSupport = { tab = 7 },
                                    onOpenLink = ::openExternal,
                                )
                                tab == 3 && config.botType == "stealthnet" -> app.vpn.client.ui.NativeProfileScreen(
                                    state, model::refreshCabinet, model::linkTelegram, model::linkEmail, model::changePassword,
                                    onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                    onLogout = { model.logout(); tab = 0 }, onBack = { tab = 0 },
                                )
                                tab == 8 -> app.vpn.client.ui.NativeOptionsScreen(
                                    state, model::refreshCabinet, model::selectSubscription, model::buyExtraOption,
                                    onBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 }, onBack = { tab = 0 },
                                )
                                tab == 4 -> MoreScreen(
                                    config,
                                    legal = state.legal,
                                    versionLabel = "Версия ${BuildInfo.VERSION_NAME}",
                                    updateBadge = if (state.update != null) "Новая версия" else null,
                                    onOpenUpdates = { tab = 5 },
                                    onOpenLink = ::openExternal,
                                    onLogout = {
                                        model.logout()
                                        tab = 0
                                    },
                                    onOpenBypass = { tab = 6 },
                                    autoStartEnabled = state.autoStartEnabled,
                                    onAutoStartChange = model::setAutoStart,
                                    trafficSettings = { app.vpn.client.ui.ModePicker(state.mode, MaterialTheme.colorScheme.onSurfaceVariant, model::setMode) },
                                )
                                tab == 5 -> UpdatesScreen(
                                    state,
                                    versionName = BuildInfo.VERSION_NAME,
                                    onCheck = model::checkUpdate,
                                    onInstall = { model.installUpdate { exitApplication() } },
                                    installHint = "Приложение закроется, Windows попросит подтвердить установку, затем новая версия откроется сама.",
                                )
                                tab == 2 -> NewsScreen(
                                    state,
                                    onLoad = model::loadNews,
                                    onOpen = model::openNews,
                                    onClose = model::closeNews,
                                    onOpenLink = ::openExternal,
                                )
                                tab == 7 && config.supportTickets -> SupportScreen(
                                    state,
                                    supportUrl = config.supportUrl.ifEmpty { state.meta?.supportUrl.orEmpty() },
                                    onLoad = model::loadTickets,
                                    onOpen = { model.openTicket(it) },
                                    onRefreshOpen = { model.openTicket(it, quiet = true) },
                                    onClose = model::closeTicket,
                                    onCreate = model::createTicket,
                                    onSend = model::sendTicketMessage,
                                    onOpenLink = ::openExternal,
                                )
                                model.usesWebCabinet && !nativeCabinet -> WebCabinetHost(cabinetPath, window.windowHandle, !visible || state.update?.mandatory == true, model)
                                else -> CabinetScreen(
                                    state,
                                    onSelectSubscription = model::selectSubscription,
                                    onBuy = model::buy,
                                    onTopUp = model::topUp,
                                    onPromo = model::activatePromo,
                                    onTrial = model::activateTrial,
                                    onLogout = {
                                        model.logout()
                                        tab = 0
                                    },
                                    onLoadDevices = model::loadDevices,
                                    onDeleteDevice = model::deleteDevice,
                                    onBuyDevices = model::buyDevices,
                                    initialSection = if (cabinetPath == "/cabinet/wallet") 2 else 1,
                                    onRefresh = model::refreshCabinet,
                                    onOpenFullCabinet = { cabinetPath = "/cabinet/dashboard?full=1"; tab = 1 },
                                )
                            }
                        }
                    }
                    }
                    CyberToastHost(snackbar, Modifier.align(Alignment.TopCenter))
                    }
                }
            }
            state.update?.takeIf { it.mandatory }?.let { update ->
                MandatoryUpdateScreen(update, state) { model.installUpdate { exitApplication() } }
            }
            val showTelegramReminder = visible && !splash && loggedIn && state.telegramLinked == false && !telegramReminderDismissed && !showBypassIntro && state.update?.mandatory != true
            if (showTelegramReminder) app.vpn.client.ui.TelegramLinkDialog(
                onLink = { telegramReminderDismissed = true; model.linkTelegram() },
                onLater = { telegramReminderDismissed = true },
            )
            val readyUpdate = state.update?.takeIf { !it.mandatory && it.versionCode != dismissedUpdate && state.updateFile?.exists() == true && state.updateProgress == null }
            if (visible && !splash && !showBypassIntro && !showTelegramReminder && readyUpdate != null) androidx.compose.material3.AlertDialog(
                onDismissRequest = { dismissedUpdate = readyUpdate.versionCode },
                title = { Text("Обновление ${readyUpdate.versionName} готово") },
                text = { Text("Новая версия уже скачана. Установить и перезапустить приложение?") },
                confirmButton = { androidx.compose.material3.TextButton(onClick = { dismissedUpdate = readyUpdate.versionCode; model.installUpdate { exitApplication() } }) { Text("Установить") } },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { dismissedUpdate = readyUpdate.versionCode }) { Text("Позже") } },
            )
            if (visible && !splash && state.configReady && state.update?.mandatory != true && showBypassIntro) app.vpn.client.ui.BypassIntroDialog(
                onConfigure = { model.store.put("bypass_intro_seen_v1", "true"); showBypassIntro = false; tab = 6 },
                onLater = { model.store.put("bypass_intro_seen_v1", "true"); showBypassIntro = false },
            )
            if (visible && splash) SplashOverlay(config.appName, MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primary) { splash = false }
        }
    }
}
