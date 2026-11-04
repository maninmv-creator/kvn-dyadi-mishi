package app.vpn.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.client.data.RunningApp
import app.vpn.client.data.RunningApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Настройка «Приложения без VPN»: выбранные программы работают напрямую. */
@Composable
fun BypassScreen(state: UiState, onToggle: (String) -> Unit, onRefresh: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            onRefresh()
            delay(5000)
        }
    }
    val text = query.trim().lowercase()
    val running = state.runningApps.filter { text.isEmpty() || text in it.name.lowercase() }
    val runningNames = state.runningApps.map { it.name }.toSet()
    val excluded = state.bypassApps.sortedBy { it.lowercase() }.filter { text.isEmpty() || text in it.lowercase() }
    val others = running.filter { it.name !in state.bypassApps }
    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BrandTextButton(onClick = onBack) { Text("← Назад") }
            Text("Приложения без VPN", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = colors.onBackground)
            Text("Отмеченные программы работают напрямую, остальные через VPN. Если VPN включён, он на секунду переподключится.", fontSize = 13.sp, color = colors.onSurfaceVariant)
            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Поиск") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (excluded.isNotEmpty()) {
                    item { GroupTitle("Работают без VPN") }
                    items(excluded, key = { "on-$it" }) { name ->
                        val app = state.runningApps.firstOrNull { it.name == name }
                        BypassRow(name, app?.path, if (name in runningNames) "Запущено" else "Сейчас не запущено", true) { onToggle(name) }
                    }
                }
                item { GroupTitle("Запущенные программы") }
                if (others.isEmpty()) {
                    item { Text(if (text.isEmpty()) "Ищем запущенные программы…" else "Ничего не найдено", fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(4.dp)) }
                }
                items(others, key = { "off-${it.name}" }) { app ->
                    BypassRow(app.name, app.path, if (app.hasWindow) "Открыто окно" else "В трее или в фоне", false) { onToggle(app.name) }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
}

@Composable
private fun BypassRow(name: String, path: String?, hint: String, checked: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val icon by produceState<ImageBitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) { RunningApps.icon(path)?.toComposeImageBitmap() }
    }
    Row(
        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceVariant).border(1.dp, if (checked) colors.primary else colors.outline.copy(alpha = 0.4f), shape)
            .clickable(role = Role.Switch, onClickLabel = name, onClick = onToggle).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            val image = icon
            if (image != null) {
                Image(image, contentDescription = null, modifier = Modifier.size(28.dp))
            } else {
                Icon(TabIcons.More, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface, maxLines = 1)
            Text(hint, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1)
        }
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}
