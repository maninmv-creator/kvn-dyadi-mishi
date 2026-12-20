package app.vpn.client.vpn

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.Toast
import app.vpn.client.MainActivity
import app.vpn.client.R
import app.vpn.client.VpnApp
import app.vpn.core.SubscriptionImport
import app.vpn.core.SubscriptionKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object HomeVpnControls {
    const val CONNECT = "app.vpn.client.shortcut.CONNECT"
    const val DISCONNECT = "app.vpn.client.shortcut.DISCONNECT"
    const val TOGGLE = "app.vpn.client.widget.TOGGLE"
    const val ENABLED = "restore_after_boot"
    const val WAS_ON = "boot_vpn_was_connected"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun restoreEnabled(app: VpnApp): Boolean = (app.store.get(ENABLED) ?: "true") == "true"

    fun initialize(app: VpnApp) {
        scope.launch(Dispatchers.IO) {
            val manager = app.getSystemService(ShortcutManager::class.java)
            val entries = listOf(CONNECT to "Подключить VPN", DISCONNECT to "Отключить VPN")
            runCatching {
                if (manager.dynamicShortcuts.map { it.id }.toSet() != entries.map { it.first }.toSet()) {
                    manager.dynamicShortcuts = entries.map { (action, label) ->
                        ShortcutInfo.Builder(app, action).setShortLabel(label)
                            .setIcon(Icon.createWithResource(app, R.drawable.ic_vpn_bear))
                            .setIntent(intent(app, action)).build()
                    }
                }
            }
        }
        scope.launch {
            var previous: String? = null
            Tunnel.state.collect { state ->
                val label = label(state)
                if (label != previous) VpnBearWidget.render(app, state)
                previous = label
            }
        }
    }

    fun intent(context: Context, action: String) = Intent(context, VpnControlActivity::class.java)
        .setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    fun label(state: TunnelState) = when (state) {
        is TunnelState.Connected -> "VPN подключён"
        TunnelState.Connecting -> "Подключение VPN"
        is TunnelState.Failed -> if (state.blocksTraffic) "Трафик заблокирован" else "Ошибка подключения"
        TunnelState.Disconnected -> "VPN выключен"
    }
    fun active(state: TunnelState) = state is TunnelState.Connected || state == TunnelState.Connecting ||
        (state is TunnelState.Failed && state.blocksTraffic)

    suspend fun startSaved(app: VpnApp): Boolean {
        if (!app.cabinet.loggedIn.value || VpnService.prepare(app) != null) return false
        val nodes = withContext(Dispatchers.IO) {
            val imported = if (app.cabinet.subscriptionOnly) {
                val key = app.cabinet.subscriptions().firstOrNull()?.subscriptionUrl
                key?.let(SubscriptionKey::importSource) as? SubscriptionImport.Local
            } else null
            imported?.nodes?.nodes ?: app.subscriptions.cached()?.parsed?.nodes.orEmpty()
        }
        if (!app.cabinet.loggedIn.value) return false
        val node = nodes.firstOrNull { it.id == app.store.get("selected_node") } ?: nodes.firstOrNull() ?: return false
        if (!active(Tunnel.state.value)) Tunnel.start(app, node, app.config.current.value, nodes)
        return true
    }
}

class VpnControlActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent.action
        scope.launch {
            try {
                val on = HomeVpnControls.active(Tunnel.state.value)
                when (action) {
                    HomeVpnControls.DISCONNECT -> if (on) Tunnel.stop(this@VpnControlActivity)
                    HomeVpnControls.CONNECT, HomeVpnControls.TOGGLE ->
                        if (on && action == HomeVpnControls.TOGGLE) Tunnel.stop(this@VpnControlActivity)
                        else if (!on && !HomeVpnControls.startSaved(application as VpnApp)) openSetup()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { openSetup() }
            finally { finish() }
        }
    }
    private fun openSetup() {
        Toast.makeText(this, "Выберите подписку и подтвердите подключение в приложении", Toast.LENGTH_LONG).show()
        startActivity(Intent(this, MainActivity::class.java))
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

class VpnBearWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context, Tunnel.state.value)
    companion object {
        internal fun render(context: Context, state: TunnelState) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, VpnBearWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.vpn_bear_widget)
            views.setInt(R.id.widget_bear, "setBackgroundResource", if (state is TunnelState.Connected)
                R.drawable.widget_vpn_connected else R.drawable.widget_vpn_idle)
            views.setContentDescription(R.id.widget_bear, HomeVpnControls.label(state))
            views.setOnClickPendingIntent(R.id.widget_bear, PendingIntent.getActivity(context, 0,
                HomeVpnControls.intent(context, HomeVpnControls.TOGGLE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            manager.updateAppWidget(ids, views)
        }
    }
}

class RestoreVpnReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as VpnApp
        if (!HomeVpnControls.restoreEnabled(app) || app.store.get(HomeVpnControls.WAS_ON) != "true") return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try { HomeVpnControls.startSaved(app) } catch (_: Exception) { /* Manual connection remains available. */ }
            finally { pending.finish() }
        }
    }
}
