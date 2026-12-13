package app.vpn.client.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.max
import kotlin.math.sqrt
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.ServerNode
import app.vpn.core.Speed
import app.vpn.core.SpeedFormat
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle

@Composable
private fun decorativeMotionEnabled(): Boolean {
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
import kotlin.random.Random

private val TAU = (2 * PI).toFloat()

/** Точка, к которой сходится сеть. Её сообщает кнопка: она может сместиться при прокрутке. */
private object CyberAnchor {
    var center by mutableStateOf(Offset.Unspecified)
    var ringRadiusPx by mutableStateOf(Float.NaN)
}

/** Отмеченный элемент становится точкой, к которой сходится сеть. */
fun Modifier.cyberAnchor(): Modifier = onGloballyPositioned { place ->
    val at = place.positionInRoot()
    CyberAnchor.center = Offset(at.x + place.size.width / 2f, at.y + place.size.height / 2f)
    CyberAnchor.ringRadiusPx = place.size.width * 0.42f
}

private class Star(val x: Float, val y: Float, val radius: Float, val speed: Float, val phase: Float, val cold: Boolean)
private class Node(val x: Float, val y: Float, val depth: Float, val speed: Float, val phase: Float) {
    var flash = 0f
    val toward = ArrayList<Edge>(2)
}
private class Edge(val a: Node, val b: Node) {
    var heat = 0f
}
private class Bolt(val path: List<Edge>, val speed: Float, val shape: List<List<Offset>>) {
    var at = 0f
}
private class Spark(var x: Float, var y: Float, val vx: Float, var vy: Float, var life: Float)
private class Arc(val points: List<Offset>, var life: Float)

/** Сеть вокруг щита. Координаты в dp от центра, поэтому она одинаково сходится к кнопке на любом экране. */
private class CyberScene {
    private val random = Random(19)
    val stars = List(150) {
        val a = random.nextFloat()
        Star(random.nextFloat(), random.nextFloat(), 0.3f + a * random.nextFloat() * 1.4f, 0.25f + random.nextFloat() * 0.9f, random.nextFloat() * TAU, random.nextFloat() > 0.8f)
    }
    val nodes = ArrayList<Node>()
    val edges = ArrayList<Edge>()
    val bolts = ArrayList<Bolt>()
    val sparks = ArrayList<Spark>()
    val arcs = ArrayList<Arc>()
    private val grid = ArrayList<List<Node>>()
    var charge = 0f
    var time = 0f
    var glint = 0f
    private var boltTimer = 0f
    private var sparkTimer = 0f
    private var arcTimer = 0f

    init {
        val rings = floatArrayOf(84f, 122f, 170f, 235f, 320f, 435f, 590f, 790f)
        val spokes = 22
        for (ring in rings.indices) {
            val row = List(spokes) { spoke ->
                val angle = (spoke + (ring % 2) * 0.5f) / spokes * TAU + (random.nextFloat() - 0.5f) * 0.09f
                val radius = rings[ring] * (1f + (random.nextFloat() - 0.5f) * 0.09f)
                Node(cos(angle) * radius, sin(angle) * radius * 0.97f, ring / (rings.size - 1f), 0.3f + random.nextFloat() * 0.6f, random.nextFloat() * TAU)
            }
            grid.add(row)
            nodes.addAll(row)
        }
        for (ring in rings.indices) for (spoke in 0 until spokes) {
            val here = grid[ring][spoke]
            if (ring > 0) {
                inward(here, grid[ring - 1][spoke])
                inward(here, grid[ring - 1][(spoke + if (ring % 2 == 1) 1 else spokes - 1) % spokes])
            }
            if (random.nextFloat() > 0.42f) edges.add(Edge(here, grid[ring][(spoke + 1) % spokes]))
        }
    }

    private fun inward(from: Node, to: Node) {
        val edge = Edge(from, to)
        edges.add(edge)
        from.toward.add(edge)
    }

    private fun jagged(ax: Float, ay: Float, bx: Float, by: Float, amount: Float): List<Offset> {
        val dx = bx - ax
        val dy = by - ay
        val length = max(1f, sqrt(dx * dx + dy * dy))
        return List(6) { i ->
            if (i == 0 || i == 5) {
                Offset(if (i == 0) ax else bx, if (i == 0) ay else by)
            } else {
                val t = i / 5f
                val off = (Random.nextFloat() - 0.5f) * amount * min(1f, length / 60f)
                Offset(ax + dx * t - dy / length * off, ay + dy * t + dx / length * off)
            }
        }
    }

    private fun spawnBolt() {
        // Молния стартует с окраины и по связям бежит внутрь, к щиту.
        var node: Node? = grid[3 + Random.nextInt(3)].random()
        val path = ArrayList<Edge>()
        while (node != null && node.toward.isNotEmpty()) {
            val edge = node.toward.random()
            path.add(edge)
            node = edge.b
        }
        if (path.isNotEmpty()) {
            bolts.add(Bolt(path, 3.2f + Random.nextFloat() * 2.6f, path.map { jagged(it.a.x, it.a.y, it.b.x, it.b.y, 11f) }))
        }
    }

    fun update(dt: Float, on: Boolean) {
        time += dt
        charge += ((if (on) 1f else 0f) - charge) * min(1f, dt * 2.6f)
        glint = max(0f, glint - dt * 1.5f)
        for (edge in edges) edge.heat = max(0f, edge.heat - dt * 1.6f)
        for (node in nodes) node.flash = max(0f, node.flash - dt * 2.4f)
        if (on) {
            boltTimer -= dt
            if (boltTimer <= 0f) {
                spawnBolt()
                boltTimer = 0.09f + Random.nextFloat() * 0.2f
            }
            sparkTimer -= dt
            while (sparkTimer <= 0f) {
                sparkTimer += 0.022f
                val angle = Random.nextFloat() * TAU
                val edgeRadius = 66f + Random.nextFloat() * 2f
                val push = 24f + Random.nextFloat() * 70f
                sparks.add(Spark(cos(angle) * edgeRadius, sin(angle) * edgeRadius, cos(angle) * push, sin(angle) * push - 12f, 0.3f + Random.nextFloat() * 0.55f))
            }
            arcTimer -= dt
            if (arcTimer <= 0f) {
                arcTimer = 0.05f + Random.nextFloat() * 0.14f
                val a = Random.nextFloat() * TAU
                val b = a + 0.5f + Random.nextFloat() * 0.9f
                arcs.add(Arc(jagged(cos(a) * 67f, sin(a) * 67f, cos(b) * 67f, sin(b) * 67f, 18f), 0.11f))
            }
        }
        val bolt = bolts.iterator()
        while (bolt.hasNext()) {
            val b = bolt.next()
            val before = b.at.toInt()
            b.at += b.speed * dt
            val after = b.at.toInt()
            if (after != before && before < b.path.size) {
                b.path[before].heat = 1f
                b.path[before].b.flash = 1f
            }
            if (after >= b.path.size) {
                bolt.remove()
                if (on) glint = min(1f, glint + 0.35f)
            }
        }
        val arc = arcs.iterator()
        while (arc.hasNext()) {
            val a = arc.next()
            a.life -= dt
            if (a.life <= 0f) arc.remove()
        }
        val spark = sparks.iterator()
        while (spark.hasNext()) {
            val p = spark.next()
            p.life -= dt
            if (p.life <= 0f) {
                spark.remove()
            } else {
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.vy += 60f * dt
            }
        }
    }
}

private fun lerpFloat(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Фон главного экрана: звёзды и сеть, сходящаяся к кнопке. Выключено: всё тихо мерцает. Включено: бегут молнии. */
@Composable
fun CyberBackdrop(connected: Boolean, anchored: Boolean, modifier: Modifier = Modifier) {
    val scene = remember { CyberScene() }
    var frame by remember { mutableIntStateOf(0) }
    val on by rememberUpdatedState(connected)
    LaunchedEffect(Unit) {
        var last = withFrameMillis { it }
        while (true) {
            val now = withFrameMillis { it }
            scene.update(min(0.05f, (now - last) / 1000f), on)
            last = now
            frame++
            // Пока VPN выключен, движение медленное: хватит меньшего числа кадров и батарея не тратится зря.
            if (!on && scene.charge < 0.02f) delay(45)
        }
    }
    Canvas(modifier.fillMaxSize()) {
        frame.let { }
        val w = size.width
        val h = size.height
        val u = density
        val anchor = CyberAnchor.center
        // На остальных вкладках кнопки нет: сеть сходится к верху экрана, где заголовок.
        val cx = if (anchored && anchor.isSpecified) anchor.x else w / 2
        val cy = if (anchored && anchor.isSpecified) anchor.y else h * 0.18f
        val middle = Offset(cx, cy)
        val charge = scene.charge
        val ringScale = if (anchored && CyberAnchor.ringRadiusPx.isFinite()) (CyberAnchor.ringRadiusPx / u / 67f).coerceIn(0.8f, 2.4f) else 1f
        val t = scene.time
        val energy = androidx.compose.ui.graphics.lerp(Color(0xFFD6A363), Color(0xFF46FF91), charge)
        drawRect(Color(0xFF100D0A))
        drawCircle(
            Brush.radialGradient(
                0f to androidx.compose.ui.graphics.lerp(Color(0xFF382314), Color(0xFF123523), charge),
                0.42f to Color(0xFF1B140E),
                1f to Color(0xFF100D0A),
                center = middle,
                radius = 620 * u,
            ),
            620 * u,
            middle,
        )
        for (star in scene.stars) {
            val twinkle = 0.45f + 0.55f * sin(t * star.speed + star.phase)
            drawCircle(if (star.cold) Color(0xFFFFD9A0) else Color(0xFFFFF2DE), star.radius * u, Offset(star.x * w, star.y * h), alpha = (0.18f + 0.62f * twinkle * twinkle).coerceIn(0f, 1f))
        }
        for (edge in scene.edges) {
            val ax = cx + edge.a.x * u
            val ay = cy + edge.a.y * u
            val bx = cx + edge.b.x * u
            val by = cy + edge.b.y * u
            if (max(ax, bx) < 0f || min(ax, bx) > w || max(ay, by) < 0f || min(ay, by) > h) continue
            val wave = 0.5f + 0.5f * sin(t * 0.55f + edge.a.phase)
            val base = (0.09f + 0.1f * wave) * (1f - edge.a.depth * 0.55f) + 0.1f * charge * (1f - edge.a.depth * 0.5f)
            drawLine(
                if (edge.heat > 0.05f) Color(0xFF8DFFBF) else energy,
                Offset(ax, ay), Offset(bx, by),
                strokeWidth = (0.6f + edge.heat * 1.1f) * u,
                cap = StrokeCap.Round,
                alpha = (base + edge.heat * 0.8f).coerceIn(0f, 1f),
            )
        }
        for (node in scene.nodes) {
            val at = Offset(cx + node.x * u, cy + node.y * u)
            if (at.x < -8f || at.x > w + 8f || at.y < -8f || at.y > h + 8f) continue
            val blink = 0.5f + 0.5f * sin(t * node.speed + node.phase)
            val radius = (1.7f - node.depth * 0.8f) * (1f + node.flash * 1.5f) * u
            drawCircle(
                if (node.flash > 0.1f) Color.White else Color(0xFFD6A363), radius, at,
                alpha = ((0.16f + 0.42f * blink * blink) * (1f - node.depth * 0.3f) + 0.2f * charge + node.flash).coerceIn(0f, 1f),
            )
            if (node.flash > 0.05f) drawCircle(Color(0xFF39FF91), radius * 4f, at, alpha = node.flash * 0.35f, blendMode = BlendMode.Plus)
        }
        for (bolt in scene.bolts) {
            val step = bolt.at.toInt()
            for (k in max(0, step - 1)..min(step, bolt.shape.size - 1)) {
                val points = bolt.shape[k]
                val fade = if (k == step) 1f else max(0f, 1f - (bolt.at - step))
                val limit = if (k == step) (bolt.at - step) * (points.size - 1) else points.size - 1f
                val line = Path()
                line.moveTo(cx + points[0].x * u, cy + points[0].y * u)
                var q = 1
                while (q <= limit && q < points.size) {
                    line.lineTo(cx + points[q].x * u, cy + points[q].y * u)
                    q++
                }
                drawPath(line, Color(0xFF46FF91), alpha = fade * 0.32f, style = Stroke(4.5f * u, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
                drawPath(line, Color(0xFFEFFFFF), alpha = fade, style = Stroke(1.1f * u, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            }
        }
        // Свечение и бегущий пунктир вокруг щита.
        val pulse = 0.5f + 0.5f * sin(t * if (charge > 0.5f) 2.2f else 0.8f)
        drawCircle(
            Brush.radialGradient(listOf(energy, Color.Transparent), middle, (118f + 20f * charge) * u),
            140 * u, middle,
            alpha = (0.06f + 0.04f * pulse + 0.15f * charge).coerceIn(0f, 1f),
            blendMode = BlendMode.Plus,
        )
        drawCircle(
            energy, 69 * ringScale * u, middle, alpha = (0.28f + 0.5f * charge).coerceIn(0f, 1f),
            style = Stroke(1.3f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * u, 7 * u), -t * lerpFloat(4f, 26f, charge) * u)),
        )
        for (arc in scene.arcs) {
            val line = Path()
            arc.points.forEachIndexed { i, p ->
                if (i == 0) line.moveTo(cx + p.x * ringScale * u, cy + p.y * ringScale * u) else line.lineTo(cx + p.x * ringScale * u, cy + p.y * ringScale * u)
            }
            drawPath(line, Color(0xFF46FF91), alpha = 0.4f, style = Stroke(3.6f * u), blendMode = BlendMode.Plus)
            drawPath(line, Color.White, alpha = 0.95f, style = Stroke(1f * u), blendMode = BlendMode.Plus)
        }
        for (spark in scene.sparks) {
            val head = Offset(cx + spark.x * ringScale * u, cy + spark.y * ringScale * u)
            drawLine(
                if (spark.life > 0.25f) Color.White else Color(0xFF59FF9A),
                head, Offset(head.x - spark.vx * 0.022f * u, head.y - spark.vy * 0.022f * u),
                strokeWidth = 1.2f * u, alpha = min(1f, spark.life * 2.4f), blendMode = BlendMode.Plus,
            )
        }
        if (scene.glint > 0.01f) {
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), middle, 72 * u), 72 * u, middle, alpha = scene.glint * 0.5f, blendMode = BlendMode.Plus)
        }
    }
}

/** Кнопка подключения: логотип в центре сети. При включённом VPN по щиту бежит блик и вспыхивает искра. */
@Composable
fun CyberOrb(
    phase: OrbPhase,
    title: String,
    subtitle: String,
    titleColor: Color,
    subtitleColor: Color,
    logoUrl: String,
    onClick: () -> Unit,
    orbSize: Int = 216,
    logoSize: Int = 172,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.94f else 1f)
    val power by animateFloatAsState(if (phase == OrbPhase.CONNECTED) 1f else if (phase == OrbPhase.CONNECTING) 0.6f else 0f, tween(700))
    val animate = decorativeMotionEnabled() && phase != OrbPhase.IDLE
    val transition = if (animate) rememberInfiniteTransition() else null
    val pulse = transition?.animateFloat(0f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse))
    val orbit = transition?.animateFloat(0f, 360f, infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Restart))
    val connected = phase == OrbPhase.CONNECTED
    val dark = LocalDarkAppearance.current
    val dim = remember { ColorMatrix() }
    val logoFilter = remember(power) {
        dim.setToSaturation(0.55f + 0.45f * power)
        ColorFilter.colorMatrix(ColorMatrix(dim.values.copyOf()))
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.size(orbSize.dp)
                .cyberAnchor()
                .clickable(interaction, indication = null, role = Role.Button, onClickLabel = title, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            // The bundled bear is always visible, including offline and on first launch.
            // Keep image rendering independent from the decorative glow and blend effects.
            Image(
                painter = connectBearPainter(festive = true),
                contentDescription = "Медведь — " + title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(logoSize.dp).graphicsLayer {
                    val scale = press * (1f + 0.025f * (pulse?.value ?: 0f) * power)
                    scaleX = scale
                    scaleY = scale
                },
            )
            if (phase == OrbPhase.CONNECTING && animate) ConnectingIgnition(logoSize)
            if (connected) Canvas(Modifier.fillMaxSize()) {
                val radius = (logoSize / 2f + 8f).dp.toPx()
                val outerRadius = radius + 8.dp.toPx()
                val glowRadius = size.minDimension / 2f
                val ring = if (dark) Color(0xFF53F5B1) else Color(0xFF138257)
                val light = if (dark) Color(0xFFC9FFE5) else Color(0xFF006845)
                val halo = (if (dark) 0.30f else 0.20f) + 0.06f * (pulse?.value ?: 0f)
                drawCircle(
                    Brush.radialGradient(
                        (logoSize.dp.toPx() / 2f - 2.dp.toPx()) / glowRadius to Color.Transparent,
                        radius / glowRadius to ring.copy(alpha = halo),
                        1f to Color.Transparent,
                        center = center,
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                )
                drawCircle(ring, radius, alpha = 0.85f, style = Stroke(2.dp.toPx()))
                for (tick in 0 until 24) {
                    val angle = tick * TAU / 24f
                    val direction = Offset(cos(angle), sin(angle))
                    val major = tick % 6 == 0
                    val length = (if (major) 5f else 2f).dp.toPx()
                    drawLine(ring, center + direction * (outerRadius - length), center + direction * outerRadius,
                        strokeWidth = 1.dp.toPx(), alpha = if (major) 0.85f else 0.38f, cap = StrokeCap.Round)
                }
                for (index in 0..1) {
                    val head = (orbit?.value ?: 0f) + index * 180f
                    val sweep = if (index == 0) 78f else 44f
                    val bounds = Offset(center.x - radius, center.y - radius)
                    val diameter = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
                    drawArc(ring, head - sweep, sweep, false, bounds, diameter,
                        alpha = 0.3f, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
                    drawArc(light, head - sweep, sweep, false, bounds, diameter,
                        style = Stroke(2.8.dp.toPx(), cap = StrokeCap.Round))
                    val angle = head * TAU / 360f
                    val spark = center + Offset(cos(angle), sin(angle)) * radius
                    drawCircle(light, 3.dp.toPx(), spark)
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                drawBearGarland(logoSize.dp.toPx() / 2f, connected, (orbit?.value ?: 0f) * TAU / 360f, dark)
            }
        }
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, textAlign = TextAlign.Center, color = titleColor)
        Text(subtitle, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textAlign = TextAlign.Center, color = subtitleColor)
    }
}

private val GarlandColors = listOf(
    Color(0xFFFF536D), Color(0xFFFFCB55), Color(0xFF55EAC1),
    Color(0xFF65A7FF), Color(0xFFC687FF), Color(0xFFFF8F59),
)

private fun DrawScope.drawBearGarland(radius: Float, lit: Boolean, phase: Float, dark: Boolean) {
    val wireRadius = radius + 12.dp.toPx()
    val wire = if (dark) Color(0xFF424B47) else Color(0xFF66766C)
    drawCircle(wire, wireRadius, style = Stroke(1.25.dp.toPx()))
    for (index in 0 until 24) {
        val angle = index * TAU / 24f
        val direction = Offset(cos(angle), sin(angle))
        val bulb = center + direction * (wireRadius + 2.5.dp.toPx())
        val color = GarlandColors[index % GarlandColors.size]
        val shine = if (lit) 0.62f + 0.38f * (0.5f + 0.5f * cos(phase * 2f - angle * 3f)) else 0f
        drawLine(wire, center + direction * wireRadius, bulb, strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
        if (lit) {
            val haloRadius = (8f + 3f * shine).dp.toPx()
            drawCircle(
                Brush.radialGradient(listOf(color.copy(alpha = shine * 0.65f), Color.Transparent), bulb, haloRadius),
                haloRadius,
                bulb,
            )
        }
        drawCircle(if (lit) color.copy(alpha = shine) else wire, 3.2.dp.toPx(), bulb)
        if (lit) drawCircle(Color.White.copy(alpha = shine * 0.78f), 1.15.dp.toPx(), bulb - direction * 0.8.dp.toPx())
    }
}

@Composable
fun HolidayScreenGarlands(connected: Boolean, modifier: Modifier = Modifier) {
    val dark = LocalDarkAppearance.current
    val animate = decorativeMotionEnabled()
    val phase = if (connected && animate) {
        val transition = rememberInfiniteTransition(label = "holiday garlands")
        transition.animateFloat(
            initialValue = 0f, targetValue = TAU,
            animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
            label = "holiday lights",
        )
    } else null
    Spacer(modifier.drawWithCache {
        val margin = 4.dp.toPx()
        val wave = 7.dp.toPx()
        val top = 5.dp.toPx()
        val bottom = (size.height - 8.dp.toPx()).coerceAtLeast(top)
        val wire = if (dark) Color(0xFF43564E) else Color(0xFF92A398)
        val horizontalCount = (size.width / 21.dp.toPx()).toInt().coerceIn(10, 58)
        val verticalCount = (size.height / 26.dp.toPx()).toInt().coerceIn(10, 36)
        val horizontal = holidayStrand(horizontalCount, 0) { progress ->
            val sag = sin(progress * TAU)
            Offset(margin + (size.width - 2f * margin) * progress, top + sag * sag * wave)
        }
        val vertical = List(2) { side ->
            holidayStrand(verticalCount, 2 + side * 3) { progress ->
                val bend = 0.5f + 0.5f * sin(progress * TAU * 2f + side * 1.4f)
                val x = margin + bend * wave
                Offset(if (side == 0) x else size.width - x, top + (bottom - top) * progress)
            }
        }
        onDrawBehind {
            val angle = phase?.value ?: 0f
            drawHolidayStrand(horizontal, angle, connected, wire, dark)
            vertical.forEach { drawHolidayStrand(it, angle, connected, wire, dark) }
        }
    })
}

private data class HolidayStrand(val path: Path, val bulbs: List<Offset>, val colorOffset: Int)

private fun holidayStrand(count: Int, offset: Int, position: (Float) -> Offset): HolidayStrand {
    val path = Path().apply {
        val start = position(0f)
        moveTo(start.x, start.y)
        for (index in 1..64) {
            val point = position(index / 64f)
            lineTo(point.x, point.y)
        }
    }
    return HolidayStrand(path, List(count) { index -> position((index + 0.5f) / count) }, offset)
}

private fun DrawScope.drawHolidayStrand(strand: HolidayStrand, phase: Float, connected: Boolean, wire: Color, dark: Boolean) {
    drawPath(strand.path, wire, alpha = if (dark) 0.8f else 0.7f, style = Stroke(1.05.dp.toPx()))
    val offset = strand.colorOffset
    strand.bulbs.forEachIndexed { index, point ->
        val color = GarlandColors[(index + offset) % GarlandColors.size]
        if (connected) {
            val brightness = 0.63f + 0.37f * cos(phase - (index + offset) * 0.78f)
            val halo = (7f + 3f * brightness).dp.toPx()
            drawCircle(
                Brush.radialGradient(listOf(color.copy(alpha = brightness * if (dark) 0.58f else 0.37f), Color.Transparent), point, halo),
                halo,
                point,
            )
            drawCircle(color, 2.35.dp.toPx(), point, alpha = 0.55f + brightness * 0.45f)
            drawCircle(Color.White, 0.68.dp.toPx(), point - Offset(0.5.dp.toPx(), 0.5.dp.toPx()),
                alpha = brightness)
        } else {
            drawCircle(wire, 1.8.dp.toPx(), point, alpha = if (dark) 0.83f else 0.7f)
        }
    }
}

/** Искры запуска существуют только во время подключения и не меняют фон сети. */
@Composable
private fun ConnectingIgnition(logoSize: Int) {
    val transition = rememberInfiniteTransition()
    val turn by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart))
    Canvas(Modifier.fillMaxSize()) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = (logoSize * 0.54f).dp.toPx()
        val gold = Color(0xFFFFBF69)
        val hot = Color(0xFFFFF1CF)
        drawCircle(gold, radius, center, alpha = 0.1f, style = Stroke(6.dp.toPx()))
        repeat(3) { cluster ->
            val headAngle = (turn + cluster / 3f) * TAU
            val flicker = 0.45f + 0.55f * (0.5f + 0.5f * sin(turn * TAU * 11f + cluster * 2f))
            val arc = Path()
            repeat(9) { point ->
                val a = headAngle - 0.36f + point * 0.045f
                val jitter = if (point == 0 || point == 8) 0f else sin(point * 7f + turn * TAU * 13f + cluster) * 2.8.dp.toPx()
                val at = center + Offset(cos(a), sin(a)) * (radius + jitter)
                if (point == 0) arc.moveTo(at.x, at.y) else arc.lineTo(at.x, at.y)
            }
            drawPath(arc, gold, alpha = 0.22f * flicker, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
            drawPath(arc, hot, alpha = flicker, style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round))
        }
        repeat(18) { index ->
            val life = (turn * 4f + index * 0.618034f) % 1f
            val angle = index * 2.399963f + turn * 0.7f
            val direction = Offset(cos(angle), sin(angle))
            val head = center + direction * (radius + life * 18.dp.toPx())
            val tail = head - direction * ((2f + life * 5f).dp.toPx())
            val fade = (1f - life) * (1f - life)
            drawLine(gold, tail, head, strokeWidth = 3.dp.toPx(), alpha = fade * 0.2f, cap = StrokeCap.Round)
            drawLine(hot, tail, head, strokeWidth = 0.9.dp.toPx(), alpha = fade, cap = StrokeCap.Round)
            drawCircle(hot, 0.9.dp.toPx(), head, alpha = fade)
        }
    }
}

