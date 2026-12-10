package app.vpn.client.ui

import app.vpn.client.data.RwBackend
import app.vpn.client.data.SocialProvider
import androidx.compose.runtime.produceState
import kotlinx.coroutines.CancellationException

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vpn.core.RemoteConfig
import app.vpn.core.SubscriptionKey

private enum class LoginTab(val title: String, val icon: ImageVector) {
    EMAIL("Почта", TabIcons.Mail),
    TELEGRAM("Telegram", TabIcons.Send),
    KEY("Ключ", TabIcons.Key),
}

@Composable
fun LoginScreen(
    config: RemoteConfig,
    state: UiState,
    onEmail: (String, String) -> Unit,
    onRegister: (String, String) -> Unit,
    onRequestPasswordReset: (String) -> Unit,
    onResetPassword: (String, String) -> Unit,
    onClosePasswordReset: () -> Unit,
    onTelegram: () -> Unit,
    onCancelTelegram: () -> Unit,
    onKey: (String) -> Unit,
    onVerifyRegistration: (String) -> Unit,
    onScanQr: ScanQr? = null,
    onReceiveTv: (() -> Unit)? = null,
    onBackToVpn: (() -> Unit)? = null,
    socialApi: RwBackend? = null,
    onSocial: (SocialProvider) -> Unit = {},
    onOpenSocialBrowser: (String) -> Unit = {},
    onCancelSocial: () -> Unit = {},
) {
    BackHandler(enabled = onBackToVpn != null && !state.busy) { onBackToVpn?.invoke() }
    val tabs = buildList {
        if (config.emailLogin) add(LoginTab.EMAIL)
        if (config.telegramLogin) add(LoginTab.TELEGRAM)
        if (config.keyLogin && onBackToVpn == null) add(LoginTab.KEY)
    }
    var selectedName by rememberSaveable { mutableStateOf(tabs.firstOrNull()?.name.orEmpty()) }
    var registering by rememberSaveable { mutableStateOf(false) }
    var recoveryEmail by rememberSaveable { mutableStateOf<String?>(null) }
    val recovering = recoveryEmail != null && !state.authCodeRequired
    val closeRecovery = {
        recoveryEmail = null
        onClosePasswordReset()
    }
    BackHandler(enabled = recovering) { if (!state.busy) closeRecovery() }
    val selected = tabs.firstOrNull { it.name == selectedName } ?: tabs.firstOrNull()
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val socialProviders by produceState(emptyList<SocialProvider>(), socialApi, config.cabinetBaseUrl) {
        value = try {
            socialApi?.socialProviders().orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    state.socialWaiting?.let { provider ->
        AlertDialog(
            onDismissRequest = onCancelSocial,
            title = { Text("Вход через $provider") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.socialCode?.let { code ->
                        Text(code, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(if (state.socialCode == null) "Готовим вход…" else
                        "Введите этот код в браузере, выберите аккаунт и вернитесь в приложение.")
                }
            },
            confirmButton = {
                state.socialBrowserUrl?.let { url ->
                    TextButton(onClick = { onOpenSocialBrowser(url) }) { Text("Открыть браузер") }
                }
            },
            dismissButton = { TextButton(onClick = onCancelSocial) { Text("Отмена") } },
        )
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Box(Modifier.size(112.dp).cyberAnchor(), contentAlignment = Alignment.Center) {
            Image(appLogoPainter(), contentDescription = null, modifier = Modifier.size(92.dp))
        }
        Text(config.appName, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = colors.onBackground)
        Text(config.text("loginTitle"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))

        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().clip(shape).background(colors.surfaceVariant).border(1.dp, colors.outline.copy(alpha = 0.5f), shape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!recovering && tabs.size > 1 && selected != null) LoginTabs(tabs, selected) {
                selectedName = it.name
                registering = false
            }
            if (recovering) {
                PasswordResetForm(
                    recoveryEmail.orEmpty(), state, onRequestPasswordReset, onResetPassword,
                    onClosePasswordReset, closeRecovery,
                )
            } else AnimatedContent(selected, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "login-tab") { tab ->
                when (tab) {
                    LoginTab.EMAIL -> EmailForm(config, state, registering && config.registrationEnabled, onEmail, onRegister, onVerifyRegistration) { email ->
                        onClosePasswordReset()
                        recoveryEmail = email
                    }
                    LoginTab.TELEGRAM -> TelegramForm(state, onTelegram, onCancelTelegram)
                    LoginTab.KEY -> KeyForm(state, onKey)
                    null -> Text("Вход отключён в настройках приложения.", color = colors.onSurface)
                }
            }
            if (state.authCodeRequired) {
                var code by remember { mutableStateOf("") }
                Text("Введите код двухфакторной защиты из приложения-аутентификатора.")
                LoginField(code, { code = it.filter(Char::isDigit).take(6) }, "Код 2FA", TabIcons.Lock, KeyboardType.Number)
                GradientButton("Подтвердить вход", { onVerifyRegistration(code) }, enabled = !state.busy && code.length == 6)
            }
            if (!recovering && !state.authCodeRequired) {
                socialProviders.forEach { provider ->
                    GradientButton("Войти через ${provider.title}", { onSocial(provider) },
                        enabled = !state.busy && !state.telegramWaiting && state.socialWaiting == null)
                }
            }
            if (!recovering && onBackToVpn == null && config.registrationEnabled && config.emailLogin) {
                BrandTextButton(onClick = {
                    selectedName = LoginTab.EMAIL.name
                    registering = !registering
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (registering) "Уже есть аккаунт? Войти" else "Создать аккаунт")
                }
            }
            if (!recovering) onBackToVpn?.let { back ->
                TextButton(onClick = back, enabled = !state.busy) { Text("Вернуться к VPN") }
            }
            if (!recovering && onBackToVpn == null && config.keyLogin && onScanQr != null) ImportSubscriptionQr(onScanQr, onKey)
            if (!recovering && onBackToVpn == null && config.keyLogin && onReceiveTv != null) {
                BrandTextButton(onClick = onReceiveTv) { Text("Получить подписку с телефона") }
            }
        }
    }
}

@Composable
fun ConnectedAccountPrompt(onConfirm: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text("Подтвердите вход в аккаунт") },
        text = { Text("VPN уже подключён. Войдите по почте и паролю или через Telegram, чтобы открыть данные и управление подпиской.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Подтвердить вход") } },
        dismissButton = { TextButton(onClick = onLater) { Text("Позже") } },
    )
}

