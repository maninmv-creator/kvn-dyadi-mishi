package app.vpn.client.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.RemoteConfig

val LocalDarkAppearance = staticCompositionLocalOf { true }
val LocalThemeToggle = staticCompositionLocalOf<() -> Unit> { {} }

/** UI-only projection. Never writes local appearance into API or VPN settings. */
fun rwAppearance(source: RemoteConfig, dark: Boolean): RemoteConfig {
    val palette = if (dark) mapOf(
        "primary" to "#A0B6CA", "accent" to "#A0B6CA", "onPrimary" to "#101114",
        "background" to "#0B0C0F", "surface" to "#16181C", "text" to "#F1F2F4",
        "muted" to "#A3AAB5", "success" to "#3DD68C", "danger" to "#FF6166",
    ) else mapOf(
        "primary" to "#9AB0C4", "accent" to "#9AB0C4", "onPrimary" to "#101114",
        "background" to "#F2F3F6", "surface" to "#FFFFFF", "text" to "#0E1116",
        "muted" to "#5F6773", "success" to "#12733F", "danger" to "#C0262D",
    )
    val brand = (source.raw["brand"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }.orEmpty()
    return RemoteConfig(source.raw + ("brand" to (brand + mapOf("colors" to palette, "cornerRadius" to 18, "backgroundUrl" to ""))))
}

@Composable
fun AppearanceToggle(modifier: Modifier = Modifier) {
    val dark = LocalDarkAppearance.current
    val action = LocalThemeToggle.current
    val label = if (dark) "Включить светлую тему" else "Включить тёмную тему"
    Box(modifier.size(40.dp)) {
        ActionHint(label) {
            IconButton(onClick = action, modifier = Modifier.fillMaxSize().semantics { contentDescription = label }) {
                Icon(if (dark) TabIcons.Light else TabIcons.Dark, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
            }
        }
    }
}

/** The theme control shares the existing title/status area, without adding a row. */
@Composable
fun HomeHeading(name: String, tunActive: Boolean = false, notify: (String) -> Unit = {}, showRestrictionBadge: Boolean = true, status: @Composable () -> Unit) {
    Box(Modifier.widthIn(max = 700.dp).fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(name, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            status()
        }
        Box(Modifier.matchParentSize()) {
            if (showRestrictionBadge) NetworkRestrictionBadge(tunActive, notify, Modifier.align(Alignment.CenterStart))
            AppearanceToggle(Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
fun PageHeading(title: String) {
    Box(Modifier.fillMaxWidth().height(40.dp)) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.align(Alignment.CenterStart).padding(end = 48.dp))
        AppearanceToggle(Modifier.align(Alignment.CenterEnd))
    }
}
