package app.vpn.client.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Приложение на устройстве. [background] означает, что у него нет значка на рабочем столе: это службы и фоновые компоненты. */
data class InstalledApp(val packageName: String, val label: String, val background: Boolean = false)

object InstalledApps {
    /**
     * Только приложения с ярлыком на рабочем столе: без QUERY_ALL_PACKAGES Android 11+ показывает лишь их
     * (видимость задана блоком <queries> с MAIN/LAUNCHER в манифесте). Так же устроено в RVC.
     */
    fun list(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != context.packageName }
            .filter { pm.checkPermission(android.Manifest.permission.INTERNET, it) == PackageManager.PERMISSION_GRANTED }
            .map { InstalledApp(it, pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString(), false) }
            .sortedBy { it.label.lowercase() }
    }
}

/** Настройка «Приложения без VPN»: выбранные приложения работают напрямую. */
@Composable
fun BypassScreen(state: UiState, onLoad: () -> Unit, onToggle: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var showBackground by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { onLoad() }
    val text = query.trim().lowercase()
    val found = state.installedApps.filter { text.isEmpty() || text in it.label.lowercase() || text in it.packageName.lowercase() }
    val excluded = found.filter { it.packageName in state.bypassApps }
    val others = found.filter { it.packageName !in state.bypassApps && (showBackground || !it.background) }
    LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                BrandTextButton(onClick = onBack) { Text("← Назад") }
                Text("Приложения без VPN", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = colors.onBackground)
                BypassGuideCard()
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Поиск") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                if (state.installedApps.any { it.background }) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Switch) { showBackground = !showBackground }.padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Показать системные и фоновые", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, modifier = Modifier.weight(1f))
                        Switch(checked = showBackground, onCheckedChange = { showBackground = it })
                    }
                }
            }
        }
        if (state.installedApps.isEmpty()) {
            item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        }
        if (excluded.isNotEmpty()) {
            item { BypassTitle("Работают без VPN") }
            items(excluded, key = { "on-${it.packageName}" }) { app -> BypassRow(app, true) { onToggle(app.packageName) } }
        }
        if (others.isNotEmpty()) {
            item { BypassTitle("Через VPN") }
            items(others, key = { "off-${it.packageName}" }) { app -> BypassRow(app, false) { onToggle(app.packageName) } }
        }
        if (state.installedApps.isNotEmpty() && excluded.isEmpty() && others.isEmpty()) {
            item { Text("Ничего не найдено", fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(4.dp)) }
        }
        item { Spacer(Modifier.padding(bottom = 12.dp)) }
    }
}

@Composable
private fun BypassTitle(text: String) {
    Text(text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
}

@Composable
private fun BypassRow(app: InstalledApp, checked: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    val icon by produceState<ImageBitmap?>(null, app.packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(app.packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceVariant).border(1.dp, if (checked) colors.primary else colors.outline.copy(alpha = 0.4f), shape)
            .clickable(role = Role.Switch, onClickLabel = app.label, onClick = onToggle).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            val image = icon
            if (image != null) {
                Image(image, contentDescription = null, modifier = Modifier.size(34.dp))
            } else {
                Icon(TabIcons.More, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (app.background) Text("Фоновое", fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}
