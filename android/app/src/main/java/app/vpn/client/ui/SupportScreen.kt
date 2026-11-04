package app.vpn.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.SupportMessage
import app.vpn.core.SupportTicket
import app.vpn.core.SupportTicketDetail
import kotlinx.coroutines.delay

private const val REFRESH_MS = 20_000L

@Composable
fun SupportScreen(
    state: UiState,
    supportUrl: String,
    onLoad: () -> Unit,
    onOpen: (String) -> Unit,
    onRefreshOpen: (String) -> Unit,
    onClose: () -> Unit,
    onCreate: (String, String, () -> Unit) -> Unit,
    onSend: (String, String, () -> Unit) -> Unit,
    onOpenLink: (String) -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val open = state.openTicket

    LaunchedEffect(Unit) { onLoad() }

    when {
        open != null -> {
            BackHandler(onBack = onClose)
            TicketChat(open, state.busy, onClose, onRefreshOpen, onSend)
        }
        creating -> {
            BackHandler { creating = false }
            NewTicket(state.busy, onCancel = { creating = false }) { title, message ->
                onCreate(title, message) { creating = false }
            }
        }
        else -> TicketList(state, supportUrl, onNew = { creating = true }, onOpen, onLoad, onOpenLink)
    }
}

@Composable
private fun TicketList(
    state: UiState,
    supportUrl: String,
    onNew: () -> Unit,
    onOpen: (String) -> Unit,
    onLoad: () -> Unit,
    onOpenLink: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Поддержка", fontWeight = FontWeight.Bold, fontSize = 28.sp, color = MaterialTheme.colorScheme.onBackground)
        Button(onClick = onNew, modifier = Modifier.fillMaxWidth()) { Text("Написать в поддержку") }
        if (supportUrl.isNotEmpty()) {
            BrandTextButton(onClick = { onOpenLink(supportUrl) }, modifier = Modifier.fillMaxWidth()) { Text("Открыть чат поддержки") }
        }
        when {
            state.supportError != null -> {
                Text(state.supportError, color = MaterialTheme.colorScheme.error)
                BrandTextButton(onClick = onLoad) { Text("Повторить") }
            }
            state.supportLoading && state.tickets.isEmpty() -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.tickets.isEmpty() -> Text("Обращений пока нет", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                for (ticket in state.tickets) TicketRow(ticket) { onOpen(ticket.id) }
            }
        }
    }
}

@Composable
private fun TicketRow(ticket: SupportTicket, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(ticket.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(statusLabel(ticket.status), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun statusLabel(status: String) = when (status.lowercase()) {
    "open" -> "Открыто"
    "answered" -> "Есть ответ"
    "pending" -> "Ждёт ответа"
    "closed" -> "Закрыто"
    else -> status
}

@Composable
private fun NewTicket(busy: Boolean, onCancel: () -> Unit, onSubmit: (String, String) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Новое обращение", fontWeight = FontWeight.Bold, fontSize = 20.sp)
        OutlinedTextField(value = title, onValueChange = { title = it.take(200) }, label = { Text("Тема") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = message, onValueChange = { message = it.take(4000) }, label = { Text("Сообщение") }, minLines = 5, modifier = Modifier.fillMaxWidth())
        Button(
            onClick = { onSubmit(title, message) },
            enabled = !busy && title.trim().length >= 3 && message.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) "Отправляем…" else "Отправить") }
        BrandTextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Отмена") }
    }
}

@Composable
private fun TicketChat(
    detail: SupportTicketDetail,
    busy: Boolean,
    onBack: () -> Unit,
    onRefresh: (String) -> Unit,
    onSend: (String, String, () -> Unit) -> Unit,
) {
    val id = detail.ticket.id
    var draft by rememberSaveable(id) { mutableStateOf("") }
    val list = rememberLazyListState()

    LaunchedEffect(id) {
        while (true) {
            delay(REFRESH_MS)
            onRefresh(id)
        }
    }
    LaunchedEffect(detail.messages.size) {
        if (detail.messages.isNotEmpty()) list.scrollToItem(detail.messages.lastIndex)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BrandTextButton(onClick = onBack) { Text("← Назад") }
            Column(Modifier.weight(1f)) {
                Text(detail.ticket.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusLabel(detail.ticket.status), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(detail.messages, key = { it.id }) { Bubble(it) }
        }
        if (detail.canReply) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = draft, onValueChange = { draft = it.take(4000) }, placeholder = { Text("Сообщение") }, maxLines = 4, modifier = Modifier.weight(1f))
                Button(onClick = { onSend(id, draft) { draft = "" } }, enabled = !busy && draft.isNotBlank()) { Text("Отправить") }
            }
        } else {
            Text("Обращение закрыто. Чтобы продолжить, создайте новое.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun Bubble(message: SupportMessage) {
    val mine = !message.fromSupport
    val container = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val content = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(Modifier.widthIn(max = 300.dp).background(container, MaterialTheme.shapes.medium).padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (message.text.isNotBlank()) Text(message.text, color = content)
            if (message.hasAttachment) Text("Вложение можно открыть в кабинете на сайте", fontSize = 12.sp, color = content)
        }
    }
}
