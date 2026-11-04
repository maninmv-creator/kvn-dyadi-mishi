package app.vpn.client.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.vpn.core.Json

private val WEB_BACKGROUND = Color(0xFF0B0D14)

object WebCabinet {
    /** Без этой возможности вход нельзя безопасно передать странице, тогда остаётся обычный кабинет. */
    val supported: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** После выхода на устройстве не должно остаться данных аккаунта. */
    fun clearData() {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies(null)
    }
}

/** Настоящий кабинет панели: дизайн, оплаты и рулетка работают ровно так же, как в мини-аппе. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebCabinetScreen(
    apiBaseUrl: String,
    token: String,
    path: String,
    onHome: () -> Unit,
    onLoggedOut: () -> Unit,
    onOpenExternal: (String) -> Unit,
) {
    val context = LocalContext.current
    val home by rememberUpdatedState(onHome)
    val loggedOut by rememberUpdatedState(onLoggedOut)
    val external by rememberUpdatedState(onOpenExternal)
    var progress by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var pendingFiles by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        pendingFiles?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(if (result.resultCode == Activity.RESULT_OK) Activity.RESULT_OK else Activity.RESULT_CANCELED, result.data))
        pendingFiles = null
    }
    val api = remember(apiBaseUrl) { Uri.parse(apiBaseUrl) }
    val origin = remember(api) { "${api.scheme}://${api.encodedAuthority}" }

    val webView = remember(origin, token) {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.rgb(0x0B, 0x0D, 0x14))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.textZoom = 100
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            val bridge = context.assets.open("cabinet_bridge.js").bufferedReader().use { it.readText() }
            // Токен получает только страница панели: для остальных адресов скрипт не запускается.
            WebViewCompat.addDocumentStartJavaScript(this, "window.__APP_SESSION__=${Json.write(token)};\n$bridge", setOf(origin))
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url
                    if (url.scheme == "https" && "${url.scheme}://${url.encodedAuthority}" == origin) return false
                    external(url.toString())
                    return true
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    failed = false
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) failed = true
                }

                // Переходы внутри кабинета не перезагружают страницу, поэтому отслеживаем их здесь.
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    when (Uri.parse(url.orEmpty()).path?.trimEnd('/')) {
                        "/cabinet/login" -> loggedOut()
                        // Приложение само является VPN-клиентом, ставить другой не нужно.
                        "/cabinet/subscribe" -> home()
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    progress = newProgress
                }

                override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                    pendingFiles?.onReceiveValue(null)
                    pendingFiles = callback
                    return try {
                        filePicker.launch(params.createIntent())
                        true
                    } catch (_: android.content.ActivityNotFoundException) {
                        pendingFiles = null
                        false
                    }
                }
            }
            loadUrl(origin + path)
        }
    }
    DisposableEffect(webView) {
        onDispose {
            pendingFiles?.onReceiveValue(null)
            pendingFiles = null
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }
    }
    BackHandler { if (webView.canGoBack()) webView.goBack() else home() }

    Column(Modifier.fillMaxSize().background(WEB_BACKGROUND).imePadding()) {
        TextButton(onClick = home, modifier = Modifier.padding(horizontal = 4.dp)) { Text("‹ К подключению VPN", color = Color.White) }
        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(webView) { AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize()) }
            if (failed) WebCabinetError("Не удалось открыть кабинет. Проверьте интернет.") { webView.reload() }
        }
    }
}

@Composable
fun WebCabinetError(text: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(WEB_BACKGROUND).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = Color.White)
        Button(onClick = onRetry) { Text("Повторить") }
    }
}