/** Вкладки входа: светящаяся подложка плавно переезжает к выбранной. */
@Composable
private fun LoginTabs(tabs: List<LoginTab>, selected: LoginTab, onSelect: (LoginTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().height(52.dp).clip(shape).background(colors.onSurface.copy(alpha = 0.07f))) {
        val width = maxWidth / tabs.size
        val x by animateDpAsState(width * tabs.indexOf(selected))
        Box(
            Modifier.offset(x = x).width(width).fillMaxHeight().padding(4.dp).clip(RoundedCornerShape(11.dp))
                .background(colors.primary.copy(alpha = 0.22f)).border(1.dp, colors.primary, RoundedCornerShape(11.dp)),
        )
        Row(Modifier.fillMaxSize()) {
            for (tab in tabs) {
                val active = tab == selected
                val tint = if (active) colors.onSurface else colors.onSurfaceVariant
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(shape).clickable(role = Role.Tab, onClickLabel = tab.title) { onSelect(tab) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tab.title, fontSize = 13.sp, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold, color = tint, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun LoginField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    icon: ImageVector,
    keyboard: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        trailingIcon = if (secret) {
            {
                ActionHint(if (visible) "Скрыть пароль" else "Показать пароль") {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(if (visible) TabIcons.EyeOff else TabIcons.Eye, contentDescription = if (visible) "Скрыть пароль" else "Показать пароль", modifier = Modifier.size(20.dp))
                    }
                }
            }
        } else null,
        visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.primary,
            unfocusedBorderColor = colors.outline.copy(alpha = 0.5f),
            focusedLeadingIconColor = colors.primary,
            unfocusedLeadingIconColor = colors.onSurfaceVariant,
            focusedContainerColor = Color.Black.copy(alpha = 0.18f),
            unfocusedContainerColor = Color.Black.copy(alpha = 0.18f),
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun EmailForm(
    config: RemoteConfig, state: UiState, registering: Boolean, onEmail: (String, String) -> Unit,
    onRegister: (String, String) -> Unit, onVerifyRegistration: (String) -> Unit,
    onForgotPassword: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var confirmationLink by remember { mutableStateOf("") }
    val rw = config.botType == "rw" || (config.botType == "stealthnet" && runCatching { java.net.URI(config.cabinetBaseUrl).host }.getOrNull() == "unclemisha.ru")
    val emailOnly = registering && config.botType == "stealthnet" && !rw
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LoginField(email, { email = it }, "Email", TabIcons.Mail, KeyboardType.Email)
        if (!emailOnly) LoginField(password, { password = it }, "Пароль", TabIcons.Lock, KeyboardType.Password, secret = true)
        if (registering) {
            if (!emailOnly) {
                LoginField(repeat, { repeat = it }, "Повторите пароль", TabIcons.Lock, KeyboardType.Password, secret = true)
                if (password.isNotEmpty() && password.length < 8) Text("Пароль должен быть не короче 8 символов", fontSize = 13.sp, color = colors.error)
                if (repeat.isNotEmpty() && repeat != password) Text("Пароли не совпадают", fontSize = 13.sp, color = colors.error)
            }
            GradientButton(
                if (emailOnly) "Отправить письмо" else "Зарегистрироваться",
                { onRegister(email.trim(), if (emailOnly) "" else password) },
                enabled = !state.busy && "@" in email && (emailOnly || (password.length >= 8 && repeat == password)),
            )
            if (rw && state.verificationSent) {
                LoginField(confirmationLink, { confirmationLink = it.filter(Char::isDigit).take(6) }, "Код из письма", TabIcons.Mail, KeyboardType.Number)
                BrandTextButton(onClick = { onVerifyRegistration(confirmationLink) }, enabled = !state.busy && confirmationLink.length == 6) { Text("Подтвердить email") }
            }
            if (emailOnly) {
                Text("Скопируйте ссылку подтверждения из письма и вставьте сюда. После подтверждения задайте пароль в профиле.", fontSize = 13.sp, color = colors.onSurfaceVariant)
                LoginField(confirmationLink, { confirmationLink = it.take(2048) }, "Ссылка из письма", TabIcons.Mail, KeyboardType.Uri)
                BrandTextButton(onClick = { onVerifyRegistration(confirmationLink) }, enabled = !state.busy && confirmationLink.isNotBlank()) {
                    Text("Подтвердить email")
                }
            }
        } else {
            GradientButton(
                if (state.busy) "Входим…" else "Войти",
                { onEmail(email.trim(), password) },
                enabled = !state.busy && email.isNotBlank() && password.isNotEmpty(),
            )
            if (rw && !state.authCodeRequired) {
                BrandTextButton(onClick = { onForgotPassword(email.trim()) }, enabled = !state.busy) {
                    Text("Забыли пароль?")
                }
            }
        }
        if (registering && state.verificationSent && !rw) {
            Text(if (emailOnly) "Письмо отправлено. Вставьте ссылку из него выше." else "Мы отправили письмо. Подтвердите email по ссылке из него, затем войдите.", fontSize = 13.sp, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun PasswordResetForm(
    initialEmail: String,
    state: UiState,
    onRequestCode: (String) -> Unit,
    onResetPassword: (String, String) -> Unit,
    onChangeEmail: () -> Unit,
    onBack: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf(initialEmail) }
    val sentEmail = state.passwordResetEmail
    var code by remember(sentEmail) { mutableStateOf("") }
    var password by remember(sentEmail) { mutableStateOf("") }
    val busy = state.busy
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Восстановление пароля", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (sentEmail == null) {
            Text("Пришлём на почту код для смены пароля.")
            LoginField(email, { email = it }, "Электронная почта", TabIcons.Mail, KeyboardType.Email)
            GradientButton(
                if (busy) "Отправляем…" else "Прислать код",
                { onRequestCode(email.trim()) },
                enabled = !busy && '@' in email.trim(),
            )
        } else {
            Text("Если адрес $sentEmail зарегистрирован, на него придёт код. Код действует 15 минут.")
            LoginField(code, { code = it.filter { digit -> digit in '0'..'9' }.take(6) }, "Код из письма", TabIcons.Lock, KeyboardType.Number)
            LoginField(password, { password = it }, "Новый пароль", TabIcons.Lock, KeyboardType.Password, secret = true)
            Text("От 10 до 256 символов.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            GradientButton(
                if (busy) "Меняем…" else "Сменить пароль и войти",
                { onResetPassword(code, password) },
                enabled = !busy && code.length == 6 && password.codePointCount(0, password.length) in 10..256,
            )
            BrandTextButton(onClick = onChangeEmail, enabled = !busy) { Text("Запросить новый код") }
        }
        BrandTextButton(onClick = onBack, enabled = !busy) { Text("Вернуться ко входу") }
    }
}

@Composable
private fun TelegramForm(state: UiState, onTelegram: () -> Unit, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (state.telegramWaiting) {
            CircularProgressIndicator()
            Text("Подтвердите вход в Telegram и вернитесь сюда", textAlign = TextAlign.Center, color = colors.onSurface)
            BrandTextButton(onClick = onCancel) { Text("Отменить") }
        } else {
            Text("Откроется бот в Telegram. Подтвердите вход там, и приложение войдёт само.", fontSize = 14.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            GradientButton("Войти через Telegram", onTelegram)
        }
    }
}

@Composable
private fun KeyForm(state: UiState, onKey: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var key by remember { mutableStateOf("") }
    val invalid = key.isNotBlank() && SubscriptionKey.normalize(key) == null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Вставьте ссылку на подписку.", fontSize = 14.sp, color = colors.onSurfaceVariant)
        LoginField(key, { key = it }, "Ключ подписки", TabIcons.Key, KeyboardType.Uri)
        if (invalid) Text("Нужна ссылка вида https://…/sub/…", fontSize = 13.sp, color = colors.error)
        BrandTextButton(onClick = { clipboard.getText()?.text?.let { key = it.trim() } }, modifier = Modifier.fillMaxWidth()) {
            Text("Вставить из буфера обмена")
        }
        GradientButton(if (state.busy) "Входим…" else "Войти по ключу", { onKey(key) }, enabled = !state.busy && key.isNotBlank() && !invalid)
        Text("Храните ключ в секрете: по нему можно подключиться к вашему VPN.", fontSize = 12.sp, textAlign = TextAlign.Center, color = colors.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
    }
}
