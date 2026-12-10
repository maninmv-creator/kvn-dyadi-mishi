package app.vpn.client.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.client.data.DirectNetwork
import app.vpn.client.data.NetworkRestriction
import app.vpn.client.data.NetworkRestrictions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class NetworkProbe(
    val key: Any?,
    val offline: Boolean = false,
    val hint: String? = null,
    val direct: DirectNetwork? = null,
)

@Composable
internal fun NetworkRestrictionBadge(tunActive: Boolean, modifier: Modifier = Modifier) {
    val networkProbe = rememberNetworkProbe(tunActive)
    val visible = networkProbeVisible()
    var status by remember { mutableStateOf<NetworkRestriction?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    var show by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(networkProbe, refresh, visible) {
        if (!visible) return@LaunchedEffect
        var previous: Any? = null
        var next = 0L
        while (true) {
            val probe = withContext(Dispatchers.IO) { networkProbe() }
            if (System.nanoTime() >= next || previous != probe.key) {
                previous = probe.key
                hint = probe.hint
                status = null
                status = when {
                    probe.offline -> NetworkRestriction.OFFLINE
                    probe.direct == null -> NetworkRestriction.INCONCLUSIVE
                    else -> NetworkRestrictions.measure(probe.direct).takeIf {
                        withContext(Dispatchers.IO) { networkProbe().key == probe.key }
                    } ?: NetworkRestriction.INCONCLUSIVE
                }
                next = System.nanoTime() + if (status == NetworkRestriction.INCONCLUSIVE) 60_000_000_000 else 900_000_000_000
            }
            delay(3_000)
        }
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
    IconButton(onClick = { show = true; refresh++ }, modifier = modifier.size(40.dp).semantics {
        contentDescription = "Белые списки. $label"
    }) {
        Text(label, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("Белые списки") },
        text = { Text(detail) },
        confirmButton = { TextButton(onClick = { show = false }) { Text("Закрыть") } },
        dismissButton = { TextButton(onClick = { refresh++ }, enabled = status != null) { Text("Проверить ещё раз") } },
    )
}
