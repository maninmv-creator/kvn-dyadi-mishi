package app.vpn.client.ui

import android.app.Application
import app.vpn.client.BuildConfig
import app.vpn.client.vpn.RouteProbe
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.vpn.client.VpnApp
import app.vpn.client.data.DeviceLimitReached
import app.vpn.client.data.ApiException
import app.vpn.client.data.LoadedSubscription
import app.vpn.client.notify.AdminPostNotifications
import app.vpn.client.vpn.Tunnel
import app.vpn.core.ServerPing
import app.vpn.core.ActiveVpnHost
import app.vpn.core.Json
import app.vpn.core.asList
import app.vpn.core.PingConfig
import app.vpn.core.Speed
import libv2ray.Libv2ray
import app.vpn.core.SpeedSampler
import app.vpn.core.NewsItem
import app.vpn.core.NewsMapper
import kotlinx.coroutines.delay
import app.vpn.core.AppUpdate
import app.vpn.client.vpn.TunnelState
import app.vpn.client.vpn.XrayVpnService
import app.vpn.core.Balance
import app.vpn.core.DeviceInfo
import app.vpn.core.LegalDocs
import app.vpn.core.DeviceOffer
import app.vpn.core.PaymentMethod
import app.vpn.core.PurchaseOptions
import app.vpn.core.ServerNode
import app.vpn.core.Subscription
import app.vpn.core.SubscriptionImport
import app.vpn.core.SubscriptionKey
import app.vpn.core.SupportTicket
import app.vpn.core.SupportTicketDetail
import app.vpn.core.Tariff
import app.vpn.core.TariffPeriod
import app.vpn.core.TrialInfo
import app.vpn.core.SubscriptionMeta
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class UiState(
    val subscriptionOnly: Boolean = false,
    val configReady: Boolean = false,
    val configFailed: Boolean = false,
    val rouletteEnabled: Boolean = false,
    val subscriptionsLoaded: Boolean = false,
    val installedApps: List<InstalledApp> = emptyList(),
    val bypassApps: Set<String> = emptySet(),
    val speed: Speed? = null,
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
    val openCabinet: Boolean = false,
    val openNewsTab: Boolean = false,
    val verificationSent: Boolean = false,
    val passwordResetEmail: String? = null,
    val authCodeRequired: Boolean = false,
    val confirmationText: String? = null,
    val emailCodeRequired: Boolean = false,
    val loginOpening: Int = 0,
    val news: List<NewsItem> = emptyList(),
    val newsLoading: Boolean = false,
    val openNews: NewsItem? = null,
    val newsAlerts: List<NewsItem> = emptyList(),
    val tickets: List<SupportTicket> = emptyList(),
    val openTicket: SupportTicketDetail? = null,
    val supportLoading: Boolean = false,
    val supportError: String? = null,
    val update: AppUpdate? = null,
    val updateChecking: Boolean = false,
    val updateCheckFailed: String? = null,
    val updateCheckedAt: Long? = null,
    val openUpdatesTab: Boolean = false,
    val updateDownload: UpdateDownloadState = UpdateDownloadState(null, false, null),
    val coreVersion: String? = null,
    val legal: LegalDocs? = null,
    val devices: List<DeviceInfo> = emptyList(),
    val deviceOffers: List<DeviceOffer> = emptyList(),
    val devicesLoading: Boolean = false,
    val devicesLoaded: Boolean = false,
    val devicesError: String? = null,
    val currentHwid: String? = null,
    val subscriptionUpdatedAt: Long? = null,
    val message: String? = null,
    val paymentUrl: String? = null,
    val referralInfo: app.vpn.core.ReferralInfo? = null,
    val rouletteInfo: app.vpn.core.RouletteInfo? = null,
    val rouletteResult: app.vpn.core.RouletteResult? = null,
    val openNativePage: String? = null,
    val communityLoading: Boolean = false,
    val communityError: String? = null,
) {
    val subscription: Subscription? get() = subscriptions.firstOrNull { it.id == selectedSubscriptionId }
    val selectedNode: ServerNode? get() = nodes.firstOrNull { it.id == selectedNodeId } ?: nodes.firstOrNull()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VpnApp
    val config = app.config.current
    val loggedIn = app.cabinet.loggedIn
    val profileApi get() = app.cabinet.profileApi
    val tunnel: StateFlow<TunnelState> = Tunnel.state

    private val _state = MutableStateFlow(UiState(subscriptionOnly = app.cabinet.subscriptionOnly, configReady = true, selectedNodeId = app.store.get(KEY_NODE), selectedSubscriptionId = app.store.get(KEY_SUB)))
    val state: StateFlow<UiState> = _state

    private var telegramJob: Job? = null
    private var lastRefresh = 0L

    private var pingBatch: Job? = null
    private val lastMissedPing = mutableMapOf<String, Pair<String?, ServerNode>>()
    private val homeVisible = MutableStateFlow(false)
    private val firstFrame = MutableStateFlow(false)
    private var backupOffset = 0

    init {
        viewModelScope.launch {
            val selectedNodeId = _state.map { it.selectedNode?.id }.distinctUntilChanged()
            combine(homeVisible, app.newsForeground, loggedIn, selectedNodeId) { home, foreground, logged, nodeId ->
                nodeId.takeIf { home && foreground && logged }
            }.distinctUntilChanged().collectLatest { nodeId ->
                if (nodeId == null) return@collectLatest
                while (true) {
                    val state = _state.value
                    if (!state.refreshing && state.deviceLimitSubscription == null && pingBatch?.isActive != true) {
                        val selected = state.selectedNode
                        val connected = tunnel.value as? TunnelState.Connected
                        if (selected != null && connected != null && ActiveVpnHost.isAutomatic(selected.name)) {
                            val current = state.nodes.firstOrNull { it.name == connected.activeHost } ?: selected
                            val before = _state.value
                            val success = measure(current)
                            val confirmedFailure = success == false && run {
                                delay(4_000)
                                measure(current) == false
                            }
                            if (confirmedFailure && _state.value.selectedNode?.id == selected.id) {
                                probeServers(_state.value.nodes, before)
                            } else if (success == true && _state.value.selectedNode?.id == selected.id) {
                                val backups = state.nodes.filter { it.id != current.id && !ActiveVpnHost.isAutomatic(it.name) }
                                repeat(minOf(2, backups.size)) {
                                    measure(backups[backupOffset % backups.size])
                                    backupOffset = (backupOffset + 1) % backups.size
                                }
                            }
                        } else if (selected != null) {
                            measure(selected)
                        }
                    }
                    delay(if (app.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true) 180_000 else 90_000)
                }
            }
        }
        // Сохранённые серверы видны сразу, пока подписка обновляется по сети.
        app.subscriptions.cached()?.takeIf { loggedIn.value }?.let { c ->
            _state.update { it.copy(nodes = c.parsed.nodes, skippedNodes = c.parsed.skipped, meta = c.meta, fromCache = true) }
        }
        val savedBypass = app.store.get(XrayVpnService.KEY_BYPASS)?.let { raw -> runCatching { Json.parse(raw).asList().filterIsInstance<String>().toSet() }.getOrNull() }.orEmpty()
        _state.update { it.copy(bypassApps = savedBypass) }
        viewModelScope.launch {
            val uid = android.os.Process.myUid()
            combine(homeVisible, app.newsForeground, tunnel) { home, foreground, connection ->
                (connection as? TunnelState.Connected)?.engine?.takeIf { home && foreground }
            }.distinctUntilChanged().collectLatest { engine ->
                _state.update { it.copy(speed = null) }
                if (engine == null) return@collectLatest
                val sampler = SpeedSampler()
                while (true) {
                    val rx = android.net.TrafficStats.getUidRxBytes(uid)
                    val tx = android.net.TrafficStats.getUidTxBytes(uid)
                    if (rx >= 0 && tx >= 0) {
                        val speed = sampler.add(rx, tx, android.os.SystemClock.elapsedRealtime())
                        _state.update { it.copy(speed = speed) }
                    } else {
                        sampler.reset()
                        _state.update { it.copy(speed = null) }
                    }
                    delay(1000)
                }
            }
        }
        viewModelScope.launch {
            combine(app.newsForeground, firstFrame) { foreground, drawn -> foreground && drawn }
                .distinctUntilChanged().collectLatest { foreground ->
                if (!foreground) return@collectLatest
                while (app.newsForeground.value) {
                    val posts = app.posts.fetch()
                    if (posts != null && app.newsForeground.value) {
                        val unseen = app.posts.takeUnseen(posts).filterNot { it.news && app.cabinet.subscriptionOnly }
                        val news = if (loggedIn.value) unseen.filter { it.news } else emptyList()
                        if (news.isNotEmpty()) _state.update { it.copy(newsAlerts = it.newsAlerts + news.map { post -> post.toNews() }) }
                        (unseen - news.toSet()).forEach { AdminPostNotifications.show(app, it) }
                    }
                    delay(POST_POLL_MIN_MS + kotlin.random.Random.nextLong(POST_POLL_MIN_MS))
                }
            }
        }
    }

    fun setHomeVisible(visible: Boolean) { homeVisible.value = visible }

    fun afterFirstFrame() {
        if (!firstFrame.compareAndSet(expect = false, update = true)) return
        loadConfig()
        viewModelScope.launch {
            val goVersion = withContext(Dispatchers.IO) {
                runCatching { app.assets.open("core-version.txt").bufferedReader().use { it.readText().trim() } }.getOrNull()
            }
            _state.update { it.copy(coreVersion = listOfNotNull("Rust ${BuildConfig.RUST_CORE_VERSION}", goVersion?.let { v -> "Go $v" }).joinToString(" · ")) }
            delay(2_000)
            checkUpdate()
        }
    }

    fun loadConfig() {
        _state.update { it.copy(configFailed = false) }
        viewModelScope.launch {
            try {
                app.config.refresh()
                app.cabinet.syncBackend()
                if (loggedIn.value) refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                show("Не удалось обновить настройки. Используются сохранённые настройки приложения.")
            } finally {
                _state.update { it.copy(configReady = true, configFailed = false) }
            }
        }
    }

    /** Ошибка связи не сбрасывает уже найденное обновление: обязательное останется обязательным. */
    fun checkUpdate() {
        if (_state.value.updateChecking) return
        viewModelScope.launch {
            _state.update { it.copy(updateChecking = true, updateCheckFailed = null) }
            try {
                val found = app.updates.fetch()
                _state.update {
                    it.copy(
                        update = found,
                        updateCheckedAt = System.currentTimeMillis(),
                        updateDownload = if (found?.sha256 == it.update?.sha256) it.updateDownload
                            else UpdateDownloadState(null, false, null),
                    )
                }
                if (found != null && _state.value.updateDownload.error == null) downloadUpdate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(updateCheckFailed = errorText(e)) }
            } finally {
                _state.update { it.copy(updateChecking = false) }
            }
        }
    }

    fun requestUpdates() = _state.update { it.copy(openUpdatesTab = true) }
    fun consumeOpenUpdates() = _state.update { it.copy(openUpdatesTab = false) }

    fun redownloadUpdate() {
        _state.update { it.copy(updateDownload = UpdateDownloadState(null, false, null)) }
        downloadUpdate()
    }

    fun downloadUpdate() {
        val state = _state.value
        val update = state.update ?: return
        if (state.updateDownload.ready || state.updateDownload.progress != null) return
        _state.update { it.copy(updateDownload = UpdateDownloadState(0, false, null)) }
        viewModelScope.launch {
            fun publish(download: UpdateDownloadState) = _state.update {
                if (it.update?.sha256 == update.sha256) it.copy(updateDownload = download) else it
            }
            try {
                app.updates.download(update) { progress -> publish(UpdateDownloadState(progress, false, null)) }
                publish(UpdateDownloadState(null, true, null))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publish(UpdateDownloadState(null, false, errorText(failure)))
            }
        }
    }

    fun onResume() {
        if (!firstFrame.value) return
        if (loggedIn.value) refreshCabinet()
        if (_state.value.configReady && System.currentTimeMillis() - lastRefresh > 30_000) {
            checkUpdate()
            if (loggedIn.value) refresh() else lastRefresh = System.currentTimeMillis()
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }
    fun consumePaymentUrl() = _state.update { it.copy(paymentUrl = null) }
    internal fun show(message: String) = _state.update { it.copy(message = message) }

    fun onReopen() {
        _state.update { it.copy(loginOpening = it.loginOpening + 1) }
        if (loggedIn.value) refresh()
    }

    fun refresh() = refreshSubscription()

    fun checkServers() = refreshSubscription(checkServers = true)

    private fun refreshSubscription(checkServers: Boolean = false) {
        lastRefresh = System.currentTimeMillis()
        viewModelScope.launch {
            if (_state.value.refreshing) return@launch
            _state.update { it.copy(refreshing = true) }
            try {
                val subs = app.cabinet.subscriptions()
                val current = _state.value.selectedSubscriptionId
                val selected = subs.firstOrNull { it.id == current } ?: subs.firstOrNull { it.isUsable } ?: subs.firstOrNull()
                _state.update { it.copy(subscriptions = subs, selectedSubscriptionId = selected?.id, subscriptionsLoaded = true,
                    subscriptionUpdatedAt = it.subscriptionUpdatedAt.takeIf { _ -> it.selectedSubscriptionId == selected?.id }) }
                app.expiry.remember(subs)
                app.expiry.check()
                if (selected == null) useCachedNodes() else loadNodes(selected)
                if (checkServers && _state.value.deviceLimitSubscription == null) pingAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val cause = (e as? ApiException)?.cause
                val cabinetUnreachable = cause is java.io.IOException && cause !is javax.net.ssl.SSLException
                val direct = if (!cabinetUnreachable) null else app.subscriptions.savedUrl()?.let { url ->
                    quiet { app.subscriptions.load(url, config.value.subscriptionUserAgent) }?.takeUnless { it.fromCache }
                }
                if (direct != null) {
                    applyLoaded(direct)
                    if (checkServers) pingAll()
                } else {
                    useCachedNodes()
                    show(errorText(e))
                }
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
            loadCabinet()
        }
    }

    private suspend fun loadNodes(sub: Subscription) {
        val source = sub.subscriptionUrl?.takeIf { it.isNotBlank() } ?: app.cabinet.connectionUrl(sub)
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
        try {
            applyLoaded(app.subscriptions.load(url, config.value.subscriptionUserAgent))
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

    private fun applyLoaded(loaded: LoadedSubscription) {
        if (!app.subscriptions.isCurrent(loaded)) return
        val before = _state.value.selectedNode
        _state.update {
            it.copy(
                nodes = loaded.parsed.nodes, skippedNodes = loaded.parsed.skipped, meta = loaded.meta,
                fromCache = loaded.fromCache, subscriptionUpdatedAt = if (loaded.fromCache) it.subscriptionUpdatedAt else System.currentTimeMillis(),
            )
        }
        // Если панель сменила настройки подключённого сервера, старый туннель перестал бы работать.
        val after = _state.value.selectedNode
        if (tunnel.value is TunnelState.Connected && before != null && after != null && (before.outbound != after.outbound || before.profile != after.profile)) connect()
    }

    private fun clearNodes() {
        app.subscriptions.clear()
        _state.update { it.copy(nodes = emptyList(), skippedNodes = 0, meta = null, fromCache = false) }
    }

    private fun useCachedNodes() {
        val cached = app.subscriptions.cached() ?: return
        _state.update { it.copy(nodes = cached.parsed.nodes, skippedNodes = cached.parsed.skipped, meta = cached.meta, fromCache = true) }
    }

    /** Каждый раздел кабинета загружается отдельно: ошибка в одном не должна прятать остальные. */
    fun refreshCabinet() { viewModelScope.launch { loadCabinet() } }

    private suspend fun loadCabinet() {
        if (_state.value.cabinetLoading || !loggedIn.value || app.cabinet.subscriptionOnly) return
        _state.update { it.copy(cabinetLoading = true, profileLoading = true) }
        try {
            kotlinx.coroutines.coroutineScope {
                launch {
                    try {
                        kotlinx.coroutines.withTimeoutOrNull(20_000L) { quiet { app.cabinet.accountProfile() } }
                            ?.let { value -> if (loggedIn.value) _state.update { it.copy(profile = value, telegramLinked = value.telegramLinked) } }
                    } finally { _state.update { it.copy(profileLoading = false) } }
                }
                launch { quiet { app.cabinet.extraOptions() }?.let { value -> if (loggedIn.value) _state.update { it.copy(extraOptions = value) } } }
                launch { quiet { app.cabinet.balance() }?.let { value -> if (loggedIn.value) _state.update { it.copy(balance = value) } } }
                launch { quiet { app.cabinet.purchaseOptions() }?.let { value -> if (loggedIn.value) _state.update { it.copy(options = value) } } }
                launch { quiet { app.cabinet.paymentMethods() }?.let { value -> if (loggedIn.value) _state.update { it.copy(methods = value) } } }
                launch { quiet { app.cabinet.trialInfo() }?.let { value -> if (loggedIn.value) _state.update { it.copy(trial = value) } } }
                launch { quiet { app.cabinet.legalDocs() }?.let { value -> if (loggedIn.value) _state.update { it.copy(legal = value) } } }
                launch { quiet { app.cabinet.rouletteEnabled() }?.let { value -> if (loggedIn.value) _state.update { it.copy(rouletteEnabled = value) } } }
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

    private fun errorText(e: Exception) = (e as? ApiException)?.message ?: "Что-то пошло не так. Попробуйте ещё раз."

    private fun action(block: suspend () -> Unit) {
        viewModelScope.launch {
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

    private fun clearAccountView() {
        communityRequest++
        lastMissedPing.clear()
        Tunnel.stop(app)
        app.subscriptions.clear()
        app.expiry.clear()
        app.store.put(KEY_NODE, null)
        app.store.put(KEY_SUB, null)
        _state.update { it.copy(subscriptionOnly = app.cabinet.subscriptionOnly, profile = null, balance = null, telegramLinked = null, extraOptions = null,
            subscriptions = emptyList(), selectedSubscriptionId = null, subscriptionsLoaded = false, nodes = emptyList(),
            selectedNodeId = null, meta = null, pings = emptyMap(), subscriptionUpdatedAt = null,
            options = null, methods = emptyList(), trial = null, referralInfo = null, rouletteInfo = null,
            rouletteResult = null, rouletteEnabled = false, tickets = emptyList(), openTicket = null,
            devices = emptyList(), deviceOffers = emptyList(), devicesLoaded = false,
            deviceLimitSubscription = null, deviceLimitDismissed = false,
            confirmationText = null, emailCodeRequired = false, authCodeRequired = false, passwordResetEmail = null) }
    }
    fun loginEmail(email: String, password: String) = action {
        app.cabinet.loginEmail(email.trim(), password)
        clearAccountView()
        refresh()
    }

    fun requestPasswordReset(email: String) = action {
        val address = email.trim()
        app.cabinet.requestPasswordReset(address)
        _state.update { it.copy(passwordResetEmail = address) }
    }

    fun closePasswordReset() = _state.update { it.copy(passwordResetEmail = null) }

    fun resetPassword(code: String, password: String) = action {
        val email = _state.value.passwordResetEmail ?: return@action
        app.cabinet.resetPassword(email, code, password)
        clearAccountView()
        refresh()
    }

    fun loginKey(key: String) = action {
        app.cabinet.loginKey(key)
        clearAccountView()
        refresh()
    }

    fun register(email: String, password: String) = action {
        _state.update { it.copy(verificationSent = false) }
        val signedIn = app.cabinet.register(email.trim(), password)
        if (signedIn) { clearAccountView(); refresh() } else _state.update { it.copy(verificationSent = true) }
    }

    fun verifyRegistration(link: String) = action {
        app.cabinet.verifyRegistration(link)
        clearAccountView()
        _state.update { it.copy(verificationSent = false, authCodeRequired = false) }
        refresh()
    }

    fun loadNews() {
        viewModelScope.launch {
            _state.update { it.copy(newsLoading = true) }
            val posts = app.posts.fetch().orEmpty()
            val bot = quiet { app.cabinet.news() }.orEmpty()
            _state.update { it.copy(news = NewsMapper.merge(posts, bot), newsLoading = false) }
        }
    }

    fun openNews(item: NewsItem) {
        _state.update { it.copy(openNews = item) }
        val slug = item.slug
        if (item.body == null && slug != null) {
            viewModelScope.launch {
                val body = quiet { app.cabinet.newsBody(slug) } ?: "Не удалось загрузить новость."
                _state.update { s -> if (s.openNews?.id == item.id) s.copy(openNews = item.copy(body = body)) else s }
            }
        }
    }

    fun closeNews() = _state.update { it.copy(openNews = null) }
    fun dismissNewsAlert() = _state.update { it.copy(newsAlerts = it.newsAlerts.drop(1)) }

    fun requestNews() = _state.update { it.copy(openNewsTab = true) }
    fun consumeOpenNews() = _state.update { it.copy(openNewsTab = false) }

    fun loadDevices() {
        val sub = _state.value.subscription ?: return
        viewModelScope.launch {
            _state.update { it.copy(devicesLoading = true, devicesError = null, currentHwid = app.subscriptions.hwid) }
            try {
                val list = app.cabinet.devices(sub)
                val offers = quiet { app.cabinet.deviceOffers(sub) }.orEmpty()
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
        app.cabinet.deleteDevice(sub, device.hwid)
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
            val devices = app.cabinet.devices(sub).distinctBy { it.hwid }
            for (device in devices) app.cabinet.deleteDevice(sub, device.hwid)
            val remaining = app.cabinet.devices(sub)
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
        show(app.cabinet.buyDevices(sub, offer))
        refresh()
        loadDevices()
    }

    fun loginTelegram(openLink: (String) -> Unit) {
        telegramJob?.cancel()
        telegramJob = viewModelScope.launch {
            _state.update { it.copy(telegramWaiting = true) }
            try {
                val login = app.cabinet.requestTelegramLogin()
                openLink(login.url)
                app.cabinet.awaitTelegramLogin(login)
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

    suspend fun webCabinetToken(): String? = quiet { app.cabinet.webSessionToken() }

    fun loadInstalledApps() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { InstalledApps.list(app) }.getOrDefault(emptyList()) }
            _state.update { it.copy(installedApps = list) }
        }
    }

    private var bypassApply: Job? = null

    /** Выбор хранится на устройстве. Подключение обновляется не сразу, чтобы несколько переключений дали один перезапуск. */
    fun toggleBypass(packageName: String) {
        val now = _state.value.bypassApps.let { if (packageName in it) it - packageName else it + packageName }
        app.store.put(XrayVpnService.KEY_BYPASS, Json.write(now.toList()))
        _state.update { it.copy(bypassApps = now) }
        bypassApply?.cancel()
        bypassApply = viewModelScope.launch {
            delay(1200)
            if (tunnel.value is TunnelState.Connected || tunnel.value is TunnelState.Connecting) connect()
        }
    }

    fun logout() {
        communityRequest++
        Tunnel.stop(app)
        WebCabinet.clearData()
        app.cabinet.logout()
        app.subscriptions.clear()
        app.expiry.clear()
        app.store.put(XrayVpnService.KEY_SESSION, null)
        app.store.put(KEY_NODE, null)
        app.store.put(KEY_SUB, null)
        _state.value = UiState(configReady = true, bypassApps = _state.value.bypassApps)
    }

    fun selectSubscription(id: String) {
        app.store.put(KEY_SUB, id)
        _state.update { it.copy(selectedSubscriptionId = id, deviceLimitSubscription = null,
                subscriptionUpdatedAt = it.subscriptionUpdatedAt.takeIf { _ -> it.selectedSubscriptionId == id }) }
        refresh()
    }

    fun selectNode(node: ServerNode) {
        app.store.put(KEY_NODE, node.id)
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
        try {
            Tunnel.start(app, ServerPing.automaticProfile(node, _state.value.nodes, _state.value.pings), config.value, _state.value.nodes)
        } catch (e: Exception) {
            show("Не удалось применить настройки подключения.")
        }
    }

    fun disconnect() = Tunnel.stop(app)

    /** Лимит параллельных проверок зависит от ядра и режима проверки. */
    fun pingAll() = probeServers(_state.value.nodes, foreground = true)

    fun pingOne(node: ServerNode) {
        viewModelScope.launch { measure(node) }
    }

    private fun probeServers(nodes: List<ServerNode>, before: UiState = _state.value, foreground: Boolean = false) {
        if (pingBatch?.isActive == true) return
        pingBatch = viewModelScope.launch {
            val rust = (tunnel.value as? TunnelState.Connected)?.engine == "Rust"
            val proxy = nodes.any(::usesProxyPing)
            val limit = Semaphore(when {
                !proxy -> 8
                rust && foreground -> 5
                rust -> 3
                foreground -> 3
                else -> 2
            })
            kotlinx.coroutines.coroutineScope {
                nodes.forEach { node -> launch { limit.withPermit { measure(node) } } }
            }
            confirmAvailabilityChange(before)
        }
    }

    private suspend fun confirmAvailabilityChange(before: UiState) {
        val after = _state.value
        if (!loggedIn.value || before.selectedSubscriptionId != after.selectedSubscriptionId) return
        val selected = after.selectedNode ?: return
        val connection = tunnel.value as? TunnelState.Connected ?: return
        if (!ActiveVpnHost.isAutomatic(selected.name) || connection.serverName != selected.name) return
        val oldProfile = ServerPing.automaticProfile(selected, after.nodes, before.pings)
        if (oldProfile == ServerPing.automaticProfile(selected, after.nodes, after.pings)) return
        val active = after.nodes.firstOrNull { it.name == connection.activeHost } ?: selected
        if (after.pings[active.id] != null) return
        delay(4_000)
        if (measure(active) != false) return
        val latest = _state.value
        if (tunnel.value == connection && latest.selectedSubscriptionId == after.selectedSubscriptionId &&
            latest.selectedNode == selected && ServerPing.automaticProfile(selected, latest.nodes, latest.pings) != oldProfile
        ) connect()
    }

    private suspend fun measure(node: ServerNode): Boolean? {
        // WireGuard uses UDP and has no Xray outbound for the HTTP probe.
        if ("ipc" in node.outbound) return null
        val initial = _state.value
        if (node.id in initial.pinging) return null
        _state.update { it.copy(pinging = it.pinging + node.id) }
        try {
            val ms = withContext(Dispatchers.IO) { ping(node) }
            val latest = _state.value
            if (latest.selectedSubscriptionId != initial.selectedSubscriptionId || node !in latest.nodes) return null
            val key = initial.selectedSubscriptionId to node
            val confirmedMiss = ms == null && lastMissedPing[node.id] == key
            if (ms == null) lastMissedPing[node.id] = key else lastMissedPing.remove(node.id)
            if (ms != null || confirmedMiss || node.id !in latest.pings) {
                _state.update { it.copy(pings = it.pings + (node.id to ms)) }
            }
            return ms != null
        } finally {
            _state.update { it.copy(pinging = it.pinging - node.id) }
        }
    }

    private fun usesProxyPing(node: ServerNode): Boolean =
        config.value.pingMethod == "get" || node.profile != null || node.protocol.equals("hysteria", ignoreCase = true)

    private suspend fun ping(node: ServerNode): Long? {
        val cfg = config.value
        if (!usesProxyPing(node)) return tcpPing(node)
        Tunnel.activeMeasure?.let { return it(node, cfg) }
        val configJson = Json.write(PingConfig.forDelay(cfg.raw, node.outbound, node.profile))
        return RouteProbe.measure(RouteProbe.preferredUrl(cfg.pingUrl), false) { url, _ ->
            runCatching { Libv2ray.measureOutboundDelay(configJson, url, 0) }.getOrNull()?.takeIf { it >= 0 }
        }
    }

    /** Время установки TCP-соединения с сервером. Лучшая из двух попыток, DNS в замер не входит. */
    private fun tcpPing(node: ServerNode): Long? {
        val address = runCatching { InetSocketAddress(node.address, node.port) }.getOrNull()?.takeUnless { it.isUnresolved } ?: return null
        return (1..2).mapNotNull {
            runCatching {
                val start = System.nanoTime()
                Socket().use { socket -> socket.connect(address, 3000) }
                (System.nanoTime() - start) / 1_000_000
            }.getOrNull()
        }.minOrNull()
    }

    fun loadTickets() {
        viewModelScope.launch {
            _state.update { it.copy(supportLoading = true, supportError = null) }
            try {
                val list = app.cabinet.tickets()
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

    /** Тихое обновление открытой переписки: ошибка сети не должна мешать читать сообщения. */
    fun openTicket(id: String, quiet: Boolean = false) {
        viewModelScope.launch {
            try {
                val detail = app.cabinet.ticket(id)
                // Пока шёл запрос, пользователь мог закрыть эту переписку.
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
        val id = app.cabinet.createTicket(title, message.trim())
        onDone()
        loadTickets()
        if (id.isNotEmpty()) _state.update { it.copy(openTicket = app.cabinet.ticket(id)) }
    }

    fun sendTicketMessage(id: String, message: String, onDone: () -> Unit) = action {
        app.cabinet.sendTicketMessage(id, message.trim())
        onDone()
        _state.update { it.copy(openTicket = app.cabinet.ticket(id)) }
    }

    fun requestCabinet() = _state.update { it.copy(openCabinet = true) }
    fun consumeOpenCabinet() = _state.update { it.copy(openCabinet = false) }

    fun buy(tariff: Tariff, period: TariffPeriod) = action {
        val selected = _state.value.subscription
        if (selected?.isSecondary == true && selected.tariffId != tariff.id) throw ApiException(0, "Для продления дополнительной подписки выберите её текущий тариф.")
        show(app.cabinet.purchaseTariff(tariff, period, _state.value.subscription))
        refresh()
    }

    fun requestNativePage(path: String) { _state.update { it.copy(openNativePage = path) } }
    fun consumeNativePage() { _state.update { it.copy(openNativePage = null) } }
    private var communityRequest = 0
    fun loadCommunity(roulette: Boolean) {
        val request = ++communityRequest
        viewModelScope.launch {
            if (!loggedIn.value) return@launch
            _state.update { it.copy(communityLoading = true, communityError = null) }
            try {
                if (roulette) { val value = app.cabinet.rouletteInfo(); if (request == communityRequest && loggedIn.value) _state.update { it.copy(rouletteInfo = value) } }
                else { val value = app.cabinet.referralInfo(); if (request == communityRequest && loggedIn.value) _state.update { it.copy(referralInfo = value) } }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (request == communityRequest && loggedIn.value) _state.update { it.copy(communityError = errorText(e)) } }
            finally { if (request == communityRequest) _state.update { it.copy(communityLoading = false) } }
        }
    }
    fun spinRoulette(subscriptionId: String?) = action {
        val info = _state.value.rouletteInfo ?: throw ApiException(0, "Обновите рулетку.")
        if (!info.enabled || !info.canSpin) throw ApiException(0, "Следующая попытка пока недоступна.")
        if (subscriptionId != null && info.subscriptions.none { it.id == subscriptionId }) throw ApiException(0, "Выберите подписку из списка.")
        val result = app.cabinet.spinRoulette(subscriptionId)
        _state.update { it.copy(rouletteResult = result) }
        loadCommunity(true)
        refresh()
    }

    fun cancelRwConfirmation() = _state.update { it.copy(confirmationText = null, emailCodeRequired = false) }
    fun confirmRwAction() = action {
        show(app.cabinet.confirmAction())
        _state.update { it.copy(confirmationText = null, rouletteResult = app.cabinet.lastRouletteResult() ?: it.rouletteResult) }
        refresh()
        loadCommunity(true)
    }
    fun confirmRwEmail(code: String) = action {
        show(app.cabinet.confirmEmail(code))
        _state.update { it.copy(emailCodeRequired = false) }
        refreshCabinet()
    }
    fun linkEmail(email: String) = action {
        show(app.cabinet.requestLinkEmail(email))
        refreshCabinet()
    }
    fun changePassword(current: String, fresh: String) = action {
        if (fresh.length < 8 || fresh.length > 128) throw ApiException(0, "Пароль должен содержать от 8 до 128 символов.")
        show(app.cabinet.updatePassword(current, fresh))
        refreshCabinet()
    }
    fun buyExtraOption(option: app.vpn.core.ExtraOption, subscription: Subscription) = action {
        if (_state.value.extraOptions?.enabled != true || _state.value.subscriptions.none { it.id == subscription.id && it.isUsable }) throw ApiException(0, "Обновите подписки перед покупкой опции.")
        show(app.cabinet.buyExtraOption(subscription, option))
        refresh()
    }

    fun linkTelegram() = action {
        val url = app.cabinet.requestTelegramLink() ?: throw ApiException(0, "Привязка Telegram недоступна.")
        _state.update { it.copy(paymentUrl = url) }
    }

    fun topUp(amount: Long, method: PaymentMethod) = action {
        val kopeks = amount * 100
        if (kopeks < method.minKopeks) throw ApiException(0, "Минимальная сумма: ${method.minKopeks / 100}.")
        if (method.maxKopeks > 0 && kopeks > method.maxKopeks) throw ApiException(0, "Максимальная сумма: ${method.maxKopeks / 100}.")
        val url = app.cabinet.createTopUp(amount, method)
        _state.update { it.copy(paymentUrl = url) }
    }

    fun activatePromo(code: String) = action {
        show(app.cabinet.activatePromo(code.trim()))
        refresh()
    }

    fun activateTrial() = action {
        val trial = _state.value.trial?.takeIf { it.available } ?: return@action
        app.cabinet.activateTrial(trial)
        _state.update { it.copy(trial = null) }
        show("Пробный период подключён.")
        refresh()
    }

    private companion object {
        const val POST_POLL_MIN_MS = 25_000L
        const val KEY_NODE = "selected_node"
        const val KEY_SUB = "selected_subscription"
    }
}
