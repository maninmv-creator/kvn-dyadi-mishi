package app.vpn.client

import androidx.compose.ui.window.WindowPlacement
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.vpn.client.tunnel.TunnelState
import app.vpn.client.ui.AppModel
import app.vpn.client.ui.BrandBackground
import app.vpn.client.ui.rwAppearance
import app.vpn.client.ui.BrandTheme
import app.vpn.client.ui.BypassScreen
import app.vpn.client.ui.ClientTabBar
import app.vpn.client.ui.NewsScreen
import app.vpn.client.ui.SplashOverlay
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
import app.vpn.client.ui.UpdateDownloadState
import java.awt.Desktop
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.FileDialog
import java.io.File
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.net.URI
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Открываем только https и tg: адреса приходят с сервера. */
private fun openExternal(url: String) {
    val uri = runCatching { URI(url) }.getOrNull() ?: return
    if (uri.scheme != "https" && uri.scheme != "tg") return
    app.vpn.client.platform.DesktopPlatform.openUrl(url)
}

fun main(args: Array<String>) {
    NativeRuntime.configureIpc()
    if (args.contentEquals(arrayOf("--startup-check"))) StartupCheck.main(args)
    else desktopApplication(args.any { it == "--startup" || it == "--background" })
}

private fun desktopApplication(autoConnect: Boolean) = application {
    val iconImage = remember { ImageIO.read(checkNotNull(AppModel::class.java.getResource("/icon.png"))) }
    val icon = remember { BitmapPainter(iconImage.toComposeImageBitmap()) }
    val trayIcon = remember { if (SystemTray.isSupported()) TrayIcon(iconImage).apply { isImageAutoSize = true } else null }
    fun notifyTray(title: String, text: String) {
        EventQueue.invokeLater { trayIcon?.displayMessage(title, text, TrayIcon.MessageType.INFO) }
    }
    val model = remember { AppModel(::notifyTray, ::openExternal, autoConnectOnStartup = autoConnect) }
    var visible by remember { mutableStateOf(true) }
    SideEffect { model.newsWindowVisible = visible }
    var restoreRequest by remember { mutableIntStateOf(0) }
    val windowState = rememberWindowState(
        placement = if (model.store.get("desktop_fullscreen") == "true") WindowPlacement.Fullscreen else WindowPlacement.Floating,
        size = DpSize(
            (model.store.get("desktop_window_width")?.toIntOrNull() ?: 1080).coerceIn(420, 7680).dp,
            (model.store.get("desktop_window_height")?.toIntOrNull() ?: 720).coerceIn(500, 4320).dp,
        ),
    )
    fun saveWindowSize(size: DpSize) {
        model.store.put("desktop_window_width", size.width.value.toInt().coerceAtLeast(420).toString())
        model.store.put("desktop_window_height", size.height.value.toInt().coerceAtLeast(500).toString())
    }
    fun toggleFullscreen() {
        val fullscreen = windowState.placement != WindowPlacement.Fullscreen
        if (windowState.placement == WindowPlacement.Floating) saveWindowSize(windowState.size)
        windowState.placement = if (fullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating
        model.store.put("desktop_fullscreen", fullscreen.toString())
    }
    fun restoreWindow() {
        if (!visible) model.onReopen()
        windowState.isMinimized = false
        visible = true
        restoreRequest++
    }
    LaunchedEffect(windowState) {
        snapshotFlow { windowState.size.takeIf { windowState.placement == WindowPlacement.Floating && !windowState.isMinimized } }
            .collectLatest { size ->
                if (size != null) {
                    delay(350)
                    saveWindowSize(size)
                }
            }
    }

    val remoteConfig by model.config.collectAsState()
            var darkAppearance by remember { mutableStateOf(model.store.get("appearance_dark_v3") != "false") }
            val config = remember(remoteConfig, darkAppearance) { rwAppearance(remoteConfig, darkAppearance) }
    val state by model.state.collectAsState()
    val updateDownload = UpdateDownloadState(state.updateProgress, state.updateFile?.exists() == true, state.updateError)
    val loggedIn by model.loggedIn.collectAsState()
    val tunnel by model.tunnel.collectAsState()

    LaunchedEffect(tunnel) {
        if (!visible && tunnel is TunnelState.Failed) notifyTray("VPN не подключён", (tunnel as TunnelState.Failed).message)
    }
    val locations = remember { trayIcon?.let { java.awt.Menu("Серверы") } }
    var shortcutAvailable by remember { mutableStateOf(true) }
    fun toggleVpn() {
        when {
            model.tunnel.value is TunnelState.Connected || model.tunnel.value is TunnelState.Connecting -> model.disconnect()
            !model.loggedIn.value || model.state.value.update?.mandatory == true || model.state.value.selectedNode == null -> restoreWindow()
            else -> model.connect()
        }
    }
    DisposableEffect(model) {
        val shortcut = VpnHotkey(::toggleVpn) { shortcutAvailable = false }
        onDispose { shortcut.close() }
    }
    val vpnMenuItem = remember { if (trayIcon != null) MenuItem() else null }
    var trayAvailable by remember { mutableStateOf(false) }
    fun closeWindow() {
        if (windowState.placement == WindowPlacement.Floating && !windowState.isMinimized) saveWindowSize(windowState.size)
        if (trayAvailable) visible = false
        else {
            model.disconnect()
            exitApplication()
        }
    }
    DisposableEffect(trayIcon) {
        if (trayIcon != null && vpnMenuItem != null) {
            val systemTray = SystemTray.getSystemTray()
            trayIcon.popupMenu = PopupMenu().apply {
                add(MenuItem("Открыть").apply { addActionListener { restoreWindow() } })
                add(vpnMenuItem.apply {
                    addActionListener { toggleVpn() }
                })
                locations?.let { add(it) }
                add(MenuItem("Выйти").apply { addActionListener { model.disconnect(); exitApplication() } })
            }
            val mouseListener = object : MouseAdapter() {
                override fun mouseClicked(event: MouseEvent) {
                    if (event.button != MouseEvent.BUTTON1) return
                    if (visible && !windowState.isMinimized) closeWindow() else restoreWindow()
                }
            }
            trayIcon.addMouseListener(mouseListener)
            trayAvailable = runCatching { systemTray.add(trayIcon) }.isSuccess
            onDispose {
                systemTray.remove(trayIcon)
                trayIcon.removeMouseListener(mouseListener)
            }
        } else {
            onDispose {}
        }
    }
    LaunchedEffect(locations, loggedIn, state.nodes, state.selectedNode?.id, state.pings, state.update?.mandatory) {
        if (locations != null) {
            locations.removeAll()
            locations.isEnabled = loggedIn && state.update?.mandatory != true && state.nodes.isNotEmpty()
            if (locations.isEnabled) state.nodes.chunked(15).forEachIndexed { index, nodes ->
                val group = if (state.nodes.size <= 15) locations else java.awt.Menu("${index * 15 + 1}–${index * 15 + nodes.size}").also { locations.add(it) }
                for (node in nodes) {
                    val ping = state.pings[node.id]?.let { " · $it мс" } ?: if (node.id in state.pings) " · нет ответа" else ""
                    val mark = if (state.selectedNode?.id == node.id) "✓ " else ""
                    group.add(java.awt.Menu(mark + node.name.take(65) + ping).apply {
                        fun current() = model.state.value.nodes.firstOrNull { it == node && model.loggedIn.value && model.state.value.update?.mandatory != true }
                        add(MenuItem("Выбрать").apply { addActionListener { current()?.let(model::selectNode) } })
                        add(MenuItem("Проверить пинг").apply { addActionListener { current()?.let(model::pingOne) } })
                    })
                }
            }
        }
    }
    SideEffect {
        val connected = tunnel is TunnelState.Connected
        trayIcon?.toolTip = config.appName + if (connected) " — VPN подключён" else " — VPN отключён"
        vpnMenuItem?.label = (if (connected || tunnel is TunnelState.Connecting) "Отключить VPN" else "Подключить VPN") +
            if (shortcutAvailable) "    Ctrl+Alt+V" else ""
    }

    Window(
        // Закрытие окна скрывает его в трей и не прерывает VPN.
        onCloseRequest = ::closeWindow,
        visible = visible,
        title = config.appName,
        icon = icon,
        state = windowState,
        resizable = true,
        onPreviewKeyEvent = { event ->
            if (event.key == Key.F11 && event.type == KeyEventType.KeyUp) {
                toggleFullscreen()
                true
            } else false
        },
    ) {
        val qrScope = rememberCoroutineScope()
        fun scanQrFile(onResult: (String) -> Unit) {
            val dialog = FileDialog(window, "Выберите изображение с QR-кодом", FileDialog.LOAD)
            try {
                dialog.isVisible = true
                val name = dialog.file ?: return
                val file = File(dialog.directory, name)
                qrScope.launch {
                    onResult(withContext(Dispatchers.IO) { readQrImage(file) }.orEmpty())
                }
            } finally { dialog.dispose() }
        }
        fun restoreNativeWindow() {
            if (!visible || !window.isVisible) return
            window.isMinimized = false
            windowState.isMinimized = false
            window.toFront()
            window.requestFocus()
        }
        DisposableEffect(window) {
            window.minimumSize = Dimension(420, 500)
            val listener = object : ComponentAdapter() {
                override fun componentShown(event: ComponentEvent) { restoreNativeWindow() }
            }
            window.addComponentListener(listener)
            onDispose { window.removeComponentListener(listener) }
        }
        LaunchedEffect(visible, restoreRequest) {
            if (visible && restoreRequest > 0) EventQueue.invokeLater { restoreNativeWindow() }
        }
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
        val keyOnly = state.subscriptionOnly
        var dismissedUpdate by remember { mutableStateOf(-1L) }
        var cabinetPath by remember { mutableStateOf("/cabinet/dashboard") }
        val logoUrl = model.logoUrl
        fun openAppLink(url: String) {
            val uri = runCatching { java.net.URI(url) }.getOrNull()
            val host = runCatching { java.net.URI(config.cabinetBaseUrl).host }.getOrNull()
            if (!keyOnly && uri != null && host != null && uri.host == host && (uri.path.orEmpty().startsWith("/cabinet") || uri.path.orEmpty() in listOf("", "/"))) model.requestNativePage(uri.path.orEmpty())
            else openExternal(url)
        }
        var loginDetailsDismissed by remember(loggedIn, state.profile?.id) { mutableStateOf(false) }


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
                restoreWindow()
                window.toFront()
                model.refresh()
            }
        }
        LaunchedEffect(state.openNativePage) {
    state.openNativePage?.let { path ->
        model.consumeNativePage()
        if (!keyOnly) when {
            path.contains("roulette") -> tab = 9
            path.contains("referral") -> tab = 10
            path.contains("profile") -> tab = 3
            path.contains("option") -> tab = 8
            path.contains("wallet") || path.contains("balance") -> { cabinetPath = "/cabinet/wallet"; tab = 1 }
            else -> { cabinetPath = "/cabinet/tariffs"; tab = 1 }
        }
    }
}
        if (!keyOnly) app.vpn.client.ui.RwActionDialogs(state, model::confirmRwAction, model::cancelRwConfirmation, model::confirmRwEmail)
        LaunchedEffect(state.message) {
            state.message?.let {
                snackbar.showSnackbar(it)
                model.consumeMessage()
            }
        }
        LaunchedEffect(state.paymentUrl) {
            state.paymentUrl?.let {
                model.consumePaymentUrl()
                if (!keyOnly) openExternal(it)
            }
        }

        var festive by remember { mutableStateOf(model.store.get("festive") != "false") }
        BrandTheme(config, darkAppearance, { darkAppearance = !darkAppearance; model.store.put("appearance_dark_v3", darkAppearance.toString()) }, festive, { festive = it; model.store.put("festive", it.toString()) }) {
            Box(Modifier.fillMaxSize()) {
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
                        val cyber = false // RW appearance uses opaque, theme-aware surfaces.
                        if (cyber && tab != 6) CyberBackdrop(tunnel is TunnelState.Connected, anchored = tab == 0 || tab == 4 || !loggedIn)
                        CyberTheme(cyber) {
                        Scaffold(
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                        topBar = {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                                val fullscreen = windowState.placement == WindowPlacement.Fullscreen
                                TextButton(onClick = ::toggleFullscreen) {
                                    Text(if (fullscreen) "В окно (F11)" else "Во весь экран (F11)")
                                }
                                if (fullscreen) TextButton(onClick = ::closeWindow) { Text("Закрыть") }
                            }
                        },
                        bottomBar = {
                            if (loggedIn) {
                                ClientTabBar(keyOnly, tab, state.update != null) { tab = it }
                            }
                        },
                    ) { padding ->
                        BoxWithConstraints(
                            Modifier.fillMaxSize().padding(padding),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Box(
                                Modifier.width(minOf(maxWidth, 1280.dp)).fillMaxHeight(),
                            ) {
                            when {
                                tab == 6 -> BypassScreen(state, model::toggleBypass, model::refreshRunningApps, model::setOnlySelected) { tab = 0 }
                                tab == 11 && !loggedIn -> app.vpn.client.ui.ReceiveTvSubscription(
                                    onReceived = { url -> tab = 0; model.loginKey(url) }, onBack = { tab = 0 },
                                )
                                !loggedIn -> LoginScreen(
                                    config, state,
                                    onEmail = model::loginEmail,
                                    onRegister = model::register,
                                    onRequestPasswordReset = model::requestPasswordReset,
                                    onResetPassword = model::resetPassword,
                                    onClosePasswordReset = model::closePasswordReset,
                                    onVerifyRegistration = model::verifyRegistration,
                                    onTelegram = { model.loginTelegram(::openAppLink) },
                                    onCancelTelegram = model::cancelTelegram,
                                    onKey = model::loginKey,
                                    onScanQr = ::scanQrFile,
                                    onReceiveTv = { tab = 11 },
                                )
                                tab == 11 -> app.vpn.client.ui.TvTransferScreen(
                                    state.subscription?.subscriptionUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }, config.appName, ::scanQrFile,
                                    { url -> tab = 0; model.loginKey(url) }, { tab = 4 },
                                )
                                (tab == 0 || (keyOnly && tab !in listOf(4, 5, 6, 11))) -> HomeScreen(
                                    config, state, tunnel, logoUrl,
                                    onConnect = model::connect,
                                    onDisconnect = model::disconnect,
                                    onMode = model::setMode,
                                    onOpenBypass = { tab = 6 },
                                    onSelectServer = model::selectNode,
                                    onPing = model::checkServers,
                                    onPingOne = model::pingOne,
                                    onBuy = {
                                        cabinetPath = "/cabinet/tariffs"
                                        if (!keyOnly) tab = 1
                                    },
                                    onOpenUpdates = { tab = 5 },
                                    onTrial = model::activateTrial,
                                    onOpenRoulette = if (config.botType == "stealthnet") ({ tab = 9 }) else null,
                                    onOpenOptions = if (config.botType == "stealthnet") ({ tab = 8 }) else null,
                                    onCopyConnection = { url -> java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(url), null) },
                                    onShareConnection = { url -> openExternal("https://t.me/share/url?url=" + java.net.URLEncoder.encode(url, Charsets.UTF_8)) },
                                    onOpenReferrals = if (config.botType == "stealthnet") ({ tab = 10 }) else null,
                                    onClearDevices = model::clearDevices,
                                        onLoadDevices = model::loadDevices,
                                        onDeleteDevice = model::deleteDevice,
                                        onBuyDevices = model::buyDevices,
                                    onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                    onOpenSupport = { tab = 7 },
                                    onOpenLink = ::openAppLink,
                                    onNetworkNotice = model::show,
                                )
                                tab == 9 -> app.vpn.client.ui.NativeRouletteScreen(state, { model.loadCommunity(true) }, model::spinRoulette, { tab = 0 })
                                tab == 10 -> app.vpn.client.ui.NativeReferralsScreen(
                                    state, { model.loadCommunity(false) },
                                    { url -> java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(url), null) },
                                    { url -> openExternal("https://t.me/share/url?url=" + java.net.URLEncoder.encode(url, Charsets.UTF_8)) },
                                    { tab = 0 },
                                )
                                tab == 3 && config.botType == "stealthnet" -> app.vpn.client.ui.NativeProfileScreen(
                                    state, model.profileApi, model::refreshCabinet, model::linkTelegram, model::changePassword,
                                    onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                    onOpenPlans = { cabinetPath = "/cabinet/tariffs"; tab = 1 },
                                    onOpenFriends = { tab = 10 },
                                    onOpenSupport = { tab = 7 },
                                    onOpenLink = ::openExternal,
                                    onLogout = { model.logout(); tab = 0 }, onBack = { tab = 0 },
                                )
                                tab == 8 -> app.vpn.client.ui.NativeOptionsScreen(
                                    state, model::refreshCabinet, model::selectSubscription, model::buyExtraOption,
                                    onBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 }, onBack = { tab = 0 },
                                )
                                tab == 4 -> MoreScreen(
                                    config,
                                    versionLabel = "Версия ${BuildInfo.VERSION_NAME}",
                                    updateBadge = if (state.update != null) "Новая версия" else null,
                                    onOpenUpdates = { tab = 5 },
                                    onOpenAndroidTv = { tab = 11 },
                                    subscriptionOnly = keyOnly,
                                    onOpenCabinetBrowser = if (keyOnly) null else ({
                                        val base = runCatching { java.net.URI(config.cabinetBaseUrl) }.getOrNull()
                                        if (base?.scheme == "https" && base.host != null) openExternal(java.net.URI("https", base.authority, if (base.host == "unclemisha.ru") "/cabinet" else "/cabinet/dashboard", null, null).toASCIIString())
                                    }),
                                    onOpenLink = ::openAppLink,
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
                                    installHint = if (app.vpn.client.platform.DesktopPlatform.isWindows)
                                        "Приложение закроется, Windows попросит подтвердить установку, затем новая версия откроется сама."
                                    else "Автоматическая установка обновлений доступна только в Windows. Скачайте новую версию с сайта и установите её поверх текущей.",
                                    download = updateDownload,
                                )
                                tab == 2 -> NewsScreen(
                                    state,
                                    onLoad = model::loadNews,
                                    onOpen = model::openNews,
                                    onClose = model::closeNews,
                                    onOpenLink = ::openAppLink,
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
                                    onOpenLink = ::openAppLink,
                                )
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
                                )
                            }
                            }
                        }
                    }
                    }
                    CyberToastHost(snackbar, Modifier.align(Alignment.TopCenter))
                    }
                }
            }
            state.update?.takeIf { it.mandatory }?.let { update ->
                MandatoryUpdateScreen(update, updateDownload) { model.installUpdate { exitApplication() } }
            }
            val missingLogin = state.profile?.takeIf { it.needsLoginDetails }
            val showLoginDetails = visible && !splash && loggedIn && !showBypassIntro && state.update?.mandatory != true &&
                missingLogin != null && !loginDetailsDismissed && tab != 3
            if (showLoginDetails && missingLogin != null) app.vpn.client.ui.LoginDetailsReminder(
                profile = missingLogin,
                onOpenProfile = { loginDetailsDismissed = true; tab = 3 },
                onLater = { loginDetailsDismissed = true },
            )
                if (visible && loggedIn && !splash && !state.deviceLimitDismissed && state.deviceLimitSubscription?.id != null &&
                    state.deviceLimitSubscription?.id == state.selectedSubscriptionId) {
                    app.vpn.client.ui.DeviceLimitDialog(state.busy, model::dismissDeviceLimit, if (keyOnly) null else model::clearDevices)
                }
            val readyUpdate = state.update?.takeIf { !it.mandatory && it.versionCode != dismissedUpdate && state.updateFile?.exists() == true && state.updateProgress == null }
            if (visible && !splash && !showBypassIntro && !showLoginDetails && readyUpdate != null) androidx.compose.material3.AlertDialog(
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
            if (visible && loggedIn && !splash && !showBypassIntro && !showLoginDetails && readyUpdate == null && state.update?.mandatory != true) {
                state.newsAlerts.firstOrNull()?.takeUnless { keyOnly }?.let { news ->
                    app.vpn.client.ui.NewsAlertDialog(news, model::dismissNewsAlert) {
                        model.dismissNewsAlert()
                        model.openNews(news)
                        if (!keyOnly) tab = 2
                    }
                }
            }
            if (visible && splash) SplashOverlay(config.appName, MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primary) { splash = false }
            }

        }
    }
}
