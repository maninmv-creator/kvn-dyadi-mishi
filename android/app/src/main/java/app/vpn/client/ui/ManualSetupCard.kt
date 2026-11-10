package app.vpn.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun ManualSetupCard(url: String?, onCopy: (String) -> Unit, onShare: (String) -> Unit) {
    var showQr by remember(url) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ссылка для подключения других устройств к Вашей подписке", style = MaterialTheme.typography.titleSmall)
            if (url.isNullOrBlank()) {
                Text("Ссылка появится после загрузки действующей подписки.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(url, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BrandTextButton(onClick = { onCopy(url) }, modifier = Modifier.weight(1f)) { Text("Скопировать") }
                    BrandTextButton(onClick = { onShare(url) }, modifier = Modifier.weight(1f)) { Text("Отправить") }
                }
                BrandTextButton(onClick = { showQr = true }) { Text("Показать QR-код") }
            }
        }
    }
    if (showQr && url != null) SubscriptionQrDialog(url) { showQr = false }
}
