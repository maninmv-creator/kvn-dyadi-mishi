package app.vpn.client.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.vpn.client.data.ApiException
import app.vpn.client.data.TvTransferClient
import app.vpn.core.TvPairing
import app.vpn.core.TvTarget
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

typealias ScanQr = ((String) -> Unit) -> Unit

fun encodeQr(value: String, size: Int) = QRCodeWriter().encode(
    value, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"),
)

@Composable
fun SubscriptionQr(value: String) {
    val matrix = remember(value) {
        runCatching { encodeQr(value, 0) }.getOrNull()
    }
    if (matrix == null) {
        Text("Не удалось показать QR-код.")
        return
    }
    Canvas(Modifier.size(248.dp)) {
        drawRect(Color.White)
        val cell = kotlin.math.floor(size.minDimension / matrix.width)
        val inset = (size.width - cell * matrix.width) / 2
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(inset + x * cell, inset + y * cell), Size(cell, cell))
        }
    }
}

@Composable
fun SubscriptionQrDialog(url: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("QR-код подписки") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SubscriptionQr(url)
                Text("Отсканируйте код на другом устройстве. Он содержит вашу ссылку подписки.")
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Закрыть") } },
    )
}

@Composable
fun ImportSubscriptionQr(onScan: ScanQr, onImport: (String) -> Unit) {
    var scanned by remember { mutableStateOf<String?>(null) }
    var invalid by remember { mutableStateOf(false) }
    Button(onClick = {
        onScan { result ->
            scanned = TvPairing.subscriptionUrl(result)
            invalid = scanned == null
        }
    }) { Text("Добавить подписку по QR-коду") }
    if (invalid) AlertDialog(
        onDismissRequest = { invalid = false },
        title = { Text("QR-код не подходит") },
        text = { Text("Отсканируйте QR-код со ссылкой подписки из личного кабинета.") },
        confirmButton = { TextButton(onClick = { invalid = false }) { Text("ОК") } },
    )
    scanned?.let { url ->
        AlertDialog(
            onDismissRequest = { scanned = null },
            title = { Text("Войти по подписке?") },
            text = { Text("Будет использована подписка с сайта ${java.net.URI(url).host}.") },
            confirmButton = { TextButton(onClick = { scanned = null; onImport(url) }) { Text("Добавить") } },
            dismissButton = { TextButton(onClick = { scanned = null }) { Text("Отмена") } },
        )
    }
}

@Composable
fun TvTransferScreen(url: String?, appName: String, onScan: ScanQr?, onImport: (String) -> Unit, onBack: () -> Unit) {
    val transfer = remember { TvTransferClient() }
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf(TvTarget.KVN) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = onBack) { Text("← Назад") }
            Text("Android TV", style = MaterialTheme.typography.headlineMedium)
            Text("Откройте на телевизоре экран добавления подписки и выберите приложение.")
            for (item in TvTarget.entries) {
                TextButton(enabled = !sending, onClick = { target = item; code = ""; message = "" }) {
                    Text(if (target == item) "✓ ${item.label}" else item.label)
                }
            }
            OutlinedTextField(value = code, onValueChange = { code = it.take(64) }, singleLine = true,
                enabled = !sending, label = { Text("Код с телевизора") }, modifier = Modifier.fillMaxWidth())
            if (onScan != null) TextButton(enabled = !sending, onClick = {
                onScan { scanned ->
                    val matching = TvTarget.entries.firstOrNull { TvPairing.code(scanned, it) != null && scanned.contains(':') } ?: target
                    val parsed = TvPairing.code(scanned, matching)
                    if (parsed == null) message = "Не удалось распознать код выбранного приложения."
                    else { target = matching; code = parsed; message = "" }
                }
            }) { Text("Считать QR-код с телевизора") }
            Button(enabled = !sending && !url.isNullOrBlank() && TvPairing.code(code, target) != null, onClick = {
                val subscription = url ?: return@Button
                sending = true
                message = ""
                scope.launch {
                    try {
                        transfer.send(target, code, subscription, appName)
                        message = "Подписка отправлена. Проверьте экран телевизора."
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        message = (error as? ApiException)?.message ?: "Не удалось передать подписку. Получите новый код."
                    } finally { sending = false }
                }
            }) { Text(if (sending) "Отправляем…" else "Отправить подписку на ТВ") }
            if (message.isNotBlank()) Text(message)
            if (!url.isNullOrBlank()) TextButton(onClick = { showQr = true }) { Text("Показать QR-код подписки") }
            if (onScan != null) ImportSubscriptionQr(onScan, onImport)
        }
    }
    if (showQr && url != null) SubscriptionQrDialog(url) { showQr = false }
}

@Composable
fun ReceiveTvSubscription(onReceived: (String) -> Unit, onBack: () -> Unit) {
    val client = remember { TvTransferClient() }
    var attempt by remember { mutableIntStateOf(0) }
    var receiver by remember { mutableStateOf<TvTransferClient.Receiver?>(null) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(attempt) {
        receiver = null
        message = "Получаем код…"
        try {
            val pairing = client.createReceiver()
            receiver = pairing
            message = "Код действует 5 минут."
            val url = client.receive(pairing)
            receiver = null
            message = "Подписка получена. Загружаем серверы…"
            onReceived(url)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            receiver = null
            message = (error as? ApiException)?.message ?: "Не удалось получить подписку. Запросите новый код."
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Добавить подписку на Android TV", style = MaterialTheme.typography.headlineMedium)
        Text("На телефоне откройте «Ещё → Android TV» и выберите «КВН от дяди Миши».")
        receiver?.let { pairing ->
            SubscriptionQr(pairing.qr)
            Text(pairing.code, style = MaterialTheme.typography.headlineLarge)
        }
        Text(message)
        Button(onClick = { attempt++ }) { Text("Получить новый код") }
        TextButton(onClick = onBack) { Text("← Назад") }
    }
}
