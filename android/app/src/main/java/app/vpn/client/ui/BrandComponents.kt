package app.vpn.client.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private fun icon(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(pathData = PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black))
        .build()

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ActionHint(text: String, content: @Composable () -> Unit) {
    androidx.compose.material3.TooltipBox(
        positionProvider = androidx.compose.material3.TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 4.dp,
            ) { Text(text, modifier = Modifier.padding(8.dp)) }
        },
        state = androidx.compose.material3.rememberTooltipState(),
        content = content,
    )
}

object TabIcons {
    val Home = icon("M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z")
    val Cabinet = icon("M3 3h18v18H3V3zm2 2v5h5V5H5zm9 0v5h5V5h-5zM5 14v5h5v-5H5zm9 0v5h5v-5h-5z")
    val Account = icon("M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z")
    val News = icon("M19 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-7 14H7v-2h5v2zm5-4H7v-2h10v2zm0-4H7V7h10v2z")
    val Update = icon("M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z")
    val More = icon("M4 6h16v2H4zm0 5h16v2H4zm0 5h16v2H4z")
    val Support = icon("M20 2H4c-1.1 0-2 .9-2 2v18l4-4h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2z")
    val Refresh = icon("M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z")
    val Alert = icon("M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z")
    val Mail = icon("M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 4-8 5-8-5V6l8 5 8-5v2z")
    val Send = icon("M2.01 21 23 12 2.01 3 2 10l15 2-15 2z")
    val Key = icon("M12.65 10C11.83 7.67 9.61 6 7 6c-3.31 0-6 2.69-6 6s2.69 6 6 6c2.61 0 4.83-1.67 5.65-4H17v4h4v-4h2v-4H12.65zM7 14c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z")
    val Lock = icon("M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zM9 6c0-1.66 1.34-3 3-3s3 1.34 3 3v2H9V6zm3 11c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z")
    val Eye = icon("M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5c-1.73-4.39-6-7.5-11-7.5zM12 17c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5zm0-8c-1.66 0-3 1.34-3 3s1.34 3 3 3 3-1.34 3-3-1.34-3-3-3z")
    val EyeOff = icon("M12 7c2.76 0 5 2.24 5 5 0 .65-.13 1.26-.36 1.83l2.92 2.92c1.51-1.26 2.7-2.89 3.43-4.75-1.73-4.39-6-7.5-11-7.5-1.4 0-2.74.25-3.98.7l2.16 2.16C10.74 7.13 11.35 7 12 7zM2 4.27l2.28 2.28.46.46C3.08 8.3 1.78 10.02 1 12c1.73 4.39 6 7.5 11 7.5 1.55 0 3.03-.3 4.38-.84l.42.42L19.73 22 21 20.73 3.27 3 2 4.27zM12 17c-2.76 0-5-2.24-5-5 0-.77.18-1.5.49-2.14l1.57 1.57c-.03.18-.06.37-.06.57 0 1.66 1.34 3 3 3 .2 0 .39-.03.57-.07l1.57 1.57c-.65.32-1.37.5-2.14.5z")
    val Logout = icon("M17 7l-1.41 1.41L18.17 11H8v2h10.17l-2.58 2.58L17 17l5-5zM4 5h8V3H4c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h8v-2H4V5z")
    val Check = icon("M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z")
    val Bolt = icon("M7 2v11h3v9l7-12h-4l4-8z")
    val Sort = icon("M3 18h6v-2H3v2zM3 6v2h18V6H3zm0 7h12v-2H3v2z")
}

data class TabItem(val title: String, val icon: ImageVector, val badge: Boolean = false)

