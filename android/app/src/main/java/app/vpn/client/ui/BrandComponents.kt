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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.LinearProgressIndicator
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
    val Light = icon("M12 7a5 5 0 1 0 0 10 5 5 0 0 0 0-10zM11 1h2v3h-2zM11 20h2v3h-2zM1 11h3v2H1zM20 11h3v2h-3zM3.52 4.93l1.41-1.41 2.12 2.12-1.41 1.41zM16.95 18.36l1.41-1.41 2.12 2.12-1.41 1.41zM3.52 19.07l2.12-2.12 1.41 1.41-2.12 2.12zM16.95 5.64l2.12-2.12 1.41 1.41-2.12 2.12z")
    val Dark = icon("M9.37 5.51A7.35 7.35 0 0 0 9 7.81c0 4.08 3.32 7.4 7.4 7.4.8 0 1.58-.13 2.3-.37A7.8 7.8 0 0 1 12 19c-4.3 0-7.8-3.5-7.8-7.8 0-2.9 1.58-5.42 3.92-6.77.39-.23.82-.43 1.25-.59z")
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
fun ClientTabBar(subscriptionOnly: Boolean, tab: Int, updateAvailable: Boolean, onSelect: (Int) -> Unit) {
    val items = buildList {
        add(0 to TabItem("Главная", TabIcons.Home))
        if (!subscriptionOnly) {
            add(2 to TabItem("Новости", TabIcons.News))
            add(3 to TabItem("Профиль", TabIcons.Account))
        }
        add(4 to TabItem("Ещё", TabIcons.More, badge = updateAvailable))
    }
    val section = if (tab in listOf(5, 6, 7, 11)) 4 else tab
    IosTabBar(items.map { it.second }, items.indexOfFirst { it.first == section }.coerceAtLeast(0)) {
        onSelect(items[it].first)
    }
}

@Composable
fun IosTabBar(items: List<TabItem>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth().background(colors.surfaceVariant).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            items.forEachIndexed { index, item ->
                val active = index == selected
                val tint = if (!active) colors.onSurfaceVariant else if (LocalDarkAppearance.current) colors.primary else Color(0xFF36566E)
                Column(
                    Modifier.weight(1f).heightIn(min = 60.dp).clip(shape)
                        .background(if (active) colors.primary.copy(alpha = 0.12f) else Color.Transparent)
                        .selectable(selected = active, role = Role.Tab, onClick = { onSelect(index) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
                        if (item.badge) Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(colors.error))
                    }
                    Text(item.title, color = tint, fontSize = 12.sp, lineHeight = 16.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
    Box(Modifier.fillMaxSize().background(colors.background), content = content)
}

/** Главная кнопка действия: градиент из логотипа. */
@Composable
fun GradientButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, highlight: Boolean = false, label: String? = null, multiline: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val dark = LocalDarkAppearance.current
    val fill = when {
        !enabled -> SolidColor(colors.onSurface.copy(alpha = 0.2f))
        highlight -> SolidColor(if (dark) Color(0xFF292E38) else Color(0xFFE8ECF0))
        else -> Brush.horizontalGradient(listOf(colors.secondary, colors.primary))
    }
    val textColor = when {
        !enabled -> colors.onSurface
        highlight -> if (dark) Color(0xFFC8D4E0) else Color(0xFF40546A)
        else -> colors.onPrimary
    }
    Box(
        modifier.fillMaxWidth().then(if (multiline) Modifier.heightIn(min = 56.dp) else Modifier.height(if (label == null) 56.dp else 68.dp)).clip(RoundedCornerShape(18.dp))
            .background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = if (multiline) 12.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            label?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textColor) }
            Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = textColor)
        }
    }
}

/** Текстовая кнопка, заметная на тёмных карточках. */
@Composable
fun BrandTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    TextButton(
        onClick = onClick, modifier = modifier, enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = if (LocalDarkAppearance.current) lerp(MaterialTheme.colorScheme.primary, Color.White, 0.3f) else lerp(MaterialTheme.colorScheme.primary, Color.Black, 0.3f)),
        content = content,
    )
}

@Composable
fun HomeAccountSummary(state: UiState, onClearDevices: () -> Unit, onBalance: () -> Unit, onLoadDevices: () -> Unit, onDeleteDevice: (app.vpn.core.DeviceInfo) -> Unit, onBuyDevices: (app.vpn.core.DeviceOffer) -> Unit, onRenew: () -> Unit, onExtras: (() -> Unit)?) {
    if (state.subscriptionOnly) {
        val remaining = state.meta?.remainingDays(System.currentTimeMillis() / 1000)
        val label = if (state.meta?.expireEpochSeconds == 0L) "Без срока" else remaining?.toString() ?: "—"
        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Осталось дней", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(label, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            }
        }
        return
    }
    val sub = state.subscription
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (sub != null) {
            SubscriptionSummaryCard(sub, onRenew, onExtras)
            DevicesSection(state, onLoadDevices, onDeleteDevice, onBuyDevices, onClear = onClearDevices)
        }
        val amount = state.balance?.label?.filter { it.isDigit() || it == ',' || it == '.' || it == '-' }?.takeIf { it.isNotEmpty() } ?: "—"
        GradientButton("$amount рублей", onBalance, label = "Баланс")
    }
}

