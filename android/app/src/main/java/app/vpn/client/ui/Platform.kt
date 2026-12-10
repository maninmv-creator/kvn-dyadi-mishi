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