/** Нижнее меню: плавающая панель из значков, активная вкладка выделена светящимся кругом. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun IosTabBar(items: List<TabItem>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(36.dp)
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 420.dp).fillMaxWidth()
                .shadow(18.dp, shape).clip(shape)
                .background(lerp(colors.surfaceVariant, colors.primary, 0.12f).copy(alpha = 0.98f))
                .border(1.dp, lerp(colors.surfaceVariant, colors.primary, 0.6f), shape)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val active = index == selected
                val tint by animateColorAsState(if (active) colors.onPrimary else colors.onBackground.copy(alpha = 0.88f))
                val labelTint by animateColorAsState(if (active) colors.primary else colors.onBackground.copy(alpha = 0.88f))
                val scale by animateFloatAsState(if (active) 1f else 0.82f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
                Column(
                    Modifier.weight(1f).heightIn(min = 76.dp).clip(RoundedCornerShape(20.dp))
                        .selectable(selected = active, role = Role.Tab, onClick = { onSelect(index) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    ActionHint(item.title) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            if (active) Box(
                                Modifier.size(46.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(colors.secondary, colors.primary)))
                                    .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                            )
                            Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(25.dp))
                            if (item.badge) Box(Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp).size(9.dp).clip(CircleShape).background(colors.error))
                        }
                    }
                    Text(item.title, color = labelTint, fontSize = 12.sp, lineHeight = 16.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
    }
}

enum class OrbPhase { IDLE, CONNECTING, CONNECTED }

/** Кнопка подключения: щит из логотипа «дышит», при подключении вокруг вращается дуга, затем расходятся волны. */
@Composable
fun ConnectOrb(phase: OrbPhase, title: String, subtitle: String, titleColor: Color, idleColor: Color, connectedColor: Color, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition()
    val ripple by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart))
    val spin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart))
    val breath by transition.animateFloat(0.97f, 1.03f, infiniteRepeatable(tween(1500), RepeatMode.Reverse))
    val color by animateColorAsState(if (phase == OrbPhase.CONNECTED) connectedColor else idleColor)
    val pop = remember { Animatable(1f) }
    LaunchedEffect(phase) {
        if (phase == OrbPhase.CONNECTED) {
            pop.snapTo(0.8f)
            pop.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = Spring.StiffnessLow))
        } else {
            pop.animateTo(1f)
        }
    }
    val idleFilter = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.35f) }) }
    val shieldScale = pop.value * if (phase == OrbPhase.CONNECTED) 1f else breath

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.size(240.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = if (phase == OrbPhase.IDLE) 0.14f else 0.32f), Color.Transparent), center, r), r)
                when (phase) {
                    OrbPhase.IDLE -> drawCircle(color.copy(alpha = 0.35f), r * 0.82f, style = Stroke(2.dp.toPx()))
                    OrbPhase.CONNECTING -> {
                        drawCircle(color.copy(alpha = 0.2f), r * 0.82f, style = Stroke(5.dp.toPx()))
                        val d = r * 1.64f
                        drawArc(
                            color, spin, 95f, false, Offset(center.x - d / 2, center.y - d / 2), Size(d, d),
                            style = Stroke(5.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                    OrbPhase.CONNECTED -> {
                        for (i in 0..2) {
                            val p = (ripple + i / 3f) % 1f
                            drawCircle(color.copy(alpha = (1f - p) * 0.55f), r * (0.62f + p * 0.38f), style = Stroke(3.dp.toPx()))
                        }
                    }
                }
            }
            Image(
                appLogoPainter(), contentDescription = title, contentScale = ContentScale.Fit,
                colorFilter = if (phase == OrbPhase.IDLE) idleFilter else null,
                modifier = Modifier.size(155.dp).graphicsLayer {
                    scaleX = shieldScale
                    scaleY = shieldScale
                    alpha = if (phase == OrbPhase.IDLE) 0.85f else 1f
                },
            )
        }
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, textAlign = TextAlign.Center, color = titleColor)
        Text(subtitle, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Заставка при запуске. */
@Composable
fun SplashOverlay(appName: String, background: Color, accent: Color, onDone: () -> Unit) {
    val scale = remember { Animatable(0.45f) }
    val alpha = remember { Animatable(0f) }
    val ring = remember { Animatable(0f) }
    val whole = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        alpha.animateTo(1f, tween(280))
    }
    LaunchedEffect(Unit) {
        scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow))
    }
    LaunchedEffect(Unit) {
        delay(150)
        ring.animateTo(1f, tween(900))
    }
    LaunchedEffect(Unit) {
        delay(1500)
        whole.animateTo(0f, tween(320))
        onDone()
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer { this.alpha = whole.value }.background(background)
            .clickable(remember { MutableInteractionSource() }, indication = null) { },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2
                    drawCircle(accent.copy(alpha = (1f - ring.value) * 0.7f), r * (0.5f + ring.value * 0.5f), style = Stroke(3.dp.toPx()))
                }
                Image(
                    appLogoPainter(), contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.size(150.dp).graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                        this.alpha = alpha.value
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(appName, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.graphicsLayer { this.alpha = alpha.value })
        }
    }
}

/** Фон из редактора с затемнением. Без картинки используется свечение в цветах логотипа. */
@Composable
fun BrandBackground(url: String, dimPercent: Int, content: @Composable BoxScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(lerp(colors.background, colors.primary, 0.42f), lerp(colors.background, colors.primary, 0.1f), colors.background),
                    center = Offset(size.width / 2, size.height * 0.28f),
                    radius = maxOf(size.width, size.height) * 0.75f,
                ),
            )
        },
    ) {
        if (url.isNotEmpty()) {
            RemoteImage(url, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = dimPercent / 100f)))
        }
        content()
    }
}