private enum class ToastKind(val color: Color, val icon: ImageVector) {
    OK(Color(0xFF5CF2B0), TabIcons.Check),
    WARN(Color(0xFFFF8A94), TabIcons.Alert),
    INFO(Color(0xFF6FEBFF), TabIcons.Bolt),
}

private val TOAST_BAD = Regex("(?i)не удалось|ошибк|нет связи|сначала|минимальн|максимальн|закончил|недоступ|превышен|не найден|повреж")
private val TOAST_GOOD = Regex("(?i)готово|подключён|удалено|добавлен|применён|куплен|оплачен|продлен|успеш")

/** Уведомление внутри приложения: выезжает сверху, полоска показывает, сколько оно ещё будет видно, нажатие закрывает. */
@Composable
fun CyberToastHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier.widthIn(max = 560.dp).fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) { data ->
        val text = data.visuals.message
        val kind = when {
            TOAST_BAD.containsMatchIn(text) -> ToastKind.WARN
            TOAST_GOOD.containsMatchIn(text) -> ToastKind.OK
            else -> ToastKind.INFO
        }
        val enter = remember(data) { Animatable(0f) }
        val left = remember(data) { Animatable(1f) }
        LaunchedEffect(data) { enter.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)) }
        LaunchedEffect(data) { left.animateTo(0f, tween(4000, easing = LinearEasing)) }
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier.fillMaxWidth()
                .graphicsLayer {
                    translationY = (enter.value - 1f) * 90.dp.toPx()
                    alpha = enter.value.coerceIn(0f, 1f)
                }
                .shadow(14.dp, shape, ambientColor = kind.color, spotColor = kind.color)
                .clip(shape)
                .background(Color(0xF5071525))
                .border(1.dp, kind.color.copy(alpha = 0.75f), shape)
                .clickable(onClickLabel = "Закрыть уведомление") { data.dismiss() },
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(kind.color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(kind.icon, contentDescription = null, tint = kind.color, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(text, color = Color(0xFFF4EADC), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(left.value).height(2.dp).background(kind.color))
        }
    }
}

