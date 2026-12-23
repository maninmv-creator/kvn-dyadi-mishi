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
fun ImportSubscriptionQr(onScan: ScanQr, onImport: (String) -> Unit, replacesSubscription: Boolean = false) {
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
            text = { Text(subscriptionImportMessage(url, replacesSubscription)) },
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
    var showQr by remember(url) { mutableStateOf(false) }
    var receiving by remember { mutableStateOf(false) }
    val subscriptionUrl = url?.let(TvPairing::subscriptionUrl)
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    androidx.activity.compose.BackHandler { if (receiving) receiving = false else onBack() }
    if (receiving) {
        ReceiveTvSubscription(onReceived = { receiving = false; onImport(it) }, onBack = { receiving = false },
            replacesSubscription = true)
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = onBack) { Text("← Назад") }
            Text("Передача подписки", style = MaterialTheme.typography.headlineMedium)
            if (subscriptionUrl != null) {
                TextButton(onClick = { showQr = true }) { Text("Показать QR-код подписки") }
                TextButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(subscriptionUrl))
                    message = "Ссылка подписки скопирована."
                }) { Text("Скопировать ссылку подписки") }
            }
            Button(onClick = { receiving = true }, enabled = !sending) { Text("Получить по коду") }
            if (onScan != null) ImportSubscriptionQr(onScan, onImport, replacesSubscription = true)
            Text("Отправить на другое устройство", style = MaterialTheme.typography.titleMedium)
            Text("В КВН на другом устройстве выберите «Получить по коду». Для Happ или INCY откройте экран добавления подписки на телевизоре.")
            for (item in TvTarget.entries) {
                TextButton(enabled = !sending, onClick = { target = item; code = ""; message = "" }) {
                    Text(if (target == item) "✓ ${item.label}" else item.label)
                }
            }
            OutlinedTextField(value = code, onValueChange = { code = it.take(64) }, singleLine = true,
                enabled = !sending, label = { Text("Код с другого устройства") }, modifier = Modifier.fillMaxWidth())
            if (onScan != null) TextButton(enabled = !sending, onClick = {
                onScan { scanned ->
                    val matching = TvTarget.entries.firstOrNull { TvPairing.code(scanned, it) != null && scanned.contains(':') } ?: target
                    val parsed = TvPairing.code(scanned, matching)
                    if (parsed == null) message = "Не удалось распознать код выбранного приложения."
                    else { target = matching; code = parsed; message = "" }
                }
            }) { Text("Считать QR-код получателя") }
            Button(enabled = !sending && subscriptionUrl != null && TvPairing.code(code, target) != null, onClick = {
                val subscription = subscriptionUrl ?: return@Button
                sending = true
                message = ""
                scope.launch {
                    try {
                        transfer.send(target, code, subscription, appName)
                        message = "Подписка отправлена. Подтвердите её на другом устройстве."
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        message = (error as? ApiException)?.message ?: "Не удалось передать подписку. Получите новый код."
                    } finally { sending = false }
                }
            }) { Text(if (sending) "Отправляем…" else "Отправить подписку") }
            if (message.isNotBlank()) Text(message)
        }
    }
    if (showQr && subscriptionUrl != null) SubscriptionQrDialog(subscriptionUrl) { showQr = false }
}

@Composable
fun ReceiveTvSubscription(onReceived: (String) -> Unit, onBack: () -> Unit, replacesSubscription: Boolean = false) {
    val client = remember { TvTransferClient() }
    var attempt by remember { mutableIntStateOf(0) }
    var receiver by remember { mutableStateOf<TvTransferClient.Receiver?>(null) }
    var message by remember { mutableStateOf("") }
    var pendingUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        pendingUrl = null
        receiver = null
        message = "Получаем код…"
        try {
            val pairing = client.createReceiver()
            receiver = pairing
            message = "Код действует 5 минут."
            val url = client.receive(pairing)
            receiver = null
            message = "Подписка получена. Подтвердите добавление."
            pendingUrl = url
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            receiver = null
            message = (error as? ApiException)?.message ?: "Не удалось получить подписку. Запросите новый код."
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Получить подписку", style = MaterialTheme.typography.headlineMedium)
        Text("На другом устройстве откройте «Ещё → Передача подписки» и введите этот код или считайте QR-код получателя.")
        receiver?.let { pairing ->
            SubscriptionQr(pairing.qr)
            Text(pairing.code, style = MaterialTheme.typography.headlineLarge)
        }
        Text(message)
        Button(onClick = { attempt++ }) { Text("Получить новый код") }
        TextButton(onClick = onBack) { Text("← Назад") }
    }
    pendingUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { pendingUrl = null; onBack() },
            title = { Text("Добавить полученную подписку?") },
            text = { Text(subscriptionImportMessage(url, replacesSubscription)) },
            confirmButton = { TextButton(onClick = { pendingUrl = null; onReceived(url) }) { Text("Добавить") } },
            dismissButton = { TextButton(onClick = { pendingUrl = null; onBack() }) { Text("Отмена") } },
        )
    }
}

private fun subscriptionImportMessage(url: String, replacesSubscription: Boolean): String {
    val host = java.net.URI(url).host
    return if (replacesSubscription) "Будет использована подписка с сайта $host. Текущий сеанс аккаунта будет завершён."
    else "Будет использована подписка с сайта $host."
}
