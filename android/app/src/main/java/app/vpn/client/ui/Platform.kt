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
import javax.net.ssl.HttpsURLConnection

@Composable
internal fun networkProbeVisible(): Boolean = LocalLifecycleOwner.current.lifecycle.currentStateFlow
    .collectAsState().value.isAtLeast(Lifecycle.State.STARTED)

@Composable
internal fun rememberNetworkProbe(tunActive: Boolean): () -> NetworkProbe {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
        ?: return remember { { NetworkProbe(key = null) } }
    return remember(manager, tunActive) {
        {
            val active = manager.activeNetwork
            val capabilities = active?.let(manager::getNetworkCapabilities)
            when {
                tunActive || capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true ->
                    NetworkProbe(key = null, hint = "Проверка сети оператора доступна при выключенном VPN.")
                active == null -> NetworkProbe(key = null, offline = true)
                capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) != true ->
                    NetworkProbe(key = active)
                else -> NetworkProbe(active, direct = DirectNetwork { it.openConnection() as HttpsURLConnection })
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