/** Кнопка-подарок: тёплый цвет выделяет её среди холодных, блик и покачивание привлекают внимание. */
@Composable
fun GiftButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition()
    val shine by transition.animateFloat(-0.4f, 1.4f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart))
    val wobble by transition.animateFloat(-9f, 9f, infiniteRepeatable(tween(650), RepeatMode.Reverse))
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().height(60.dp).clip(shape)
            .graphicsLayer { alpha = if (enabled) 1f else 0.55f }
            .drawBehind {
                drawRect(Brush.horizontalGradient(listOf(Color(0xFFFFB03A), Color(0xFFFF5E7E), Color(0xFFD63BE8))))
                val x = shine * size.width
                drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.42f), Color.Transparent), Offset(x - 70.dp.toPx(), 0f), Offset(x + 70.dp.toPx(), size.height)))
            }
            .border(1.dp, Color.White.copy(alpha = 0.45f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🎁", fontSize = 24.sp, modifier = Modifier.graphicsLayer { rotationZ = wobble })
        Spacer(Modifier.width(10.dp))
        Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = Color.White, maxLines = 1)
    }
}

/** Подключаться не к чему: подписки нет или она не активна. Пока список не загружен, это неизвестно. */
val UiState.needsPlan: Boolean
    get() = subscriptionsLoaded && subscription.let { it == null || !it.isUsable }

