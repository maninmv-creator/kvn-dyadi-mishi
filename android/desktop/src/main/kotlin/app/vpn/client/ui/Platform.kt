package app.vpn.client.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import java.net.URI
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import app.vpn.client.data.DirectNetwork
import java.net.NetworkInterface
import java.net.Proxy
import javax.net.ssl.HttpsURLConnection

@Composable
internal fun networkProbeVisible(): Boolean = true

@Composable
internal fun decorativeMotionEnabled(): Boolean = true

@Composable
internal fun rememberOrbTilt(enabled: Boolean): () -> Float = remember(enabled) { { 0f } }

@Composable
internal fun rememberNetworkChanges(probe: () -> NetworkProbe): Flow<Unit> = remember(probe) {
    flow {
        while (true) {
            emit(probe().key)
            delay(3_000)
        }
    }.flowOn(Dispatchers.IO).distinctUntilChanged().map { Unit }
}

@Composable
internal fun rememberNetworkProbe(tunActive: Boolean): () -> NetworkProbe = remember(tunActive) {
    {
        if (tunActive) NetworkProbe(key = null, hint = "Отключите VPN в режиме «Весь трафик», чтобы проверить сеть оператора.")
        else {
            val addresses = runCatching {
                val adapters = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList<String>()
                adapters.toList().filter { it.isUp && !it.isLoopback }.flatMap { adapter ->
                    adapter.interfaceAddresses.map { it.address.hostAddress }
                }.sorted()
            }.getOrNull()
            NetworkProbe(addresses, offline = addresses?.isEmpty() == true, direct = DirectNetwork {
                it.openConnection(Proxy.NO_PROXY) as HttpsURLConnection
            })
        }
    }
}

@Composable
fun appLogoPainter(): Painter = remember {
    BitmapPainter(ImageIO.read(checkNotNull(AppModel::class.java.getResource("/logo.png"))).toComposeImageBitmap())
}

@Composable
fun RemoteImage(url: String, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val image by produceState<ImageBitmap?>(null, url) {
        value = if (url.startsWith("https://")) {
            withContext(Dispatchers.IO) { runCatching { SkiaImage.makeFromEncoded(URI(url).toURL().readBytes()).toComposeImageBitmap() }.getOrNull() }
        } else {
            null
        }
    }
    if (image != null) Image(image!!, contentDescription = null, contentScale = contentScale, modifier = modifier)
    else Image(appLogoPainter(), contentDescription = null, contentScale = contentScale, modifier = modifier)
}

@Composable
fun appFontFamily(): FontFamily = remember { FontFamily(Font("fonts/onest.ttf")) }

@Composable
fun connectBearPainter(festive: Boolean = false): Painter = remember(festive) {
    val asset = checkNotNull(AppModel::class.java.getResource(if (festive) "/holiday-bear.png" else "/connect-bear.png"))
    BitmapPainter(ImageIO.read(asset).toComposeImageBitmap())
}

fun decodeProfilePhoto(bytes: ByteArray): ImageBitmap? =
    runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