@Composable
private fun SubscriptionSummaryCard(sub: app.vpn.core.Subscription, onRenew: () -> Unit, onExtras: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val locale = java.util.Locale.forLanguageTag("ru")
    val expiry = app.vpn.core.parseIsoEpochSeconds(sub.endDate)
    val expiryLabel = expiry?.let {
        java.time.format.DateTimeFormatter.ofPattern("d MMMM uuuu", locale)
            .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochSecond(it))
    }
    val days = daysLeft(sub.endDate)
    val remaining = when {
        days == null -> null
        days < 0 -> "Срок истёк"
        days == 0L -> "Заканчивается сегодня"
        else -> {
            val word = when {
                days % 100 in 11L..14L -> "дней"
                days % 10 == 1L -> "день"
                days % 10 in 2L..4L -> "дня"
                else -> "дней"
            }
            java.text.NumberFormat.getIntegerInstance(locale).format(days) + " " + word
        }
    }
    val status = when (sub.status.lowercase()) {
        "trial" -> "Пробная"
        "active", "expiring" -> "Активна"
        "limited" -> "Лимит исчерпан"
        "expired" -> "Истекла"
        "blocked" -> "Заблокирована"
        else -> "Неактивна"
    }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceVariant)
            .border(1.dp, colors.outline.copy(alpha = 0.22f), shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(sub.displayName, modifier = Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(status, fontSize = 12.sp, color = if (sub.isUsable) colors.tertiary else colors.onSurfaceVariant)
        }
        remaining?.let { Text(it, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = colors.onSurface) }
        expiryLabel?.let { Text("до $it", fontSize = 13.sp, color = colors.onSurfaceVariant) }
        val totalDays = sub.periodDays
        if (days != null && totalDays != null && totalDays > 0) {
            LinearProgressIndicator(progress = { (days.toFloat() / totalDays).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
        val traffic = if (sub.trafficLimitGb <= 0) "без лимита"
            else String.format(locale, "%.1f из %.1f ГБ", sub.trafficUsedGb, sub.trafficLimitGb)
        Text("Трафик: $traffic", fontSize = 13.sp, color = colors.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Button(onClick = onRenew, modifier = Modifier.weight(1f)) { Text("Продлить") }
            if (onExtras != null) {
                androidx.compose.material3.OutlinedButton(onClick = onExtras, modifier = Modifier.weight(1f)) {
                    Text("Докупить", color = colors.onSurface)
                }
            }
        }
    }
}

internal fun UiState.supportLink(config: app.vpn.core.RemoteConfig): String {
    if (!subscriptionOnly) return config.supportUrl.ifEmpty { meta?.supportUrl.orEmpty() }
    return sequenceOf(meta?.supportUrl, config.supportUrl)
        .filterNotNull().firstOrNull { it.startsWith("https://", ignoreCase = true) }
        ?: "https://t.me/Uncle_Misha_M_bot"
}

internal val UiState.remnawaveId: String?
    get() = if (subscriptionOnly) meta?.remnawaveUserId else subscription?.remnawaveId ?: profile?.remnawaveUuid

@Composable
fun RemnaClientId(state: UiState, host: String) {
    val id = state.remnawaveId
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    BoxWithConstraints(Modifier.widthIn(max = 700.dp).fillMaxWidth()) {
        val idWidth = maxWidth * 0.52f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.TextButton(
                onClick = { id?.let { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it)) } },
                enabled = id != null,
                modifier = Modifier.widthIn(max = idWidth),
            ) {
                Text("Ваш ID — " + (id ?: if (state.profileLoading) "загружаем…" else "недоступен"),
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
fun DeviceLimitDialog(busy: Boolean, onDismiss: () -> Unit, onClear: (() -> Unit)?) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Нет свободных мест для нового устройства") },
        text = { Text(if (onClear == null) "Все места в этой подписке заняты. Освободите место в личном кабинете или обратитесь в поддержку." else "Все места в этой подписке заняты. Можно очистить список устройств и загрузить подписку на этом устройстве.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClear ?: onDismiss, enabled = !busy) { Text(if (onClear == null) "ОК" else "Очистить устройства") } },
        dismissButton = { if (onClear != null) androidx.compose.material3.TextButton(onClick = onDismiss, enabled = !busy) { Text("Отмена") } },
    )
}
