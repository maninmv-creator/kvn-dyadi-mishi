package app.vpn.client.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import app.vpn.client.R
import coil.compose.AsyncImage
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.vpn.client.data.DirectNetwork
import java.net.Proxy
import javax.net.ssl.HttpsURLConnection

@Composable
internal fun networkProbeVisible(): Boolean = LocalLifecycleOwner.current.lifecycle.currentStateFlow
    .collectAsState().value.isAtLeast(Lifecycle.State.STARTED)

@Suppress("DEPRECATION", "UNUSED_PARAMETER")
@Composable
internal fun rememberNetworkProbe(tunActive: Boolean): () -> NetworkProbe {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
        ?: return remember { { NetworkProbe(key = null) } }
    return remember(manager) {
        {
            val active = manager.activeNetwork
            val vpnCaps = active?.let(manager::getNetworkCapabilities)
            val candidates = manager.allNetworks.mapNotNull { network ->
                manager.getNetworkCapabilities(network)?.takeIf {
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                        !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                }?.let { network to it }
            }
            val transports = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_CELLULAR,
                NetworkCapabilities.TRANSPORT_ETHERNET, NetworkCapabilities.TRANSPORT_BLUETOOTH)
            val network = candidates.firstOrNull { it.first == active }?.first ?: candidates.singleOrNull()?.first
                ?: candidates.singleOrNull { (_, caps) ->
                    transports.any { caps.hasTransport(it) && vpnCaps?.hasTransport(it) == true }
                }?.first
            if (network == null) NetworkProbe(key = active, offline = active == null)
            else NetworkProbe(network, direct = DirectNetwork {
                network.openConnection(it, Proxy.NO_PROXY) as HttpsURLConnection
            })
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
