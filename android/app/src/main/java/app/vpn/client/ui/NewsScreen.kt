package app.vpn.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.NewsItem
import app.vpn.core.parseIsoEpochSeconds
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru"))

private fun formatDate(iso: String?): String? =
    parseIsoEpochSeconds(iso)?.let { DATE.format(Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault())) }

@Composable
fun NewsAlertDialog(news: NewsItem, onClose: () -> Unit, onOpen: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(news.title, maxLines = 4, overflow = TextOverflow.Ellipsis) },
        text = {
            Text(
                news.body ?: news.summary,
                modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                fontSize = 16.sp,
                lineHeight = 24.sp,
            )
        },
        confirmButton = { TextButton(onClick = onOpen) { Text("Открыть новость") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Закрыть") } },
    )
}

@Composable
fun NewsScreen(state: UiState, onLoad: () -> Unit, onOpen: (NewsItem) -> Unit, onClose: () -> Unit, onOpenLink: (String) -> Unit) {
    LaunchedEffect(Unit) { onLoad() }
    val open = state.openNews
    if (open != null) {
        BackHandler(onBack = onClose)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BrandTextButton(onClick = onClose) { Text("← Назад") }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 1f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(18.dp))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(open.title, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 30.sp, color = MaterialTheme.colorScheme.onSurface)
                    formatDate(open.date)?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    val body = open.body
                    if (body == null) CircularProgressIndicator()
                    else Text(body, fontSize = 16.sp, lineHeight = 26.sp, color = MaterialTheme.colorScheme.onSurface)
                    open.link?.let { link -> Button(onClick = { onOpenLink(link) }, modifier = Modifier.fillMaxWidth()) { Text("Открыть ссылку") } }
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Новости", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MaterialTheme.colorScheme.onBackground)
        when {
            state.newsLoading && state.news.isEmpty() -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.news.isEmpty() -> Text("Новостей пока нет", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                for (item in state.news) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 1f)).border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(18.dp)).clickable { onOpen(item) }.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(item.title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (item.summary.isNotBlank()) Text(item.summary, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        formatDate(item.date)?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}