val UiState.hadPlan: Boolean
    get() = subscription?.status?.lowercase() in setOf("expired", "limited", "disabled")

/** Без подписки главным действием становится её получение. */
@Composable
fun PlanOffers(state: UiState, onBuy: () -> Unit, onTrial: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GradientButton(if (state.hadPlan) "Продлить подписку" else "Купить подписку", onBuy)
        state.trial?.takeIf { it.available && !it.requiresPayment && (!it.appSignupOffer || !state.hadPlan) }?.let { trial ->
            GiftButton(if (trial.appSignupOffer) trial.appSignupLabel else trialLabel(trial.days), enabled = !state.busy, onClick = onTrial)
        }
    }
}

private fun trialLabel(days: Int): String {
    if (days <= 0) return "Попробовать бесплатно"
    val word = when {
        days % 100 in 11..14 -> "дней"
        days % 10 == 1 -> "день"
        days % 10 in 2..4 -> "дня"
        else -> "дней"
    }
    return "Попробовать бесплатно $days $word"
}

@Composable
fun ServerRefreshButton(state: UiState, onPing: () -> Unit, modifier: Modifier = Modifier) {
    val checking = state.refreshing || state.pinging.isNotEmpty()
    val content = LocalContentColor.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().height(46.dp).clip(shape)
            .background(content.copy(alpha = 0.09f))
            .border(1.dp, content.copy(alpha = 0.2f), shape)
            .clickable(enabled = !checking, role = Role.Button, onClick = onPing)
            .graphicsLayer { alpha = if (!checking) 1f else 0.45f }
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TabIcons.Refresh, contentDescription = null, tint = content, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(5.dp))
        Text(if (checking) "Обновляем…" else "Обновить", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = content, maxLines = 1)
    }
}

