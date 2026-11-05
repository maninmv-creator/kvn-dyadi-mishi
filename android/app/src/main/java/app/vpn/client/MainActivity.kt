package app.vpn.client

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vpn.client.ui.BrandBackground
import app.vpn.client.ui.BrandTheme
import app.vpn.client.ui.BypassScreen
import app.vpn.client.ui.IosTabBar
import app.vpn.client.ui.WebCabinet
import app.vpn.client.vpn.TunnelState
import app.vpn.client.ui.WebCabinetError
import app.vpn.client.ui.WebCabinetScreen
import app.vpn.client.ui.NewsScreen
import app.vpn.client.ui.CyberBackdrop
import app.vpn.client.ui.CyberTheme
import app.vpn.client.ui.CyberToastHost
import app.vpn.client.ui.SplashOverlay
import app.vpn.client.ui.TabIcons
import app.vpn.client.ui.TabItem
import app.vpn.client.ui.CabinetScreen
import app.vpn.client.ui.HomeScreen
import app.vpn.client.ui.LoginScreen
import app.vpn.client.ui.MainViewModel
import app.vpn.client.ui.MoreScreen
import app.vpn.client.ui.MandatoryUpdateScreen
import app.vpn.client.ui.UpdatesScreen
import app.vpn.client.ui.SupportScreen
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) vm.connect()
        else Toast.makeText(this, "Без разрешения VPN подключиться нельзя", Toast.LENGTH_LONG).show()
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun requestConnect() {
        val prepare = VpnService.prepare(this)
        if (prepare != null) vpnPermission.launch(prepare) else vm.connect()
    }

    private fun requestQuickTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
                    android.content.ComponentName(this, app.vpn.client.vpn.VpnTileService::class.java),
                    "Дядя Миша VPN",
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notification),
                    mainExecutor,
                ) { result ->
                    val message = when (result) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "VPN добавлен в шторку"
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Плитка VPN уже добавлена"
                        else -> "Плитку можно добавить вручную: шторка → Изменить → Дядя Миша VPN"
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Откройте шторку → Изменить и добавьте «Дядя Миша VPN»", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "Проведите сверху вниз два раза → Изменить → перетащите «Дядя Миша VPN» к активным кнопкам", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_CABINET, false) == true) {
            intent.removeExtra(EXTRA_OPEN_CABINET)
            vm.requestCabinet()
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_UPDATES, false) == true) {
            intent.removeExtra(EXTRA_OPEN_UPDATES)
            vm.requestUpdates()
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_NEWS, false) == true) {
            intent.removeExtra(EXTRA_OPEN_NEWS)
            vm.requestNews()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Установку всегда подтверждает пользователь: это требование Android. */
    private fun installApk(file: File) {
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Разрешите установку из этого приложения и вернитесь сюда", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.updates", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "На устройстве нет установщика приложений", Toast.LENGTH_LONG).show()
        }
    }

    /** Открываем только https и tg: адреса приходят с сервера. */
    private fun openExternal(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" && uri.scheme != "tg") return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Нет приложения, чтобы открыть ссылку", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            val config by vm.config.collectAsStateWithLifecycle()
            val state by vm.state.collectAsStateWithLifecycle()
            val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
            val tunnel by vm.tunnel.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            val logoUrl = (application as VpnApp).config.resolveMediaUrl(config.logoUrl)
            var tab by rememberSaveable { mutableIntStateOf(0) }
            var splash by rememberSaveable { mutableStateOf(true) }
            var showBypassIntro by remember { mutableStateOf((application as VpnApp).store.get("bypass_intro_seen_v1") != "true") }
            var dismissedUpdate by rememberSaveable { mutableStateOf(-1L) }
            var cabinetPath by rememberSaveable { mutableStateOf(CABINET_HOME) }
            val webCabinet = config.botType == "stealthnet" && WebCabinet.supported
        val nativeCabinet = tab == 1 && cabinetPath in listOf("/cabinet/dashboard", "/cabinet/tariffs", "/cabinet/wallet")
        var telegramReminderDismissed by remember(loggedIn) { mutableStateOf(false) }


            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            LaunchedEffect(tab, loggedIn, lifecycleOwner, state.selectedNode?.id) {
                if (tab == 0 && loggedIn) lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                    while (true) {
                        vm.state.value.selectedNode?.let(vm::pingOne)
                        kotlinx.coroutines.delay(30_000)
                    }
                }
            }
            LaunchedEffect(loggedIn, config.notificationsEnabled) {
                if (loggedIn && config.notificationsEnabled) requestNotifications()
            }
            LaunchedEffect(state.openUpdatesTab) {
                if (state.openUpdatesTab) {
                    vm.consumeOpenUpdates()
                    tab = 5
                }
            }
            LaunchedEffect(state.openNewsTab) {
                if (state.openNewsTab) {
                    vm.consumeOpenNews()
                    tab = 2
                }
            }
            LaunchedEffect(state.openCabinet) {
                if (state.openCabinet) {
                    vm.consumeOpenCabinet()
                    tab = 1
                }
            }
            LaunchedEffect(state.message) {
                state.message?.let {
                    vm.consumeMessage()
                    snackbar.showSnackbar(it)
                }
            }
            LaunchedEffect(state.paymentUrl) {
                state.paymentUrl?.let {
                    vm.consumePaymentUrl()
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
                            Button(onClick = vm::loadConfig) { Text("Повторить") }
                        }
                        !state.configReady -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        else -> BrandBackground((application as VpnApp).config.resolveMediaUrl(config.backgroundUrl), config.backgroundDim) {
                            // Картинка из редактора важнее: сеть рисуем, только если её нет.
                            val cyber = config.backgroundUrl.isEmpty() && !(loggedIn && webCabinet && tab == 1 && !nativeCabinet)
                            if (cyber && tab != 6) CyberBackdrop(tunnel is TunnelState.Connected, anchored = tab == 0 || tab == 4 || !loggedIn)
                            CyberTheme(cyber) {
                            Scaffold(
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.onBackground,
                            bottomBar = {
                                // В кабинете панели своё меню, второе снизу только мешало бы.
                                if (loggedIn && !(webCabinet && tab == 1 && !nativeCabinet)) {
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
                                            cabinetPath = if (index == 3) "/cabinet/profile" else CABINET_HOME
                                            tab = index
                                        },
                                    )
                                }
                            },
                        ) { padding ->
                            Box(Modifier.padding(padding)) {
                                when {
                                    tab == 6 -> BypassScreen(state, vm::loadInstalledApps, vm::toggleBypass) { tab = 0 }
                                    !loggedIn -> LoginScreen(
                                        config, state, logoUrl,
                                        onEmail = vm::loginEmail,
                                        onRegister = vm::register,
                                        onTelegram = { vm.loginTelegram(::openExternal) },
                                        onCancelTelegram = vm::cancelTelegram,
                                        onKey = vm::loginKey,
                                    )
                                    tab == 0 -> HomeScreen(
                                        config, state, tunnel, logoUrl,
                                        onConnect = ::requestConnect,
                                        onDisconnect = vm::disconnect,
                                        onOpenBypass = { tab = 6 },
                                        onSelectServer = vm::selectNode,
                                        onPing = vm::pingAll,
                                        onPingOne = vm::pingOne,
                                        onFastest = vm::selectFastest,
                                        onBuy = {
                                            cabinetPath = "/cabinet/tariffs"
                                            tab = 1
                                        },
                                        onTrial = vm::activateTrial,
                                        onOpenRoulette = if (webCabinet) ({ cabinetPath = "/cabinet/roulette"; tab = 1 }) else null,
                                        onOpenOptions = if (config.botType == "stealthnet") ({ tab = 8 }) else null,
                                        onCopyConnection = { url ->
                                            val clip = android.content.ClipData.newPlainText("Подписка VPN", url)
                                            if (Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
                                            getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
                                            Toast.makeText(this@MainActivity, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
                                        },
                                        onShareConnection = { url ->
                                            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url) }
                                            try { startActivity(Intent.createChooser(send, "Отправить ссылку подписки")) }
                                            catch (_: ActivityNotFoundException) { Toast.makeText(this@MainActivity, "Нет приложения для отправки", Toast.LENGTH_SHORT).show() }
                                        },
                                        onOpenReferrals = if (webCabinet) ({ cabinetPath = "/cabinet/referral"; tab = 1 }) else null,
                                        onClearDevices = vm::clearDevices,
                                        onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                        onSupport = ::openExternal,
                                        onOpenSupport = { tab = 7 },
                                        onOpenUpdates = { tab = 5 },
                                    )
                                tab == 3 && config.botType == "stealthnet" -> app.vpn.client.ui.NativeProfileScreen(
                                    state, vm::refreshCabinet, vm::linkTelegram, vm::linkEmail, vm::changePassword,
                                    onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                    onLogout = { vm.logout(); tab = 0 }, onBack = { tab = 0 },
                                )
                                tab == 8 -> app.vpn.client.ui.NativeOptionsScreen(
                                    state, vm::refreshCabinet, vm::selectSubscription, vm::buyExtraOption,
                                    onBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 }, onBack = { tab = 0 },
                                )
                                    tab == 4 -> MoreScreen(
                                        config,
                                        legal = state.legal,
                                        versionLabel = "Версия ${BuildConfig.VERSION_NAME}" + (state.coreVersion?.let { " · $it" } ?: ""),
                                        updateBadge = if (state.update != null) "Новая версия" else null,
                                        onOpenUpdates = { tab = 5 },
                                        onOpenLink = ::openExternal,
                                        onLogout = {
                                            vm.logout()
                                            tab = 0
                                        },
                                        onOpenBypass = { tab = 6 },
                                        onAddQuickTile = ::requestQuickTile,
                                    )
                                    tab == 5 -> UpdatesScreen(
                                        state,
                                        versionName = BuildConfig.VERSION_NAME,
                                        onCheck = vm::checkUpdate,
                                        onInstall = { vm.installUpdate(::installApk) },
                                    )
                                    tab == 2 -> NewsScreen(
                                        state,
                                        onLoad = vm::loadNews,
                                        onOpen = vm::openNews,
                                        onClose = vm::closeNews,
                                        onOpenLink = ::openExternal,
                                    )
                                    tab == 7 && config.supportTickets -> SupportScreen(
                                        state,
                                        supportUrl = config.supportUrl.ifEmpty { state.meta?.supportUrl.orEmpty() },
                                        onLoad = vm::loadTickets,
                                        onOpen = { vm.openTicket(it) },
                                        onRefreshOpen = { vm.openTicket(it, quiet = true) },
                                        onClose = vm::closeTicket,
                                        onCreate = vm::createTicket,
                                        onSend = vm::sendTicketMessage,
                                        onOpenLink = ::openExternal,
                                    )
                                    webCabinet && !nativeCabinet -> {
                                        var attempt by rememberSaveable { mutableIntStateOf(0) }
                                        var token by remember { mutableStateOf<String?>(null) }
                                        var tokenFailed by remember { mutableStateOf(false) }
                                        LaunchedEffect(attempt, loggedIn) {
                                            tokenFailed = false
                                            token = vm.webCabinetToken()
                                            tokenFailed = token == null
                                        }
                                        // Покупка в кабинете сразу должна обновить подписку на главной.
                                        DisposableEffect(Unit) { onDispose { if (vm.loggedIn.value) vm.refresh() } }
                                        val current = token
                                        // Отступы от системных панелей уже заданы Scaffold, повторять их не нужно.
                                        Box(Modifier.fillMaxSize().consumeWindowInsets(padding)) { when {
                                            current != null -> WebCabinetScreen(
                                                apiBaseUrl = config.cabinetBaseUrl,
                                                token = current,
                                                path = cabinetPath,
                                                onHome = {
                                                    cabinetPath = CABINET_HOME
                                                    tab = 0
                                                },
                                                onLoggedOut = {
                                                    vm.logout()
                                                    cabinetPath = CABINET_HOME
                                                    tab = 0
                                                },
                                                onOpenExternal = ::openExternal,
                                            )
                                            tokenFailed -> WebCabinetError("Не удалось открыть кабинет. Проверьте интернет.") { attempt++ }
                                            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                                        } }
                                    }
                                    else -> CabinetScreen(
                                        state,
                                        onSelectSubscription = vm::selectSubscription,
                                        onBuy = vm::buy,
                                        onTopUp = vm::topUp,
                                        onPromo = vm::activatePromo,
                                        onTrial = vm::activateTrial,
                                        onLogout = { vm.logout(); tab = 0 },
                                        onLoadDevices = vm::loadDevices,
                                        onDeleteDevice = vm::deleteDevice,
                                        onBuyDevices = vm::buyDevices,
                                    initialSection = if (cabinetPath == "/cabinet/wallet") 2 else 1,
                                    onRefresh = vm::refreshCabinet,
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
                    MandatoryUpdateScreen(update, state) { vm.installUpdate(::installApk) }
                }
            val showTelegramReminder = !splash && loggedIn && state.telegramLinked == false && !telegramReminderDismissed && !showBypassIntro && state.update?.mandatory != true
            if (showTelegramReminder) app.vpn.client.ui.TelegramLinkDialog(
                onLink = { telegramReminderDismissed = true; vm.linkTelegram() },
                onLater = { telegramReminderDismissed = true },
            )
                val readyUpdate = state.update?.takeIf { !it.mandatory && it.versionCode != dismissedUpdate && state.updateFile?.exists() == true && state.updateProgress == null }
                if (!splash && !showBypassIntro && !showTelegramReminder && readyUpdate != null) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { dismissedUpdate = readyUpdate.versionCode },
                    title = { Text("Обновление ${readyUpdate.versionName} готово") },
                    text = { Text("Новая версия уже скачана. Подтвердить установку?") },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { dismissedUpdate = readyUpdate.versionCode; vm.installUpdate(::installApk) }) { Text("Установить") } },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = { dismissedUpdate = readyUpdate.versionCode }) { Text("Позже") } },
                )
            if (!splash && state.configReady && state.update?.mandatory != true && showBypassIntro) app.vpn.client.ui.BypassIntroDialog(
                onConfigure = { (application as VpnApp).store.put("bypass_intro_seen_v1", "true"); showBypassIntro = false; tab = 6 },
                onLater = { (application as VpnApp).store.put("bypass_intro_seen_v1", "true"); showBypassIntro = false },
            )
                if (splash) SplashOverlay(config.appName, MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primary) { splash = false }
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_CABINET = "open_cabinet"
        const val EXTRA_OPEN_NEWS = "open_news"
        const val EXTRA_OPEN_UPDATES = "open_updates"
    }
}

private const val CABINET_HOME = "/cabinet/dashboard"
