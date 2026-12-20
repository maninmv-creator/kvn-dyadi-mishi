package app.vpn.client.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import app.vpn.client.R
import coil.compose.AsyncImage
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.hardware.Sensor
import android.hardware.display.DisplayManager
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.core.content.ContextCompat
import app.vpn.client.data.DirectNetwork
import java.net.Proxy
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

@Composable
internal fun networkProbeVisible(): Boolean = LocalLifecycleOwner.current.lifecycle.currentStateFlow
    .collectAsState().value.isAtLeast(Lifecycle.State.STARTED)

@Composable
internal fun decorativeMotionEnabled(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(PowerManager::class.java) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var saving by remember(manager) { mutableStateOf(manager.isPowerSaveMode) }
    DisposableEffect(context, manager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                saving = manager.isPowerSaveMode
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return lifecycle.isAtLeast(Lifecycle.State.RESUMED) && !saving
}

@Composable
internal fun rememberOrbTilt(enabled: Boolean): () -> Float {
    val context = LocalContext.current.applicationContext
    val display = LocalView.current.display
    val tilt = remember(enabled, display) { mutableStateOf(0f) }
    DisposableEffect(context, enabled, display) {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = if (enabled) manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) else null
        if (manager == null || sensor == null) return@DisposableEffect onDispose {}
        val active = AtomicBoolean(true)
        val thread = HandlerThread("orb-gravity").apply { start() }
        val handler = Handler(thread.looper)
        val displays = context.getSystemService(DisplayManager::class.java)
        val displayId = display?.displayId
        var rotation = display?.rotation ?: Surface.ROTATION_0
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
            override fun onDisplayChanged(id: Int) {
                if (id == displayId) rotation = display?.rotation ?: Surface.ROTATION_0
            }
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (!active.get() || event.values.size < 2) return
                val horizontal = when (rotation) {
                    Surface.ROTATION_90 -> event.values[1]
                    Surface.ROTATION_180 -> -event.values[0]
                    Surface.ROTATION_270 -> -event.values[1]
                    else -> event.values[0]
                }
                if (horizontal.isFinite()) tilt.value = horizontal.coerceIn(-9.8f, 9.8f).roundToInt() * 2f
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        if (!manager.registerListener(listener, sensor, 100_000, handler)) {
            thread.quitSafely()
            return@DisposableEffect onDispose {}
        }
        displays?.registerDisplayListener(displayListener, handler)
        onDispose {
            active.set(false)
            displays?.unregisterDisplayListener(displayListener)
            manager.unregisterListener(listener)
            thread.quitSafely()
        }
    }
    return remember(tilt) { { tilt.value } }
}

@Suppress("DEPRECATION", "UNUSED_PARAMETER")
@Composable
internal fun rememberNetworkProbe(tunActive: Boolean): () -> NetworkProbe {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
        ?: return remember { { NetworkProbe(key = null) } }
    return remember(manager) {
        {
            val active = manager.activeNetwork
            val capabilities = active?.let(manager::getNetworkCapabilities)
            val direct = if (capabilities?.allowsDirectProbe() == true) active else {
                val candidates = manager.allNetworks.mapNotNull { network ->
                    manager.getNetworkCapabilities(network)?.takeIf { it.allowsDirectProbe() }?.let { network to it }
                }
                if (candidates.size <= 1) candidates.singleOrNull()?.first else {
                    candidates.singleOrNull { (_, caps) ->
                        probeTransports.any { caps.hasTransport(it) && capabilities?.hasTransport(it) == true }
                    }?.first
                }
            }
            if (direct == null) NetworkProbe(key = active, offline = active == null)
            else NetworkProbe(direct, direct = DirectNetwork {
                direct.openConnection(it, Proxy.NO_PROXY) as HttpsURLConnection
            })
        }
    }
}

private val probeTransports = intArrayOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_CELLULAR,
    NetworkCapabilities.TRANSPORT_ETHERNET, NetworkCapabilities.TRANSPORT_BLUETOOTH)

private fun NetworkCapabilities.allowsDirectProbe() =
    hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) && !hasTransport(NetworkCapabilities.TRANSPORT_VPN)

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun rememberNetworkChanges(probe: () -> NetworkProbe): Flow<Unit> {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@remember emptyFlow()
        callbackFlow {
            fun watcher() = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { trySend(Unit) }
                override fun onLost(network: Network) { trySend(Unit) }
            }
            val default = watcher()
            val direct = watcher()
            val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            val hasDefault = runCatching { manager.registerDefaultNetworkCallback(default) }.isSuccess
            val hasDirect = runCatching { manager.registerNetworkCallback(request, direct) }.isSuccess
            awaitClose {
                if (hasDefault) runCatching { manager.unregisterNetworkCallback(default) }
                if (hasDirect) runCatching { manager.unregisterNetworkCallback(direct) }
            }
        }
    }
}

@Composable
fun appLogoPainter(): Painter = painterResource(R.drawable.app_logo)

@Composable
fun RemoteImage(url: String, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    AsyncImage(model = url, placeholder = appLogoPainter(), error = appLogoPainter(), contentDescription = null, contentScale = contentScale, modifier = modifier)
}

@Composable
fun appFontFamily(): FontFamily = FontFamily(Font(R.font.onest))

@Composable
fun connectBearPainter(festive: Boolean = false): Painter =
    painterResource(if (festive) R.drawable.holiday_bear else R.drawable.connect_bear)

fun decodeProfilePhoto(bytes: ByteArray): androidx.compose.ui.graphics.ImageBitmap? =
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