/** Главная кнопка действия: градиент из логотипа. */
@Composable
fun GradientButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, highlight: Boolean = false, label: String? = null, multiline: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.fillMaxWidth().then(if (multiline) Modifier.heightIn(min = 56.dp) else Modifier.height(if (label == null) 56.dp else 68.dp)).clip(RoundedCornerShape(18.dp))
            .background(if (enabled) Brush.horizontalGradient(if (highlight) listOf(Color(0xFF8E75DF), Color(0xFFBDA2FF)) else listOf(colors.secondary, colors.primary)) else SolidColor(colors.onSurface.copy(alpha = 0.2f)))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = if (multiline) 12.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            label?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.onPrimary) }
            Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = if (highlight) Color(0xFF190D32) else colors.onPrimary)
        }
    }
}

/** Текстовая кнопка, заметная на тёмных карточках. */
@Composable
fun BrandTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    TextButton(
        onClick = onClick, modifier = modifier, enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = lerp(MaterialTheme.colorScheme.primary, Color.White, 0.5f)),
        content = content,
    )
}

/** Плитки «Подписка» и «Устройства» на главном экране. */
@Composable
fun StatTiles(state: UiState, onClearDevices: (() -> Unit)? = null) {
    val sub = state.subscription ?: return
    var confirmClear by remember { mutableStateOf(false) }
    val days = daysLeft(sub.endDate)
    val period = when {
        days == null -> sub.displayName
        days < 0 -> "Срок истёк"
        days == 0L -> "Сегодня"
        else -> "$days дн."
    }
    val devices = when {
        state.devicesLoaded && sub.deviceLimit > 0 -> "${state.devices.size} из ${sub.deviceLimit}"
        sub.deviceLimit <= 0 -> if (state.devicesLoaded) "${state.devices.size} из ∞" else "— из ∞"
        state.devices.isNotEmpty() -> "${state.devices.size} из ${sub.deviceLimit}"
        else -> "— из ${sub.deviceLimit}"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatTile("Подписка", period, Modifier.weight(1f))
        StatTile("Устройства", devices, Modifier.weight(1f), enabled = !state.busy, onAction = onClearDevices?.let { { confirmClear = true } })
    }
    if (confirmClear) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Очистить устройства?") },
        text = { Text("VPN отключится. Все привязки устройств текущей подписки будут удалены в сервисе. При новом подключении устройство сможет зарегистрироваться заново.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; onClearDevices?.invoke() }) { Text("Очистить") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
    )
}

@Composable
private fun StatTile(title: String, value: String, modifier: Modifier, enabled: Boolean = true, onAction: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant).border(1.dp, colors.outline.copy(alpha = 0.4f), RoundedCornerShape(14.dp)).padding(14.dp)) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant)
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = colors.onSurface, maxLines = 1)
        if (onAction != null) TextButton(onClick = onAction, enabled = enabled) { Text("Очистить устройства", fontSize = 11.sp) }
    }
}

@Composable
fun HomeAccountSummary(state: UiState, onClearDevices: () -> Unit, onBalance: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StatTiles(state, onClearDevices)
        val amount = state.balance?.label?.filter { it.isDigit() || it == ',' || it == '.' || it == '-' }?.takeIf { it.isNotEmpty() } ?: "—"
        GradientButton("$amount рублей", onBalance, label = "Баланс")
    }
}

/** Canonical Remnawave UUID; never fall back to the cabinet account ID. */
@Composable
fun RemnaClientId(state: UiState, host: String) {
    val id = state.profile?.remnawaveUuid
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    BoxWithConstraints(Modifier.widthIn(max = 700.dp).fillMaxWidth()) {
        val idWidth = maxWidth * 0.52f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.TextButton(
                onClick = { id?.let { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it)) } },
                enabled = id != null,
                modifier = Modifier.widthIn(max = idWidth),
            ) {
                Text("Ваш ID — " + (id ?: if (state.profileLoading) "загружаем…" else if (state.profile != null) "ещё не назначен" else "недоступен"),
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Text(
                host,
                modifier = Modifier.weight(1f).padding(start = 4.dp, end = 4.dp),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
    }
}

@Composable
fun DeviceLimitDialog(busy: Boolean, onDismiss: () -> Unit, onClear: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Нет свободных мест для нового устройства") },
        text = { Text("Все места в этой подписке заняты. Можно очистить список устройств и загрузить подписку на этом устройстве.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClear, enabled = !busy) { Text("Очистить устройства") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss, enabled = !busy) { Text("Отмена") } },
    )
}
