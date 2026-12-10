package app.vpn.client

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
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
import androidx.lifecycle.withResumed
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
import app.vpn.client.ui.rwAppearance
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
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

open class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) vm.connect()
        else Toast.makeText(this, "Без разрешения VPN подключиться нельзя", Toast.LENGTH_LONG).show()
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val television by lazy {
        this is TvActivity || (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    }
    private var qrResult: ((String) -> Unit)? = null
    private val qrScanner = registerForActivityResult(ScanContract()) { result ->
        val callback = qrResult
        qrResult = null
        result.contents?.let { callback?.invoke(it) }
    }

    private fun scanQr(onResult: (String) -> Unit) {
        qrResult = onResult
        qrScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Наведите камеру на QR-код").setBeepEnabled(false).setOrientationLocked(true))
    }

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
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) vm.onReopen()
        handleIntent(intent)
    }

    private fun openUpdateDownload() {
        val state = vm.state.value
        val update = state.update ?: return
        if (!state.updateDownload.ready) {
            vm.downloadUpdate()
            return
        }
        val file = (application as VpnApp).updates.downloadedFile(update)
        if (file == null) {
            vm.redownloadUpdate()
            return
        }
        try {
            if (!packageManager.canRequestPackageInstalls()) {
                val settings = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                Toast.makeText(this, "Разрешите установку для приложения, затем снова нажмите «Установить».", Toast.LENGTH_LONG).show()
                startActivity(settings)
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.updates", file)
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Системный установщик недоступен.", Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, "Android запретил запуск установщика.", Toast.LENGTH_LONG).show()
        }
    }

    /** Открываем только https и tg: адреса приходят с сервера. */
    private fun openCabinetInBrowser() {
        val base = Uri.parse(vm.config.value.cabinetBaseUrl)
        val url = base.buildUpon().path(if (base.host == "unclemisha.ru") "/cabinet" else "/cabinet/dashboard").clearQuery().fragment(null).build()
        if (url.scheme != "https" || url.host.isNullOrBlank()) return
        try { startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)) }
        catch (_: ActivityNotFoundException) { Toast.makeText(this, "На устройстве не найден браузер", Toast.LENGTH_LONG).show() }
    }

    private fun openExternal(url: String) {
        val uri = Uri.parse(url)
        val cabinetHost = runCatching { Uri.parse(vm.config.value.cabinetBaseUrl).host }.getOrNull()
        if (uri.host == cabinetHost && (uri.path.orEmpty().startsWith("/cabinet") || uri.path == "/" || uri.path.isNullOrEmpty())) {
            vm.requestNativePage(uri.path.orEmpty())
            return
        }
        if (uri.scheme != "https" && uri.scheme != "tg") return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Нет приложения, чтобы открыть ссылку", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        (application as VpnApp).newsForeground.value = true
        vm.onResume()
    }

    override fun onPause() {
        (application as VpnApp).newsForeground.value = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            val remoteConfig by vm.config.collectAsStateWithLifecycle()
            var darkAppearance by remember { mutableStateOf((application as VpnApp).store.get("appearance_dark_v3") != "false") }
            val config = remember(remoteConfig, darkAppearance) { rwAppearance(remoteConfig, darkAppearance) }
            val state by vm.state.collectAsStateWithLifecycle()
            val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
            val tunnel by vm.tunnel.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            val logoUrl = (application as VpnApp).config.resolveMediaUrl(config.logoUrl)
            var tab by rememberSaveable { mutableIntStateOf(0) }
            var splash by rememberSaveable { mutableStateOf(true) }
            var showBypassIntro by remember { mutableStateOf(!television && (application as VpnApp).store.get("bypass_intro_seen_v1") != "true") }
            val keyOnly = state.subscription?.id == "imported"
            var confirmAccount by remember { mutableStateOf(false) }
            var accountPromptDismissed by remember { mutableStateOf(false) }
            LaunchedEffect(keyOnly) {
                if (!keyOnly) {
                    confirmAccount = false
                    accountPromptDismissed = false
                }
            }
            var dismissedUpdate by rememberSaveable { mutableStateOf(-1L) }
            var cabinetPath by rememberSaveable { mutableStateOf(CABINET_HOME) }
            var telegramReminderDismissed by remember(loggedIn, state.profile?.id, state.loginOpening) { mutableStateOf(false) }
            var loginDetailsDismissed by remember(loggedIn, state.profile?.id, state.loginOpening) { mutableStateOf(false) }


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
        app.vpn.client.ui.RwActionDialogs(state, vm::confirmRwAction, vm::cancelRwConfirmation, vm::confirmRwEmail)
            LaunchedEffect(state.message) {
                state.message?.let {
                    snackbar.showSnackbar(it)
                    vm.consumeMessage()
                }
            }
            LaunchedEffect(state.openNativePage) {
    state.openNativePage?.let { path ->
        vm.consumeNativePage()
        when {
            path.contains("roulette") -> tab = 9
            path.contains("referral") -> tab = 10
            path.contains("profile") -> tab = 3
            path.contains("option") -> tab = 8
            path.contains("wallet") || path.contains("balance") -> { cabinetPath = "/cabinet/wallet"; tab = 1 }
            else -> { cabinetPath = "/cabinet/tariffs"; tab = 1 }
        }
    }
}
            LaunchedEffect(state.paymentUrl) {
                state.paymentUrl?.let {
                    vm.consumePaymentUrl()
                    openExternal(it)
                }
            }

            BrandTheme(config, darkAppearance, { darkAppearance = !darkAppearance; (application as VpnApp).store.put("appearance_dark_v3", darkAppearance.toString()) }) {
                if (keyOnly && tunnel is TunnelState.Connected && !accountPromptDismissed && !confirmAccount &&
                    !splash && !showBypassIntro && state.update?.mandatory != true && (config.emailLogin || config.telegramLogin)) {
                    app.vpn.client.ui.ConnectedAccountPrompt(
                        onConfirm = { accountPromptDismissed = true; confirmAccount = true },
                        onLater = { accountPromptDismissed = true },
                    )
                }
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
                            val cyber = false // RW appearance uses opaque, theme-aware surfaces.
                            if (cyber && tab != 6) CyberBackdrop(tunnel is TunnelState.Connected, anchored = tab == 0 || tab == 4 || !loggedIn)
                            CyberTheme(cyber) {
                            Scaffold(
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.onBackground,
                            bottomBar = {
                                if (loggedIn && !confirmAccount) {
                                    IosTabBar(
                                        items = buildList {
                                            add(TabItem("Главная", TabIcons.Home))
                                            add(TabItem("Новости", TabIcons.News))
                                            add(TabItem("Профиль", TabIcons.Account))
                                            add(TabItem("Ещё", TabIcons.More, badge = state.update != null))
                                        },
                                        selected = when (tab) { 2 -> 1; 3 -> 2; 4, 5, 6, 7, 11 -> 3; else -> 0 },
                                        onSelect = { index -> tab = listOf(0, 2, 3, 4)[index] },
                                    )
                                }
                            },
                        ) { padding ->
                            Box(Modifier.padding(padding)) {
                                when {
                                    tab == 11 && television -> app.vpn.client.ui.ReceiveTvSubscription(
                                        onReceived = { url -> tab = 0; vm.loginKey(url) },
                                        onBack = { tab = if (loggedIn) 4 else 0 },
                                    )
                                    tab == 6 -> BypassScreen(state, vm::loadInstalledApps, vm::toggleBypass) { tab = 0 }
                                    (!loggedIn || (keyOnly && confirmAccount)) -> LoginScreen(
                                        config, state,
                                        onEmail = vm::loginEmail,
                                        onRegister = vm::register,
                                        onRequestPasswordReset = vm::requestPasswordReset,
                                        onResetPassword = vm::resetPassword,
                                        onClosePasswordReset = vm::closePasswordReset,
                                        onVerifyRegistration = vm::verifyRegistration,
                                        onTelegram = { vm.loginTelegram(::openExternal) },
                                        onCancelTelegram = vm::cancelTelegram,
                                        socialApi = vm.profileApi,
                                        onSocial = vm::loginSocial,
                                        onOpenSocialBrowser = ::openExternal,
                                        onCancelSocial = vm::cancelSocial,
                                        onBackToVpn = if (keyOnly) ({ vm.cancelTelegram(); vm.cancelSocial(); confirmAccount = false }) else null,
                                        onKey = vm::loginKey,
                                        onScanQr = if (television) null else ::scanQr,
                                        onReceiveTv = if (television) ({ tab = 11 }) else null,
                                    )
                                    tab == 11 -> app.vpn.client.ui.TvTransferScreen(
                                        state.subscription?.subscriptionUrl, config.appName, ::scanQr, vm::loginKey, { tab = 4 },
                                    )
                                    tab == 0 -> HomeScreen(
                                        config, state, tunnel, logoUrl,
                                        onConnect = ::requestConnect,
                                        onDisconnect = vm::disconnect,
                                        onOpenBypass = { tab = 6 },
                                        onSelectServer = vm::selectNode,
                                        onPing = vm::checkServers,
                                        onPingOne = vm::pingOne,
                                        onBuy = {
                                            cabinetPath = "/cabinet/tariffs"
                                            tab = 1
                                        },
                                        onTrial = vm::activateTrial,
                                        onOpenRoulette = if (config.botType == "stealthnet") ({ tab = 9 }) else null,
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
                                        onOpenReferrals = if (config.botType == "stealthnet") ({ tab = 10 }) else null,
                                        onClearDevices = vm::clearDevices,
                                        onLoadDevices = vm::loadDevices,
                                        onDeleteDevice = vm::deleteDevice,
                                        onBuyDevices = vm::buyDevices,
                                        onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                        onSupport = ::openExternal,
                                        onOpenSupport = { tab = 7 },
                                        onOpenUpdates = { tab = 5 },
                                    )
                                tab == 9 -> app.vpn.client.ui.NativeRouletteScreen(state, { vm.loadCommunity(true) }, vm::spinRoulette, { tab = 0 })
                                tab == 10 -> app.vpn.client.ui.NativeReferralsScreen(state, { vm.loadCommunity(false) }, { url ->
      getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Реферальная ссылка", url))
      Toast.makeText(this@MainActivity, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
  }, { url ->
      try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url) }, "Отправить реферальную ссылку")) }
      catch (_: ActivityNotFoundException) { Toast.makeText(this@MainActivity, "Нет приложения для отправки", Toast.LENGTH_SHORT).show() }
  }, { tab = 0 })
                                tab == 3 && config.botType == "stealthnet" -> app.vpn.client.ui.NativeProfileScreen(
                                    state, vm.profileApi, vm::refreshCabinet, vm::linkTelegram, vm::changePassword,
                                    onOpenBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 },
                                    onOpenPlans = { cabinetPath = "/cabinet/tariffs"; tab = 1 },
                                    onOpenFriends = { tab = 10 },
                                    onOpenSupport = { tab = 7 },
                                    onOpenLink = ::openExternal,
                                    onLogout = { vm.logout(); tab = 0 }, onBack = { tab = 0 },
                                    onConfirmAccount = if (config.emailLogin || config.telegramLogin) ({ confirmAccount = true }) else null,
                                )
                                tab == 8 -> app.vpn.client.ui.NativeOptionsScreen(
                                    state, vm::refreshCabinet, vm::selectSubscription, vm::buyExtraOption,
                                    onBalance = { cabinetPath = "/cabinet/wallet"; tab = 1 }, onBack = { tab = 0 },
                                )
                                    tab == 4 -> MoreScreen(
                                        config,
                                        versionLabel = "Версия ${BuildConfig.VERSION_NAME}" + (state.coreVersion?.let { " · $it" } ?: ""),
                                        updateBadge = if (state.update != null) "Новая версия" else null,
                                        onOpenUpdates = { tab = 5 },
                                        onOpenAndroidTv = { tab = 11 },
                                        onOpenCabinetBrowser = ::openCabinetInBrowser,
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
                                        onInstall = ::openUpdateDownload,
                                        download = state.updateDownload,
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
                    MandatoryUpdateScreen(update, state.updateDownload, ::openUpdateDownload)
                }
            val canShowAccountReminder = !splash && loggedIn && !showBypassIntro && state.update?.mandatory != true
            val missingLogin = state.profile?.takeIf { it.needsLoginDetails }
            val showLoginDetails = canShowAccountReminder && missingLogin != null && !loginDetailsDismissed && tab != 3
            if (showLoginDetails && missingLogin != null) app.vpn.client.ui.LoginDetailsReminder(
                profile = missingLogin,
                onOpenProfile = { loginDetailsDismissed = true; tab = 3 },
                onLater = { loginDetailsDismissed = true },
            )
            val showTelegramReminder = canShowAccountReminder && !showLoginDetails && tab != 3 &&
                state.profile?.telegramLinked == false && !telegramReminderDismissed
            if (showTelegramReminder) app.vpn.client.ui.TelegramLinkDialog(
                onLink = { telegramReminderDismissed = true; vm.linkTelegram() },
                onLater = { telegramReminderDismissed = true },
            )
                if (loggedIn && !splash && !state.deviceLimitDismissed && state.deviceLimitSubscription?.id != null &&
                    state.deviceLimitSubscription?.id == state.selectedSubscriptionId) {
                    app.vpn.client.ui.DeviceLimitDialog(state.busy, vm::dismissDeviceLimit, vm::clearDevices)
                }
                val readyUpdate = state.update?.takeIf { state.updateDownload.ready }
                LaunchedEffect(readyUpdate?.versionCode, splash, lifecycleOwner, showBypassIntro, showLoginDetails, showTelegramReminder) {
                    if (!splash && !showBypassIntro && !showLoginDetails && !showTelegramReminder &&
                        readyUpdate != null && readyUpdate.versionCode != dismissedUpdate
                    ) {
                        lifecycleOwner.lifecycle.withResumed {
                            dismissedUpdate = readyUpdate.versionCode
                            openUpdateDownload()
                        }
                    }
                }
            if (!splash && state.configReady && state.update?.mandatory != true && showBypassIntro) app.vpn.client.ui.BypassIntroDialog(
                onConfigure = { (application as VpnApp).store.put("bypass_intro_seen_v1", "true"); showBypassIntro = false; tab = 6 },
                onLater = { (application as VpnApp).store.put("bypass_intro_seen_v1", "true"); showBypassIntro = false },
            )
                if (loggedIn && !splash && !showBypassIntro && !showLoginDetails && !showTelegramReminder && state.update?.mandatory != true) {
                    state.newsAlerts.firstOrNull()?.let { news ->
                        app.vpn.client.ui.NewsAlertDialog(news, vm::dismissNewsAlert) {
                            vm.dismissNewsAlert()
                            vm.openNews(news)
                            tab = 2
                        }
                    }
                }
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

class TvActivity : MainActivity()

private const val CABINET_HOME = "/cabinet/dashboard"
