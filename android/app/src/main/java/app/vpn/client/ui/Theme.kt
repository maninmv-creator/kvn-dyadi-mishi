package app.vpn.client.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.vpn.core.PhoneUiScale
import app.vpn.core.RemoteConfig

fun parseColor(hex: String, fallback: Color = Color.Gray): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

fun RemoteConfig.c(key: String): Color = parseColor(color(key))

@Composable
fun BrandTheme(config: RemoteConfig, darkAppearance: Boolean = true, onToggleTheme: () -> Unit = {}, festive: Boolean = true, changeFestive: (Boolean) -> Unit = {}, content: @Composable () -> Unit) {
    val family = appFontFamily()
    val base = Typography()
    val typography = Typography(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = base.headlineMedium.copy(fontFamily = family),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = base.titleLarge.copy(fontFamily = family),
        titleMedium = base.titleMedium.copy(fontFamily = family),
        titleSmall = base.titleSmall.copy(fontFamily = family),
        bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = base.bodyMedium.copy(fontFamily = family),
        bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = base.labelLarge.copy(fontFamily = family),
        labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family),
    )
    val primary = config.c("primary")
    val onPrimary = config.c("onPrimary")
    val background = config.c("background")
    val surface = config.c("surface")
    val text = config.c("text")
    val muted = config.c("muted")
    val danger = config.c("danger")
    val scheme = if (background.luminance() < 0.5f) {
        darkColorScheme(
            primary = primary, onPrimary = onPrimary, secondary = config.c("accent"), onSecondary = onPrimary, tertiary = config.c("success"),
            background = background, onBackground = text, surface = background, onSurface = text,
            surfaceVariant = surface, onSurfaceVariant = muted, surfaceContainer = surface,
            surfaceContainerHigh = surface, surfaceContainerLow = surface, outline = muted, error = danger,
        )
    } else {
        lightColorScheme(
            primary = primary, onPrimary = onPrimary, secondary = config.c("accent"), onSecondary = onPrimary, tertiary = config.c("success"),
            background = background, onBackground = text, surface = background, onSurface = text,
            surfaceVariant = surface, onSurfaceVariant = muted, surfaceContainer = surface,
            surfaceContainerHigh = surface, surfaceContainerLow = surface, outline = muted, error = danger,
        )
    }
    val r = config.cornerRadius.coerceIn(0, 40).dp
    val shapes = Shapes(
        small = RoundedCornerShape(r / 2),
        medium = RoundedCornerShape(r),
        large = RoundedCornerShape(r),
        extraLarge = RoundedCornerShape(r),
    )
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val television = (configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
        android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    val phone = !television && configuration.screenWidthDp < 600
    val uiScale = if (phone) PhoneUiScale.factor(configuration.screenWidthDp) else 1f
    val adaptedDensity = if (television) density else Density(density.density * uiScale, fontScale = if (phone) 1f else minOf(density.fontScale, 1f))
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = {
        CompositionLocalProvider(LocalDensity provides adaptedDensity, LocalDarkAppearance provides darkAppearance, LocalThemeToggle provides onToggleTheme, LocalFestive provides festive, LocalFestiveChange provides changeFestive, content = content)
    })
}
