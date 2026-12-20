package app.vpn.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.AppUpdate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun sizeLabel(bytes: Long) = if (bytes > 0) " · ${bytes / 1_048_576} МБ" else ""

data class UpdateDownloadState(val progress: Int?, val ready: Boolean, val error: String?, val readyLabel: String = "Установить")

@Composable
private fun DownloadControls(update: AppUpdate, download: UpdateDownloadState?, onInstall: () -> Unit) {
    val progress = download?.progress
    if (progress != null) {
        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        Text("Загрузка: $progress%", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (download?.ready == true && download.error == null) {
        Text("SHA-256 проверена · файл готов", color = MaterialTheme.colorScheme.tertiary, fontSize = 14.sp)
    }
    download?.error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
    Button(onClick = onInstall, enabled = progress == null, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(54.dp)) {
        Text(
            when {
                download == null -> "Скачать в браузере${sizeLabel(update.size)}"
                progress != null -> "Загружаем…"
                download.ready -> download.readyLabel
                else -> "Обновить до ${update.versionName}${sizeLabel(update.size)}"
            },
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Вкладка обновлений. */
@Composable
fun UpdatesScreen(
    state: UiState,
    versionName: String,
    onCheck: () -> Unit,
    onInstall: () -> Unit,
    installHint: String = "Нажмите «Установить» и подтвердите обновление в окне Android.",
    download: UpdateDownloadState? = null,
) {
    LaunchedEffect(Unit) { onCheck() }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Обновления", fontWeight = FontWeight.Bold, fontSize = 28.sp, color = colors.onBackground)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceVariant).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Установлена версия $versionName", fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            state.coreVersion?.let { Text(it, fontSize = 13.sp, color = colors.onSurfaceVariant) }
        }
        val update = state.update
        if (update != null) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceVariant).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("$versionName → ${update.versionName}", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = colors.primary, modifier = Modifier.fillMaxWidth())
                if (update.coreVersion.isNotBlank()) Text("Ядро Xray: ${update.coreVersion}", fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
                if (update.notes.isNotBlank()) Text(update.notes, color = colors.onSurface, modifier = Modifier.fillMaxWidth())
                DownloadControls(update, download, onInstall)
            }
        } else if (!state.updateChecking && state.updateCheckFailed == null && state.updateCheckedAt != null) {
            Text("У вас последняя версия", fontWeight = FontWeight.SemiBold, color = colors.tertiary)
        }
        state.updateCheckFailed?.let { Text(it, color = colors.error) }
        OutlinedButton(onClick = onCheck, enabled = !state.updateChecking, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.updateChecking) "Проверяем…" else "Проверить обновления")
        }
        state.updateCheckedAt?.let {
            Text(
                "Проверено в " + DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())),
                fontSize = 12.sp, color = colors.onSurfaceVariant,
            )
        }
        Text(installHint, fontSize = 12.sp, color = colors.onSurfaceVariant)
    }
}

/** Обязательное обновление: закрывает весь экран, закрыть его нельзя. VPN при этом продолжает работать. */
@Composable
fun MandatoryUpdateScreen(update: AppUpdate, download: UpdateDownloadState? = null, onInstall: () -> Unit) {
    BackHandler { }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(colors.background)
            .clickable(remember { MutableInteractionSource() }, indication = null) { },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(appLogoPainter(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(120.dp))
            Text(
                "ОБЯЗАТЕЛЬНОЕ ОБНОВЛЕНИЕ", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onPrimary,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(colors.error).padding(horizontal = 12.dp, vertical = 6.dp),
            )
            Text("Обновите приложение", fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = colors.onBackground)
            Text("Чтобы продолжить работу, установите версию ${update.versionName}.", textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            if (update.notes.isNotBlank()) {
                Text(update.notes, color = colors.onSurface, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant).padding(14.dp))
            }
            DownloadControls(update, download, onInstall)
        }
    }
}
