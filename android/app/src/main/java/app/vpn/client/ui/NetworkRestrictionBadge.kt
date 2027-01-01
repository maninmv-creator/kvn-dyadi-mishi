package app.vpn.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.client.data.DirectNetwork
import app.vpn.client.data.NetworkRestriction
import app.vpn.client.data.NetworkRestrictions
import app.vpn.core.RestrictionCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext

// Process-local only. Retain the last confirmed sample across navigation and activity recreation.
private data class NetworkSample(val key: Any, val result: NetworkRestriction, val at: Long)
@Volatile private var lastSample: NetworkSample? = null

internal data class NetworkProbe(
    val key: Any?,
    val offline: Boolean = false,
    val hint: String? = null,
    val direct: DirectNetwork? = null,
)

@Composable
@OptIn(FlowPreview::class)
internal fun NetworkRestrictionBadge(tunActive: Boolean, notify: (String) -> Unit, modifier: Modifier = Modifier) {
    val networkProbe = rememberNetworkProbe(tunActive)
    val networkChanges = rememberNetworkChanges(networkProbe)
    val visible = networkProbeVisible()
    var status by remember { mutableStateOf<NetworkRestriction?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    var checkedNetwork by remember { mutableStateOf<Any?>(null) }
    var checkedAt by remember { mutableStateOf(0L) }
    val manual = remember { MutableSharedFlow<Boolean>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    LaunchedEffect(networkProbe, networkChanges, visible) {
        if (!visible) return@LaunchedEffect
        suspend fun refresh(force: Boolean) {
            val probe = withContext(Dispatchers.IO) { networkProbe() }
            hint = probe.hint
            if (probe.direct == null) {
                checkedNetwork = null
                status = if (probe.offline) NetworkRestriction.OFFLINE else NetworkRestriction.INCONCLUSIVE
                return
            }
            val recent = lastSample
            if (!force && recent != null && recent.key == probe.key &&
                System.nanoTime() - recent.at in 0L until RestrictionCache.SAME_NETWORK_TTL_NANOS) {
                status = recent.result
                checkedNetwork = recent.key
                checkedAt = recent.at
                NetworkRestrictions.recordResult(recent.result)
                return
            }
            lastSample = null
            val cacheNanos = when (status) {
                NetworkRestriction.OPEN, NetworkRestriction.FILTERED -> RestrictionCache.SAME_NETWORK_TTL_NANOS
                NetworkRestriction.OFFLINE, NetworkRestriction.INCONCLUSIVE -> RestrictionCache.NEGATIVE_TTL_NANOS
                null -> 0L
            }
            if (!force && probe.key == checkedNetwork && System.nanoTime() - checkedAt < cacheNanos) return
            status = null
            val result = NetworkRestrictions.measure(probe.direct)
            checkedAt = System.nanoTime()
            checkedNetwork = probe.key
            val confirmed = if (withContext(Dispatchers.IO) { networkProbe().key == probe.key }) result else NetworkRestriction.INCONCLUSIVE
            if (probe.key != null && confirmed in setOf(NetworkRestriction.OPEN, NetworkRestriction.FILTERED)) {
                lastSample = NetworkSample(probe.key, confirmed, checkedAt)
            }
            NetworkRestrictions.recordResult(confirmed)
            status = confirmed
        }
        val timer = flow {
            emit(false)
            while (true) {
                delay(15 * 60_000L)
                emit(true)
            }
        }
        merge(timer, networkChanges.debounce(1_000L).map { false }, manual).collectLatest { refresh(it) }
    }

    val (label, detail) = when (status) {
        NetworkRestriction.OPEN -> "без БС" to "Оба зарубежных проверочных файла загрузились напрямую."
        NetworkRestriction.FILTERED -> "БС" to "Российский ресурс загрузился быстро. Обе зарубежные загрузки замедлились или остановились. Похоже, оператор применяет белые списки."
        NetworkRestriction.OFFLINE -> "нет сети" to "Нет доступной сети."
        NetworkRestriction.INCONCLUSIVE -> "БС ?" to (hint ?: "Определить ограничения не удалось. Попробуйте проверить ещё раз.")
        null -> "БС…" to "Сравниваем загрузку российских и зарубежных ресурсов."
    }
    val colors = MaterialTheme.colorScheme
    val tint = when (status) {
        NetworkRestriction.OPEN -> if (LocalDarkAppearance.current) Color(0xFF67DDA3) else Color(0xFF167649)
        NetworkRestriction.FILTERED -> if (LocalDarkAppearance.current) Color(0xFFFFCF78) else Color(0xFF805400)
        else -> colors.onSurfaceVariant
    }
    NetworkRestrictionMark(label, tint, modifier) {
        notify(detail)
        manual.tryEmit(true)
    }
}

@Composable
internal fun NetworkRestrictionMark(label: String, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.offset(y = 10.dp).defaultMinSize(minWidth = 48.dp, minHeight = 42.dp)
            .clip(shape).background(tint.copy(alpha = 0.1f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Белые списки. $label" }.padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        val caption = buildAnnotatedString {
            if (label == "без БС") {
                withStyle(SpanStyle(fontSize = 12.sp)) { append("без ") }
                withStyle(SpanStyle(fontSize = 20.sp)) { append("БС") }
            } else append(label)
        }
        Text(caption, color = tint, fontSize = when (label) {
                "нет сети" -> 13.sp
                "БС", "БС ?", "БС…" -> 20.sp
                else -> 30.sp
            },
            lineHeight = 32.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}
