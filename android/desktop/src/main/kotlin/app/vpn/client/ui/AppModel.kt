package app.vpn.client.ui

import kotlinx.coroutines.flow.first

import app.vpn.client.BuildInfo
import app.vpn.client.data.DeviceLimitReached
import app.vpn.client.data.DesktopUpdates
import app.vpn.client.data.RunningApp
import app.vpn.client.data.RunningApps
import app.vpn.client.data.WebCabinetServer
import app.vpn.client.data.WebCabinetWindow
import app.vpn.core.ServerPing
import app.vpn.core.ActiveVpnHost
import app.vpn.client.data.subscriptionPayload
import app.vpn.core.SubscriptionClient
import app.vpn.core.AppUpdate
import app.vpn.core.PingConfig
import java.io.File
import app.vpn.client.data.ApiException
import app.vpn.client.data.Cabinet
import app.vpn.client.data.PostsClient
import app.vpn.client.data.SecureStore
import app.vpn.client.tunnel.Tunnel
import app.vpn.client.tunnel.TunnelMode
import app.vpn.client.tunnel.TunnelState
import app.vpn.core.Balance
import app.vpn.core.DeviceInfo
import app.vpn.core.LegalDocs
import app.vpn.core.DeviceOffer
import app.vpn.core.ExpiryPlanner
import app.vpn.core.ExpiryWatch
import app.vpn.core.Json
import app.vpn.core.NewsItem
import app.vpn.core.NewsMapper
import app.vpn.core.PaymentMethod
import app.vpn.core.PurchaseOptions
import app.vpn.core.RemoteConfig
import app.vpn.core.ServerNode
import app.vpn.core.Subscription
import app.vpn.core.SubscriptionMeta
import app.vpn.core.SubscriptionImport
import app.vpn.core.SubscriptionKey
import app.vpn.core.SubscriptionParser
import app.vpn.core.SupportTicket
import app.vpn.core.SupportTicketDetail
import app.vpn.core.Tariff
import app.vpn.core.TariffPeriod
import app.vpn.core.TrialInfo
import app.vpn.core.asList
import app.vpn.core.parseIsoEpochSeconds
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class UiState(
    val subscriptionOnly: Boolean = false,
    val configReady: Boolean = false,
    val configFailed: Boolean = false,
    val refreshing: Boolean = false,
    val busy: Boolean = false,
    val telegramWaiting: Boolean = false,
    val deviceLimitSubscription: Subscription? = null,
    val deviceLimitDismissed: Boolean = false,
    val subscriptions: List<Subscription> = emptyList(),
    val selectedSubscriptionId: String? = null,
    val nodes: List<ServerNode> = emptyList(),
    val selectedNodeId: String? = null,
    val skippedNodes: Int = 0,
    val meta: SubscriptionMeta? = null,
    val fromCache: Boolean = false,
    val balance: Balance? = null,
    val cabinetLoading: Boolean = false,
    val profileLoading: Boolean = false,
    val telegramLinked: Boolean? = null,
    val profile: app.vpn.core.AccountProfile? = null,
    val extraOptions: app.vpn.core.ExtraOptionCatalog? = null,
    val options: PurchaseOptions? = null,
    val methods: List<PaymentMethod> = emptyList(),
    val trial: TrialInfo? = null,
    val pings: Map<String, Long?> = emptyMap(),
    val pinging: Set<String> = emptySet(),
    val tickets: List<SupportTicket> = emptyList(),
    val openTicket: SupportTicketDetail? = null,
    val supportLoading: Boolean = false,
    val supportError: String? = null,
    val coreVersion: String? = null,
    val legal: LegalDocs? = null,
    val devices: List<DeviceInfo> = emptyList(),
    val deviceOffers: List<DeviceOffer> = emptyList(),
    val devicesLoading: Boolean = false,
    val devicesLoaded: Boolean = false,
    val devicesError: String? = null,
    val currentHwid: String? = null,
    val subscriptionUpdatedAt: Long? = null,
    val verificationSent: Boolean = false,
    val passwordResetEmail: String? = null,
    val authCodeRequired: Boolean = false,
    val confirmationText: String? = null,
    val emailCodeRequired: Boolean = false,
    val news: List<NewsItem> = emptyList(),
    val newsLoading: Boolean = false,
    val openNews: NewsItem? = null,
    val newsAlerts: List<NewsItem> = emptyList(),
    val mode: TunnelMode = TunnelMode.TUN,
    val message: String? = null,
    val paymentUrl: String? = null,
    val referralInfo: app.vpn.core.ReferralInfo? = null,
    val rouletteInfo: app.vpn.core.RouletteInfo? = null,
    val rouletteResult: app.vpn.core.RouletteResult? = null,
    val openNativePage: String? = null,
    val communityLoading: Boolean = false,
    val communityError: String? = null,
    val rouletteEnabled: Boolean = false,
    val runningApps: List<RunningApp> = emptyList(),
    val autoStartEnabled: Boolean = true,
    val onlySelected: Boolean = false,
    val bypassApps: Set<String> = emptySet(),
    val speed: app.vpn.core.Speed? = null,
    val subscriptionsLoaded: Boolean = false,
    val openHome: Boolean = false,
    val update: AppUpdate? = null,
    val updateChecking: Boolean = false,
    val updateCheckFailed: String? = null,
    val updateCheckedAt: Long? = null,
    val updateProgress: Int? = null,
    val updateError: String? = null,
    val updateFile: File? = null,
) {
    val subscription: Subscription? get() = subscriptions.firstOrNull { it.id == selectedSubscriptionId }
    val selectedNode: ServerNode? get() = nodes.firstOrNull { it.id == selectedNodeId } ?: nodes.firstOrNull()
}

fun daysLeft(iso: String?): Long? {
    val end = parseIsoEpochSeconds(iso) ?: return null
    return Math.floorDiv(end - System.currentTimeMillis() / 1000, 86_400L)
}