/** Пинг цветом: зелёный хорошо, жёлтый терпимо, красный плохо. */
@Composable
fun PingBadge(node: ServerNode, state: UiState) {
    val known = state.pings.containsKey(node.id)
    val ms = state.pings[node.id]
    val color = when {
        ms == null -> Color(0xFFFF7A86)
        ms < 120 -> Color(0xFF65E6A8)
        ms < 300 -> Color(0xFFFFC46B)
        else -> Color(0xFFFF7A86)
    }
    if (known) {
        Text(
            if (ms == null) "нет ответа" else "$ms мс",
            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.15f)).padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

/** Строка сервера: выбранный отмечен галочкой, справа пинг и кнопка его обновить. */
@Composable
fun ServerRow(node: ServerNode, state: UiState, mutedColor: Color, onSelect: () -> Unit, onPing: () -> Unit) {
    val selected = node.id == state.selectedNode?.id
    val primary = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(shape)
            .background(if (selected) primary.copy(alpha = 0.26f) else Color.Transparent)
            .clickable(onClick = onSelect)
            .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(node.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
            Text(node.protocol.uppercase(), fontSize = 11.sp, color = mutedColor)
        }
        if (selected) Icon(TabIcons.Check, contentDescription = "Выбран", tint = Color(0xFF65E6A8), modifier = Modifier.padding(horizontal = 6.dp).size(20.dp))
        PingBadge(node, state)
        ActionHint("Проверить пинг сервера") { Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(enabled = node.id !in state.pinging, role = Role.Button, onClickLabel = "Проверить пинг", onClick = onPing),
            contentAlignment = Alignment.Center,
        ) {
            if (node.id in state.pinging) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            } else {
                Icon(TabIcons.Refresh, contentDescription = "Проверить пинг", tint = mutedColor, modifier = Modifier.size(20.dp))
            }
        } }
    }
}

