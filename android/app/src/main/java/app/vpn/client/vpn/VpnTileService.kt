package app.vpn.client.vpn

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import app.vpn.client.MainActivity
import app.vpn.client.R
import app.vpn.client.VpnApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** System-bound tile; collect tunnel state only while Quick Settings is listening. */
class VpnTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null
    private var toggling = false

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch { Tunnel.state.collect { updateState(it) } }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { toggleVpn() } else toggleVpn()
    }

    private fun toggleVpn() {
        if (toggling) return
        if (Tunnel.state.value.isIntercepting()) {
            Tunnel.stop(this)
            return
        }
        val app = application as VpnApp
        if (!app.cabinet.loggedIn.value || VpnService.prepare(this) != null) {
            openSetup()
            return
        }
        toggling = true
        scope.launch {
            try {
                val nodes = withContext(Dispatchers.IO) { app.subscriptions.cached()?.parsed?.nodes.orEmpty() }
                val node = nodes.firstOrNull { it.id == app.store.get("selected_node") } ?: nodes.firstOrNull()
                if (node == null) openSetup() else Tunnel.start(app, node, app.config.current.value, nodes)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(this@VpnTileService, "Откройте приложение, чтобы проверить подключение", Toast.LENGTH_LONG).show()
                openApplication()
            } finally {
                toggling = false
            }
        }
    }

    private fun updateState(value: TunnelState) {
        val tile = qsTile ?: return
        val status = when (value) {
            is TunnelState.Connected -> "Подключено"
            TunnelState.Connecting -> "Подключение…"
            is TunnelState.Failed -> if (value.blocksTraffic) "Трафик заблокирован" else "Ошибка подключения"
            TunnelState.Disconnected -> "Отключено"
        }
        tile.label = "Дядя Миша VPN"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_vpn_bear)
        tile.state = if (value.isIntercepting()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.contentDescription = "Дядя Миша VPN: $status"
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = status
        if (Build.VERSION.SDK_INT >= 30) tile.stateDescription = status
        tile.updateTile()
    }

    private fun TunnelState.isIntercepting(): Boolean =
        this is TunnelState.Connected || this == TunnelState.Connecting || (this is TunnelState.Failed && blocksTraffic)

    private fun openSetup() {
        Toast.makeText(this, "Сначала войдите и подключитесь к VPN в приложении. Подтвердите разрешение Android.", Toast.LENGTH_LONG).show()
        openApplication()
    }

    @Suppress("DEPRECATION")
    private fun openApplication() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 3401, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