class AppModel(private val notify: (String, String) -> Unit, private val openLink: (String) -> Unit, private val autoConnectOnStartup: Boolean = false) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build()
    private val subscriptionHttp by lazy { http.newBuilder().followSslRedirects(false).build() }
    val store = SecureStore()

    private val _config = MutableStateFlow(
        store.get(KEY_CONFIG)?.let { runCatching { RemoteConfig.parseForApp(it) }.getOrNull() }
            ?: RemoteConfig.parseForApp(checkNotNull(AppModel::class.java.getResourceAsStream("/default-config.json")).bufferedReader().use { it.readText() }),
    )
    val config: StateFlow<RemoteConfig> = _config
    private val cabinet = Cabinet(http, store) { _config.value }
    val loggedIn = cabinet.loggedIn
    val profileApi get() = cabinet.profileApi
    val tunnelController = Tunnel(store)
    private val posts = PostsClient(http, store, BuildInfo.CONFIG_URL)
    @Volatile var newsWindowVisible = true
    private val updates = DesktopUpdates(http, store.dir)
    private val cabinetWindow = WebCabinetWindow(File(store.dir, "cabinet-profile"))
    private var cabinetServer: WebCabinetServer? = null
    private var cabinetOrigin: String? = null
    private var cabinetPath: String? = null
    @Volatile private var cabinetToken: String? = null
    val tunnel: StateFlow<TunnelState> = tunnelController.state

    private val _state = MutableStateFlow(
        UiState(
            subscriptionOnly = cabinet.subscriptionOnly,
            configReady = true, // Bundled configuration can render login while the network refreshes.
            selectedNodeId = store.get(KEY_NODE),
            selectedSubscriptionId = store.get(KEY_SUB),
            onlySelected = store.get("include_only") == "true",
            bypassApps = store.get(if (store.get("include_only") == "true") "included_apps" else KEY_BYPASS)?.let { raw -> runCatching { Json.parse(raw).asList().filterIsInstance<String>().toSet() }.getOrNull() }.orEmpty(),
            mode = if (store.get("traffic_mode_v2") == "true" && store.get(KEY_MODE) == "proxy") TunnelMode.PROXY else TunnelMode.TUN,
            autoStartEnabled = store.get("autostart_enabled") != "false",
        ),
    )
    val state: StateFlow<UiState> = _state
    @Volatile private var accountGeneration = 0L
    private val accountCacheLock = Any()
    private var telegramJob: Job? = null
    private var startupJob: Job? = null

    private var resumeJob: Job? = null
    private var resumeGeneration = 0L
    private fun cancelResume() {
        resumeGeneration++
        resumeJob?.cancel()
    }

    private var pingBatch: Job? = null
    private var availabilityRefresh: Job? = null

    init {
        scope.launch {
            while (true) {
                delay(60_000)
                val state = _state.value
                if (loggedIn.value && !state.refreshing && state.deviceLimitSubscription == null) {
                    val retry = if (tunnel.value is TunnelState.Connected &&
                        state.selectedNode?.name?.let(ActiveVpnHost::isAutomatic) == true
                    ) state.nodes.filterNot { ActiveVpnHost.isAutomatic(it.name) }
                    else ServerPing.unavailable(state.nodes, state.pings)
                    if (retry.isNotEmpty()) probeServers(retry)
                }
            }
        }
        if (store.get("traffic_mode_v2") != "true") {
            store.put(KEY_MODE, "tun")
            store.put("traffic_mode_v2", "true")
        }
        // Сохранённые серверы видны сразу, пока подписка обновляется по сети.
        if (loggedIn.value) useCache()
        scope.launch {
            withContext(Dispatchers.IO) { app.vpn.client.data.DesktopStartup.configure(_state.value.autoStartEnabled) }
        }
        loadConfig()
        if (autoConnectOnStartup) startupJob = scope.launch {
            if (!loggedIn.value) { notify("Войдите в аккаунт", "Войдите в аккаунт в открытом окне приложения."); return@launch }
            for (attempt in 0 until 4) {
                val ready = kotlinx.coroutines.withTimeoutOrNull(45_000L) {
                    state.first { !it.refreshing && it.nodes.isNotEmpty() && (it.subscriptionUpdatedAt != null || it.fromCache) }
                }
                if (ready != null) {
                    ready.selectedNode?.let { measure(it) }
                    pingAll()
                    connect()
                    return@launch
                }
                if (attempt < 3) refresh()
            }
            notify("VPN не подключён", "Не удалось обновить подписку. Проверьте сеть. Сохранённые серверы доступны в приложении.")
        }
        Runtime.getRuntime().addShutdownHook(Thread { cabinetWindow.close() })
        scope.launch {
            tunnel.collect { value ->
                val notice = (value as? TunnelState.Connected)?.notice
                if (notice != null) show(notice)
            }
        }
        scope.launch {
            val sampler = app.vpn.core.SpeedSampler()
            var previousSleep = windowsSleepMillis()
            var connectedBefore = false
            var generation = resumeGeneration
            while (true) {
                delay(1000)
                val slept = windowsSleepMillis()
                val paused = slept != null && previousSleep?.let { slept - it >= 1000 } == true
                if (paused && connectedBefore && generation == resumeGeneration) {
                    sampler.reset()
                    val account = accountGeneration
                    resumeJob?.cancel()
                    resumeJob = scope.launch {
                        delay(2500)
                        if (account == accountGeneration && loggedIn.value && _state.value.update?.mandatory != true &&
                            (tunnel.value is TunnelState.Connected || tunnel.value is TunnelState.Failed)) connect()
                    }
                }
                generation = resumeGeneration
                previousSleep = slept
                connectedBefore = tunnel.value is TunnelState.Connected
                val totals = if (tunnel.value is TunnelState.Connected) withContext(Dispatchers.IO) { tunnelController.traffic() } else null
                if (totals != null) {
                    val speed = sampler.add(totals.first, totals.second, System.currentTimeMillis())
                    _state.update { it.copy(speed = speed) }
                } else {
                    sampler.reset()
                    if (_state.value.speed != null) _state.update { it.copy(speed = null) }
                }
            }
        }
        scope.launch {
            while (true) {
                checkUpdate()
                delay(6 * 3600 * 1000L)
            }
        }
        scope.launch {
            while (true) {
                posts.fetch()?.let { list ->
                    val unseen = posts.takeUnseen(list).filterNot { it.news && cabinet.subscriptionOnly }
                    val news = if (newsWindowVisible && loggedIn.value) unseen.filter { it.news } else emptyList()
                    if (news.isNotEmpty()) _state.update { it.copy(newsAlerts = it.newsAlerts + news.map { post -> post.toNews() }) }
                    (unseen - news.toSet()).forEach { notify(it.title, it.text) }
                }
                // Запросы с неровным шагом: строго регулярное обращение к одному домену само по себе заметно.
                delay(POST_POLL_MIN_MS + kotlin.random.Random.nextLong(POST_POLL_MIN_MS))
            }
        }
        scope.launch {
            while (true) {
                delay(6 * 3600 * 1000L)
                if (loggedIn.value) refresh()
            }
        }
    }

    private fun resolveMedia(path: String) = if (path.startsWith("/")) URI(BuildInfo.CONFIG_URL).resolve(path).toString() else path
    val logoUrl: String get() = resolveMedia(_config.value.logoUrl)
    val backgroundUrl: String get() = resolveMedia(_config.value.backgroundUrl)

    fun loadConfig() {
        _state.update { it.copy(configFailed = false) }
        scope.launch {
          try {
            val fetched = withContext(Dispatchers.IO) {
                runCatching {
                    http.newCall(Request.Builder().url(BuildInfo.CONFIG_URL).build()).execute().use { r ->
                        if (r.isSuccessful) r.body?.string() else null
                    }
                }.getOrNull()
            }
            val parsed = fetched?.let { runCatching { RemoteConfig.parseForApp(it) }.getOrNull() }?.takeIf { it.version > 0 }
            if (parsed != null) {
                _config.value = parsed
                withContext(Dispatchers.IO) { store.put(KEY_CONFIG, fetched) }
            }
            cabinet.syncBackend()
            if (loggedIn.value) refresh()
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            show("Не удалось обновить настройки. Используются сохранённые настройки приложения.")
          } finally {
            // A failed download or cache write must never leave the startup spinner forever.
            _state.update { it.copy(configReady = true, configFailed = false) }
          }
        }
    }

    fun checkUpdate() {
        if (_state.value.updateChecking) return
        scope.launch {
            _state.update { it.copy(updateChecking = true, updateCheckFailed = null) }
            try {
                val found = updates.fetch()
                _state.update { it.copy(update = found, updateFile = it.updateFile?.takeIf { file -> it.update?.sha256 == found?.sha256 && file.name == "update-${found?.versionCode}.msi" }, updateCheckedAt = System.currentTimeMillis()) }
                if (found != null && _state.value.updateProgress == null) {
                    _state.update { it.copy(updateProgress = 0, updateError = null) }
                    try {
                        val file = updates.download(found) { p -> _state.update { it.copy(updateProgress = p) } }
                        _state.update { it.copy(updateFile = file) }
                    } finally { _state.update { it.copy(updateProgress = null) } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(updateCheckFailed = errorText(e)) }
            } finally {
                _state.update { it.copy(updateChecking = false) }
            }
        }
    }

    /** VPN выключается перед установкой: его файлы заняты, пока он работает. */
    fun installUpdate(exit: () -> Unit) {
        val s = _state.value
        val update = s.update ?: return
        if (s.updateProgress != null) return
        scope.launch {
            _state.update { it.copy(updateProgress = 0, updateError = null) }
            try {
                val file = updates.download(update) { p -> _state.update { it.copy(updateProgress = p) } }
                _state.update { it.copy(updateFile = file) }
                tunnelController.stop()
                cabinetWindow.close()
                updates.launchInstaller(file)
                exit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(updateError = (e as? ApiException)?.message ?: "Не удалось запустить установку. Попробуйте ещё раз.") }
            } finally {
                _state.update { it.copy(updateProgress = null) }
            }
        }
    }

    val usesWebCabinet: Boolean get() = false

    /** Legacy entry point now routes to native app content. */
    fun showCabinet(path: String, parentHandle: Long) { requestNativePage(path) }

    fun placeCabinet(x: Int, y: Int, width: Int, height: Int) = cabinetWindow.place(x, y, width, height)

    fun hideCabinet() = cabinetWindow.hide()

    private fun onCabinetEvent(name: String) {
        when (name) {
            "logout" -> logout()
            "home" -> _state.update { it.copy(openHome = true) }
        }
    }

    fun consumeOpenHome() = _state.update { it.copy(openHome = false) }

    fun consumeMessage() = _state.update { it.copy(message = null) }
    fun consumePaymentUrl() = _state.update { it.copy(paymentUrl = null) }
    internal fun show(message: String) = _state.update { it.copy(message = message) }
    private fun errorText(e: Exception) = (e as? ApiException)?.message ?: "Что-то пошло не так. Попробуйте ещё раз."

    private fun action(block: suspend () -> Unit) {
        scope.launch {
            _state.update { it.copy(busy = true) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: app.vpn.client.data.UserConfirmationRequired) {
                _state.update { it.copy(confirmationText = e.text) }
            } catch (e: app.vpn.client.data.EmailCodeRequired) {
                _state.update { it.copy(emailCodeRequired = true) }
            } catch (e: app.vpn.client.data.AuthCodeRequired) {
                _state.update { it.copy(authCodeRequired = true) }
            } catch (e: Exception) {
                show(errorText(e))
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun onReopen() {
        if (loggedIn.value) refresh()
    }

    fun refresh() = refreshSubscription()

    fun checkServers() = refreshSubscription(checkServers = true)

    private fun refreshSubscription(checkServers: Boolean = false) {
        scope.launch {
            if (_state.value.refreshing) return@launch
            _state.update { it.copy(refreshing = true) }
            try {
                val subs = cabinet.subscriptions()
                val current = _state.value.selectedSubscriptionId
                val selected = subs.firstOrNull { it.id == current } ?: subs.firstOrNull { it.isUsable } ?: subs.firstOrNull()
                _state.update { it.copy(subscriptions = subs, selectedSubscriptionId = selected?.id, subscriptionsLoaded = true,
                    subscriptionUpdatedAt = it.subscriptionUpdatedAt.takeIf { _ -> it.selectedSubscriptionId == selected?.id }) }
                checkExpiry(subs)
                if (selected == null) {
                    useCache()
                } else {
                    loadNodes(selected)
                }
                if (checkServers && _state.value.deviceLimitSubscription == null) pingAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val saved = if (checkServers || (e as? ApiException)?.status == 401) null else store.get(KEY_SUB_URL)
                val reloaded = saved != null && quiet { fetchSubscription(saved) } != null
                if (!reloaded) {
                    useCache()
                    show(errorText(e))
                }
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
            loadCabinet()
        }
    }

    fun refreshCabinet() { scope.launch { loadCabinet() } }

    private suspend fun loadCabinet() {
        if (_state.value.cabinetLoading || !loggedIn.value || cabinet.subscriptionOnly) return
        _state.update { it.copy(cabinetLoading = true, profileLoading = true) }
        try {
            kotlinx.coroutines.coroutineScope {
                launch {
                    try {
                        kotlinx.coroutines.withTimeoutOrNull(20_000L) { quiet { cabinet.accountProfile() } }
                            ?.let { value -> if (loggedIn.value) _state.update { it.copy(profile = value, telegramLinked = value.telegramLinked) } }
                    } finally { _state.update { it.copy(profileLoading = false) } }
                }
                launch { quiet { cabinet.extraOptions() }?.let { value -> if (loggedIn.value) _state.update { it.copy(extraOptions = value) } } }
                launch { quiet { cabinet.balance() }?.let { value -> if (loggedIn.value) _state.update { it.copy(balance = value) } } }
                launch { quiet { cabinet.purchaseOptions() }?.let { value -> if (loggedIn.value) _state.update { it.copy(options = value) } } }
                launch { quiet { cabinet.paymentMethods() }?.let { value -> if (loggedIn.value) _state.update { it.copy(methods = value) } } }
                launch { quiet { cabinet.trialInfo() }?.let { value -> if (loggedIn.value) _state.update { it.copy(trial = value) } } }
                launch { quiet { cabinet.legalDocs() }?.let { value -> if (loggedIn.value) _state.update { it.copy(legal = value) } } }
                launch { quiet { cabinet.rouletteEnabled() }?.let { value -> if (loggedIn.value) _state.update { it.copy(rouletteEnabled = value) } } }
            }
            if (loggedIn.value) loadDevices()
        } finally { _state.update { it.copy(cabinetLoading = false) } }
    }

    private suspend fun <T> quiet(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun useCache() = synchronized(accountCacheLock) {
        val parsed = store.get(KEY_SUB_CACHE)?.let { SubscriptionParser.parse(it) }?.takeIf { it.nodes.isNotEmpty() } ?: return@synchronized
        val meta = SubscriptionParser.decodeMetaHeaders(store.get(KEY_SUB_META))
        _state.update { it.copy(nodes = parsed.nodes, skippedNodes = parsed.skipped, meta = meta, fromCache = true) }
    }

    private suspend fun loadNodes(sub: Subscription) {
        val source = sub.subscriptionUrl?.takeIf { it.isNotBlank() } ?: cabinet.connectionUrl(sub)
            ?: throw ApiException(0, "Сервис не вернул ссылку. Проверьте статус подписки в личном кабинете.")
        if (!loggedIn.value || _state.value.selectedSubscriptionId != sub.id) return
        val url = if (_state.value.subscriptionOnly) when (val input = SubscriptionKey.importSource(source)) {
            is SubscriptionImport.Local -> {
                _state.update { state ->
                    state.copy(nodes = input.nodes.nodes, skippedNodes = input.nodes.skipped, meta = null,
                        fromCache = false, subscriptionUpdatedAt = System.currentTimeMillis())
                }
                return
            }
            is SubscriptionImport.Remote -> input.url
            null -> throw ApiException(0, "Не удалось открыть ключ подписки.")
        } else source
        if (url.startsWith("happ://")) throw ApiException(0, "Панель шифрует ссылки для Happ. Отключите это шифрование, чтобы приложение получило серверы.")
        if (!url.startsWith("https://")) throw ApiException(0, "Адрес подписки должен начинаться с https://")
        try {
            fetchSubscription(url)
            _state.update { state ->
                if (state.subscription != sub) state else state.copy(
                    subscriptions = state.subscriptions.map { if (it.id == sub.id && !state.subscriptionOnly) it.copy(subscriptionUrl = url) else it },
                    deviceLimitSubscription = state.deviceLimitSubscription?.takeUnless { it.id == sub.id },
                )
            }
        } catch (_: DeviceLimitReached) {
            _state.update { state ->
                if (loggedIn.value && state.selectedSubscriptionId == sub.id) state.copy(deviceLimitSubscription = sub, deviceLimitDismissed = false) else state
            }
        }
    }

    private suspend fun fetchSubscription(url: String) {
        val expectedGeneration = accountGeneration
        val hwid = store.get(KEY_HWID) ?: UUID.randomUUID().toString().also { store.put(KEY_HWID, it) }
        val loaded = withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url)
                    .header("User-Agent", SubscriptionClient.userAgent(url, BuildInfo.VERSION_NAME, _config.value.subscriptionUserAgent, BuildInfo.SUBSCRIPTION_USER_AGENT))
                    .header("x-hwid", hwid)
                    .header("x-device-os", app.vpn.client.platform.DesktopPlatform.deviceOs)
                    .header("x-ver-os", System.getProperty("os.version").orEmpty().filter { it.code in 32..126 })
                    .header("x-device-model", "PC")
                    .build()
                subscriptionHttp.newCall(request).execute().use { r ->
                    if (r.header("x-hwid-max-devices-reached").equals("true", ignoreCase = true)) throw DeviceLimitReached()
                    if (!r.isSuccessful) throw ApiException(r.code, if (r.code == 403 || r.code == 404) "Подписка не найдена или превышен лимит устройств." else "Сервер подписки вернул ошибку ${r.code}.")
                    val (body, parsed) = r.subscriptionPayload(subscriptionHttp, r.request.url.host == request.url.host)
                    if (parsed.nodes.isEmpty()) throw ApiException(0, "В подписке нет поддерживаемых серверов.")
                    val headers = r.headers.toMultimap().mapValues { it.value.first() }.mapKeys { it.key.lowercase() }
                    synchronized(accountCacheLock) {
                        if (expectedGeneration != accountGeneration) throw CancellationException("Account changed")
                        store.put(KEY_SUB_CACHE, body)
                        store.put(KEY_SUB_META, SubscriptionParser.encodeMetaHeaders(headers))
                        store.put(KEY_SUB_URL, url)
                    }
                    parsed to SubscriptionParser.parseMeta(headers)
                }
            } catch (e: java.io.IOException) {
                throw ApiException(0, "Не удалось загрузить серверы. Проверьте интернет.")
            }
        }
        if (expectedGeneration != accountGeneration) throw CancellationException("Account changed")
        val before = _state.value.selectedNode
        _state.update {
            it.copy(nodes = loaded.first.nodes, skippedNodes = loaded.first.skipped, meta = loaded.second, fromCache = false, subscriptionUpdatedAt = System.currentTimeMillis())
        }
        // Если панель сменила настройки подключённого сервера, старый туннель перестал бы работать.
        val after = _state.value.selectedNode
        if (tunnel.value is TunnelState.Connected && before != null && after != null && (before.outbound != after.outbound || before.profile != after.profile)) connect()
    }

    /** Те же пороги, что на Android. Пока приложение открыто или свёрнуто в трей, проверка идёт каждые 6 часов. */
    private fun checkExpiry(subs: List<Subscription>) {
        val cfg = _config.value
        if (!cfg.notificationsEnabled) return
        val sent = store.get(KEY_SENT)?.let { raw -> runCatching { Json.parse(raw).asList().filterIsInstance<String>() }.getOrNull() }.orEmpty().toMutableSet()
        val before = sent.size
        val now = System.currentTimeMillis() / 1000
        for (s in subs) {
            val end = parseIsoEpochSeconds(s.endDate) ?: continue
            val notice = ExpiryPlanner.plan(ExpiryWatch(s.id, s.displayName, end), now, cfg.expirySettings, sent) ?: continue
            notify(cfg.notificationTitle, ExpiryPlanner.render(if (notice.expired) cfg.notificationExpired else cfg.notificationExpiring, notice))
            sent += notice.keys
        }
        if (sent.size != before) store.put(KEY_SENT, Json.write(sent.toList().takeLast(200)))
    }

    private fun clearAccountView() {
        communityRequest++
        startupJob?.cancel()
        tunnelController.stop()
        synchronized(accountCacheLock) {
            accountGeneration++
            for (key in listOf(KEY_SUB_CACHE, KEY_SUB_META, KEY_SUB_URL, KEY_NODE, KEY_SUB, KEY_SENT)) store.put(key, null)
        }
        _state.update { it.copy(subscriptionOnly = cabinet.subscriptionOnly, profile = null, balance = null, telegramLinked = null, extraOptions = null,
            subscriptions = emptyList(), selectedSubscriptionId = null, subscriptionsLoaded = false, nodes = emptyList(),
            selectedNodeId = null, meta = null, pings = emptyMap(), subscriptionUpdatedAt = null,
            options = null, methods = emptyList(), trial = null, referralInfo = null, rouletteInfo = null,
            rouletteResult = null, rouletteEnabled = false, tickets = emptyList(), openTicket = null,
            devices = emptyList(), deviceOffers = emptyList(), devicesLoaded = false,
            deviceLimitSubscription = null, deviceLimitDismissed = false,
            confirmationText = null, emailCodeRequired = false, authCodeRequired = false, passwordResetEmail = null) }
    }
    fun loginEmail(email: String, password: String) = action {
        cabinet.loginEmail(email.trim(), password)
        clearAccountView()
        refresh()
    }

    fun requestPasswordReset(email: String) = action {
        val address = email.trim()
        cabinet.requestPasswordReset(address)
        _state.update { it.copy(passwordResetEmail = address) }
    }

    fun closePasswordReset() = _state.update { it.copy(passwordResetEmail = null) }

    fun resetPassword(code: String, password: String) = action {
        val email = _state.value.passwordResetEmail ?: return@action
        cabinet.resetPassword(email, code, password)
        clearAccountView()
        refresh()
    }

    fun loginKey(key: String) = action {
        cabinet.loginKey(key)
        clearAccountView()
        refresh()
    }

    fun register(email: String, password: String) = action {
        _state.update { it.copy(verificationSent = false) }
        val signedIn = cabinet.register(email.trim(), password)
        if (signedIn) { clearAccountView(); refresh() } else _state.update { it.copy(verificationSent = true) }
    }

    fun verifyRegistration(link: String) = action {
        cabinet.verifyRegistration(link)
        clearAccountView()
        _state.update { it.copy(verificationSent = false, authCodeRequired = false) }
        refresh()
    }

    fun loadNews() {
        scope.launch {
            _state.update { it.copy(newsLoading = true) }
            val list = posts.fetch().orEmpty()
            val bot = quiet { cabinet.news() }.orEmpty()
            _state.update { it.copy(news = NewsMapper.merge(list, bot), newsLoading = false) }
        }
    }

    fun openNews(item: NewsItem) {
        _state.update { it.copy(openNews = item) }
        val slug = item.slug
        if (item.body == null && slug != null) {
            scope.launch {
                val body = quiet { cabinet.newsBody(slug) } ?: "Не удалось загрузить новость."
                _state.update { s -> if (s.openNews?.id == item.id) s.copy(openNews = item.copy(body = body)) else s }
            }
        }
    }

    fun closeNews() = _state.update { it.copy(openNews = null) }
    fun dismissNewsAlert() = _state.update { it.copy(newsAlerts = it.newsAlerts.drop(1)) }

    fun loadDevices() {
        val sub = _state.value.subscription ?: return
        scope.launch {
            _state.update { it.copy(devicesLoading = true, devicesError = null, currentHwid = store.get(KEY_HWID)) }
            try {
                val list = cabinet.devices(sub)
                val offers = quiet { cabinet.deviceOffers(sub) }.orEmpty()
                _state.update { it.copy(devices = list, deviceOffers = offers, devicesLoaded = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(devicesError = errorText(e)) }
            } finally {
                _state.update { it.copy(devicesLoading = false) }
            }
        }
    }

    fun deleteDevice(device: DeviceInfo) = action {
        val sub = _state.value.subscription ?: return@action
        cabinet.deleteDevice(sub, device.hwid)
        show("Устройство удалено.")
        loadDevices()
    }

    fun dismissDeviceLimit() = _state.update { it.copy(deviceLimitDismissed = true) }

    fun clearDevices() = action {
        val state = _state.value
        val sub = state.subscription ?: return@action
        val retry = state.deviceLimitSubscription?.id == sub.id
        disconnect()
        try {
            val devices = cabinet.devices(sub).distinctBy { it.hwid }
            for (device in devices) cabinet.deleteDevice(sub, device.hwid)
            val remaining = cabinet.devices(sub)
            _state.update { it.copy(devices = remaining, devicesLoaded = true) }
            if (remaining.isNotEmpty()) throw ApiException(0, "Часть устройств осталась. Обновите список и повторите очистку.")
            if (retry && _state.value.selectedSubscriptionId == sub.id) {
                loadNodes(sub)
            } else {
                show("Устройства очищены в сервисе.")
            }
        } finally { loadDevices() }
    }

    fun buyDevices(offer: DeviceOffer) = action {
        val sub = _state.value.subscription ?: return@action
        show(cabinet.buyDevices(sub, offer))
        refresh()
        loadDevices()
    }

    fun loginTelegram(openLink: (String) -> Unit) {
        telegramJob?.cancel()
        telegramJob = scope.launch {
            _state.update { it.copy(telegramWaiting = true) }
            try {
                val login = cabinet.requestTelegramLogin()
                openLink(login.url)
                cabinet.awaitTelegramLogin(login)
        clearAccountView()
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: app.vpn.client.data.UserConfirmationRequired) {
                _state.update { it.copy(confirmationText = e.text) }
            } catch (e: app.vpn.client.data.EmailCodeRequired) {
                _state.update { it.copy(emailCodeRequired = true) }
            } catch (e: app.vpn.client.data.AuthCodeRequired) {
                _state.update { it.copy(authCodeRequired = true) }
            } catch (e: Exception) {
                show(errorText(e))
            } finally {
                _state.update { it.copy(telegramWaiting = false) }
            }
        }
    }

    fun cancelTelegram() {
        telegramJob?.cancel()
    }

    fun logout() {
        cancelResume()
        communityRequest++
        startupJob?.cancel()
        tunnelController.stop()
        cabinet.logout()
        cabinetToken = null
        cabinetWindow.clearData()
        for (key in listOf(KEY_SUB_CACHE, KEY_SUB_META, KEY_SUB_URL, KEY_NODE, KEY_SUB, KEY_SENT)) store.put(key, null)
        _state.value = UiState(configReady = true, mode = _state.value.mode, autoStartEnabled = _state.value.autoStartEnabled, bypassApps = _state.value.bypassApps, onlySelected = _state.value.onlySelected)
    }

    fun refreshRunningApps() {
        scope.launch {
            val apps = withContext(Dispatchers.IO) { runCatching { RunningApps.list() }.getOrDefault(emptyList()) }
            _state.update { it.copy(runningApps = apps) }
        }
    }

    private var bypassApply: Job? = null

    /** Настройка хранится на этом компьютере. Подключение обновляется не сразу, чтобы несколько переключений дали один перезапуск. */
    fun setOnlySelected(enabled: Boolean) {
        if (tunnel.value is TunnelState.Connected || tunnel.value is TunnelState.Connecting) {
            show("Отключите VPN перед сменой режима приложений.")
            return
        }
        val key = if (enabled) "included_apps" else KEY_BYPASS
        val saved = store.get(key)?.let { runCatching { Json.parse(it).asList().filterIsInstance<String>().toSet() }.getOrNull() }.orEmpty()
        store.put("include_only", enabled.toString())
        _state.update { it.copy(onlySelected = enabled, bypassApps = saved) }
    }

    fun toggleBypass(name: String) {
        val now = _state.value.bypassApps.let { if (name in it) it - name else it + name }
        if (_state.value.onlySelected && now.isEmpty() && (tunnel.value is TunnelState.Connected || tunnel.value is TunnelState.Connecting)) {
            show("Сначала отключите VPN или выберите другое приложение.")
            return
        }
        store.put(if (_state.value.onlySelected) "included_apps" else KEY_BYPASS, Json.write(now.toList()))
        _state.update { it.copy(bypassApps = now) }
        bypassApply?.cancel()
        bypassApply = scope.launch {
            delay(1200)
            if (tunnel.value is TunnelState.Connected || tunnel.value is TunnelState.Connecting) connect()
        }
    }

    fun setAutoStart(enabled: Boolean) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) { app.vpn.client.data.DesktopStartup.configure(enabled) }
            if (saved) {
                store.put("autostart_enabled", enabled.toString())
                _state.update { it.copy(autoStartEnabled = enabled) }
            } else show("Не удалось изменить автозапуск приложения.")
        }
    }

    fun setMode(mode: TunnelMode) {
        store.put(KEY_MODE, if (mode == TunnelMode.TUN) "tun" else "proxy")
        _state.update { it.copy(mode = mode) }
        if (tunnel.value is TunnelState.Connected || tunnel.value is TunnelState.Connecting) connect()
    }

    fun selectSubscription(id: String) {
        store.put(KEY_SUB, id)
        _state.update { it.copy(selectedSubscriptionId = id, deviceLimitSubscription = null,
                subscriptionUpdatedAt = it.subscriptionUpdatedAt.takeIf { _ -> it.selectedSubscriptionId == id }) }
        refresh()
    }

    fun selectNode(node: ServerNode) {
        store.put(KEY_NODE, node.id)
        _state.update { it.copy(selectedNodeId = node.id) }
        if (tunnel.value is TunnelState.Connected || tunnel.value is TunnelState.Connecting) connect()
    }

    fun connect() {
        if (_state.value.deviceLimitSubscription != null) return
        if (_state.value.refreshing && tunnel.value !is TunnelState.Connected && tunnel.value !is TunnelState.Connecting) {
            show("Подождите, пока загрузится подписка.")
            return
        }
        val node = _state.value.selectedNode
        if (node == null) {
            show(if (_state.value.subscription == null) "Сначала оформите подписку." else "Серверы ещё не загружены.")
            return
        }
        val current = _state.value
        if (current.onlySelected && current.mode == TunnelMode.TUN && current.bypassApps.isEmpty()) {
            show("Выберите хотя бы одно приложение для VPN.")
            return
        }
        val processes = if (current.onlySelected && current.mode == TunnelMode.PROXY) emptySet() else current.bypassApps
        cancelResume()
        tunnelController.start(ServerPing.automaticProfile(node, _state.value.nodes, _state.value.pings), _config.value, current.mode, processes, current.nodes, current.onlySelected)
    }

    fun disconnect() { cancelResume(); startupJob?.cancel(); tunnelController.stop() }

    fun pingAll() = probeServers(_state.value.nodes)

    fun pingOne(node: ServerNode) {
        scope.launch {
            val before = _state.value
            measure(node)
            if (pingBatch?.isActive != true) availabilityChanged(before)
        }
    }

    private fun probeServers(nodes: List<ServerNode>) {
        if (pingBatch?.isActive == true) return
        pingBatch = scope.launch {
            val before = _state.value
            val limit = Semaphore(8)
            kotlinx.coroutines.coroutineScope {
                nodes.forEach { node -> launch { limit.withPermit { measure(node) } } }
            }
            availabilityChanged(before)
        }
    }

    private fun availabilityChanged(before: UiState) {
        val after = _state.value
        if (!loggedIn.value || before.selectedSubscriptionId != after.selectedSubscriptionId) return
        if (ServerPing.unavailable(before.nodes, before.pings).map { it.id }.toSet() ==
            ServerPing.unavailable(after.nodes, after.pings).map { it.id }.toSet()) return

        val selected = after.selectedNode
        if (selected != null && ActiveVpnHost.isAutomatic(selected.name) && tunnel.value is TunnelState.Connected &&
            ServerPing.automaticProfile(selected, after.nodes, before.pings) != ServerPing.automaticProfile(selected, after.nodes, after.pings)
        ) connect()

        if (availabilityRefresh?.isActive == true) return
        availabilityRefresh = scope.launch {
            while (_state.value.refreshing) delay(250)
            if (loggedIn.value && _state.value.selectedSubscriptionId == after.selectedSubscriptionId) refresh()
        }
    }

    private suspend fun measure(node: ServerNode) {
        val initial = _state.value
        if (node.id in initial.pinging) return
        _state.update { it.copy(pinging = it.pinging + node.id) }
        try {
            val ms = withContext(Dispatchers.IO) { ping(node) }
            _state.update {
                if (it.selectedSubscriptionId == initial.selectedSubscriptionId && node in it.nodes) {
                    it.copy(pings = it.pings + (node.id to ms))
                } else it
            }
        } finally {
            _state.update { it.copy(pinging = it.pinging - node.id) }
        }
    }

    private fun ping(node: ServerNode): Long? {
        val address = runCatching { InetSocketAddress(node.address, node.port) }.getOrNull()?.takeUnless { it.isUnresolved } ?: return null
        return (1..2).mapNotNull {
            runCatching {
                val start = System.nanoTime()
                Socket().use { socket -> socket.connect(address, 3000) }
                (System.nanoTime() - start) / 1_000_000
            }.getOrNull()
        }.minOrNull()
    }

    fun buy(tariff: Tariff, period: TariffPeriod) = action {
        val selected = _state.value.subscription
        if (selected?.isSecondary == true && selected.tariffId != tariff.id) throw ApiException(0, "Для продления дополнительной подписки выберите её текущий тариф.")
        show(cabinet.purchaseTariff(tariff, period, _state.value.subscription))
        refresh()
    }

    fun requestNativePage(path: String) { _state.update { it.copy(openNativePage = path) } }
    fun consumeNativePage() { _state.update { it.copy(openNativePage = null) } }
    private var communityRequest = 0
    fun loadCommunity(roulette: Boolean) {
        val request = ++communityRequest
        scope.launch {
            if (!loggedIn.value) return@launch
            _state.update { it.copy(communityLoading = true, communityError = null) }
            try {
                if (roulette) { val value = cabinet.rouletteInfo(); if (request == communityRequest && loggedIn.value) _state.update { it.copy(rouletteInfo = value) } }
                else { val value = cabinet.referralInfo(); if (request == communityRequest && loggedIn.value) _state.update { it.copy(referralInfo = value) } }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (request == communityRequest && loggedIn.value) _state.update { it.copy(communityError = errorText(e)) } }
            finally { if (request == communityRequest) _state.update { it.copy(communityLoading = false) } }
        }
    }
    fun spinRoulette(subscriptionId: String?) = action {
        val info = _state.value.rouletteInfo ?: throw ApiException(0, "Обновите рулетку.")
        if (!info.enabled || !info.canSpin) throw ApiException(0, "Следующая попытка пока недоступна.")
        if (subscriptionId != null && info.subscriptions.none { it.id == subscriptionId }) throw ApiException(0, "Выберите подписку из списка.")
        val result = cabinet.spinRoulette(subscriptionId)
        _state.update { it.copy(rouletteResult = result) }
        loadCommunity(true)
        refresh()
    }

    fun cancelRwConfirmation() = _state.update { it.copy(confirmationText = null, emailCodeRequired = false) }
    fun confirmRwAction() = action {
        show(cabinet.confirmAction())
        _state.update { it.copy(confirmationText = null, rouletteResult = cabinet.lastRouletteResult() ?: it.rouletteResult) }
        refresh()
        loadCommunity(true)
    }
    fun confirmRwEmail(code: String) = action {
        show(cabinet.confirmEmail(code))
        _state.update { it.copy(emailCodeRequired = false) }
        refreshCabinet()
    }
    fun linkEmail(email: String) = action {
        show(cabinet.requestLinkEmail(email))
        refreshCabinet()
    }
    fun changePassword(current: String, fresh: String) = action {
        if (fresh.length < 8 || fresh.length > 128) throw ApiException(0, "Пароль должен содержать от 8 до 128 символов.")
        show(cabinet.updatePassword(current, fresh))
        refreshCabinet()
    }
    fun buyExtraOption(option: app.vpn.core.ExtraOption, subscription: Subscription) = action {
        if (_state.value.extraOptions?.enabled != true || _state.value.subscriptions.none { it.id == subscription.id && it.isUsable }) throw ApiException(0, "Обновите подписки перед покупкой опции.")
        show(cabinet.buyExtraOption(subscription, option))
        refresh()
    }

    fun linkTelegram() = action {
        val url = cabinet.requestTelegramLink() ?: throw ApiException(0, "Привязка Telegram недоступна.")
        _state.update { it.copy(paymentUrl = url) }
    }

    fun topUp(amount: Long, method: PaymentMethod) = action {
        val kopeks = amount * 100
        if (kopeks < method.minKopeks) throw ApiException(0, "Минимальная сумма: ${method.minKopeks / 100}.")
        if (method.maxKopeks > 0 && kopeks > method.maxKopeks) throw ApiException(0, "Максимальная сумма: ${method.maxKopeks / 100}.")
        val url = cabinet.createTopUp(amount, method)
        _state.update { it.copy(paymentUrl = url) }
    }

    fun activatePromo(code: String) = action {
        show(cabinet.activatePromo(code.trim()))
        refresh()
    }

    fun activateTrial() = action {
        val trial = _state.value.trial?.takeIf { it.available } ?: return@action
        cabinet.activateTrial(trial)
        _state.update { it.copy(trial = null) }
        show("Пробный период подключён.")
        refresh()
    }

    fun loadTickets() {
        scope.launch {
            _state.update { it.copy(supportLoading = true, supportError = null) }
            try {
                val list = cabinet.tickets()
                _state.update { it.copy(tickets = list) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(supportError = errorText(e)) }
            } finally {
                _state.update { it.copy(supportLoading = false) }
            }
        }
    }

    fun openTicket(id: String, quiet: Boolean = false) {
        scope.launch {
            try {
                val detail = cabinet.ticket(id)
                _state.update { s -> if (quiet && s.openTicket?.ticket?.id != id) s else s.copy(openTicket = detail) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!quiet) show(errorText(e))
            }
        }
    }

    fun closeTicket() {
        _state.update { it.copy(openTicket = null) }
        loadTickets()
    }

    fun createTicket(title: String, message: String, onDone: () -> Unit) = action {
        val id = cabinet.createTicket(title, message.trim())
        onDone()
        loadTickets()
        if (id.isNotEmpty()) _state.update { it.copy(openTicket = cabinet.ticket(id)) }
    }

    fun sendTicketMessage(id: String, message: String, onDone: () -> Unit) = action {
        cabinet.sendTicketMessage(id, message.trim())
        onDone()
        _state.update { it.copy(openTicket = cabinet.ticket(id)) }
    }

    private companion object {
        const val KEY_CONFIG = "config_body"
        const val POST_POLL_MIN_MS = 25_000L
        const val KEY_NODE = "selected_node"
        const val KEY_SUB = "selected_subscription"
        const val KEY_SUB_META = "subscription_meta_headers"
        const val KEY_SUB_CACHE = "subscription_cache"
        const val KEY_SUB_URL = "subscription_url"
        const val KEY_MODE = "tunnel_mode"
        const val KEY_BYPASS = "bypass_apps"
        const val KEY_HWID = "hwid"
        const val KEY_SENT = "expiry_sent"
    }
}

// GetTickCount64 includes suspended time, QueryUnbiasedInterruptTime excludes it.
// Changes to wall-clock time and a busy UI thread must not restart a working tunnel.
private interface SleepClock : com.sun.jna.win32.StdCallLibrary {
    fun GetTickCount64(): Long
    fun QueryUnbiasedInterruptTime(value: com.sun.jna.ptr.LongByReference): Boolean
}
private val sleepClock by lazy { runCatching { com.sun.jna.Native.load("kernel32", SleepClock::class.java) }.getOrNull() }
private fun windowsSleepMillis(): Long? = runCatching {
    val clock = sleepClock ?: return null
    val awake = com.sun.jna.ptr.LongByReference()
    if (!clock.QueryUnbiasedInterruptTime(awake)) return null
    clock.GetTickCount64() - awake.value / 10_000
}.getOrNull()