/** Цвета кибер-стиля для всех вкладок: кнопки, карточки и текст подстраиваются сами. */
@Composable
fun CyberTheme(enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    val panel = Color(0xFF1B140E)
    val text = Color(0xFFF4EADC)
    val muted = Color(0xFFBAA58B)
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            primary = Color(0xFFD6A363), onPrimary = Color(0xFF160E07),
            secondary = Color(0xFFBF864C), onSecondary = Color(0xFF160E07),
            background = Color(0xFF100D0A), onBackground = text,
            surface = panel, onSurface = text,
            surfaceVariant = Color(0xF51B140E), onSurfaceVariant = muted,
            surfaceContainer = panel, surfaceContainerHigh = panel, surfaceContainerLow = panel,
            outline = Color(0xFF493320), error = Color(0xFFFF8A94), onError = Color(0xFF2B0A10),
        ),
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
        content = content,
    )
}

/** Сердечный ритм линии: тихий подъём, резкий зубец и затухание. */
private fun beat(p: Float): Float = when {
    p < 0.05f -> 0f
    p < 0.15f -> 0.12f * sin(PI.toFloat() * (p - 0.05f) / 0.1f)
    p < 0.22f -> 0f
    p < 0.25f -> -0.15f * (p - 0.22f) / 0.03f
    p < 0.29f -> -0.15f + 1.15f * (p - 0.25f) / 0.04f
    p < 0.33f -> 1f - 1.3f * (p - 0.29f) / 0.04f
    p < 0.37f -> -0.3f + 0.3f * (p - 0.33f) / 0.04f
    p < 0.45f -> 0f
    p < 0.6f -> 0.22f * sin(PI.toFloat() * (p - 0.45f) / 0.15f)
    else -> 0f
}

/** Шкала-пульс: чем быстрее идёт интернет, тем чаще и выше зубцы. Цифры рядом настоящие, из счётчиков трафика. */
@Composable
fun SpeedPulse(speed: Speed, modifier: Modifier = Modifier) {
    val samples = remember { FloatArray(PULSE_POINTS) }
    var head by remember { mutableIntStateOf(0) }
    val target by rememberUpdatedState(SpeedFormat.level(speed))
    LaunchedEffect(Unit) {
        var last = withFrameMillis { it }
        var level = 0f
        var phase = 0f
        var carry = 0f
        var at = 0
        while (true) {
            val now = withFrameMillis { it }
            val dt = min(0.05f, (now - last) / 1000f)
            last = now
            level += (target - level) * min(1f, dt * 3f)
            carry += dt * PULSE_POINTS_PER_SECOND
            while (carry >= 1f) {
                carry -= 1f
                phase = (phase + (0.55f + 3.2f * level) / PULSE_POINTS_PER_SECOND) % 1f
                val noise = (Random.nextFloat() - 0.5f) * (0.015f + 0.05f * level)
                samples[at] = beat(phase) * (0.06f + 0.94f * level) + noise
                at = (at + 1) % PULSE_POINTS
            }
            head = at
        }
    }
    val shape = RoundedCornerShape(14.dp)
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary
    val pulseTip = colors.onSurface
    Row(
        modifier.fillMaxWidth().clip(shape).background(colors.surfaceVariant).border(1.dp, colors.outline.copy(alpha = 0.2f), shape).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.weight(1f).height(46.dp)) {
            val start = head
            val middle = size.height * 0.62f
            val rise = size.height * 0.55f
            val step = size.width / (PULSE_POINTS - 1)
            val line = Path()
            for (i in 0 until PULSE_POINTS) {
                val x = i * step
                val y = middle - samples[(start + i) % PULSE_POINTS] * rise
                if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
            val fade = Brush.horizontalGradient(listOf(Color.Transparent, accent, pulseTip))
            drawPath(line, fade, alpha = 0.28f, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(line, fade, style = Stroke(1.8f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val tip = Offset(size.width, middle - samples[(start + PULSE_POINTS - 1) % PULSE_POINTS] * rise)
            drawCircle(accent, 6.dp.toPx(), tip, alpha = 0.35f)
            drawCircle(pulseTip, 2.5f.dp.toPx(), tip)
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("↓ " + SpeedFormat.label(speed.down), fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.tertiary, maxLines = 1)
            Text("↑ " + SpeedFormat.label(speed.up), fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant, maxLines = 1)
        }
    }
}

private const val PULSE_POINTS = 150
private const val PULSE_POINTS_PER_SECOND = 50f
