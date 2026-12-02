package com.obes.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.obes.app.domain.profile.UniversityProfile
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

@Composable
fun LoginScreen(state: ObesUiState, viewModel: ObesViewModel, notices: SnackbarHostState) {
    Scaffold(snackbarHost = { SnackbarHost(notices) }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("OBES", style = MaterialTheme.typography.displaySmall)
                    Text("Öğrenci Bilgi Sistemi", style = MaterialTheme.typography.titleMedium)
                    Text("Notlarınıza, ders programınıza ve devamsızlık durumunuza tek yerden ulaşın.",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Üniversite", style = MaterialTheme.typography.titleMedium)
                if (state.profiles.isEmpty()) Text("Üniversite profili yüklenemedi.")
                else ChoiceMenu("Üniversite seç", state.profile?.name.orEmpty(),
                    state.profiles.map { it.id to it.name }, viewModel::selectProfile)
                Button(onClick = viewModel::openBrowser, enabled = state.profile != null && !state.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("OBS’ye giriş yap") }
                OutlinedButton(onClick = { viewModel.enterDemo() }, enabled = state.profile != null && !state.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text("Demo Modu ile İncele")
                }
                Text("Demo için internet veya OBS hesabı gerekmez.", style = MaterialTheme.typography.bodySmall)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

internal fun UniversityProfile.isLoginDestination(value: String): Boolean {
    val target = value.toHttpUrlOrNull() ?: return false
    val origin = baseUrl.toHttpUrlOrNull() ?: return false
    val destinations = listOfNotNull(loginSuccessPath?.let(::resolvePath)) + pages.keys.mapNotNull(::pageUrl)
    return target.scheme == origin.scheme && target.host == origin.host && target.port == origin.port &&
        target.username.isEmpty() && target.password.isEmpty() &&
        destinations.any { it.toHttpUrlOrNull()?.encodedPath.equals(target.encodedPath, ignoreCase = true) }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObsBrowserScreen(
    profile: UniversityProfile,
    busy: Boolean,
    notices: SnackbarHostState,
    close: () -> Unit,
    authenticated: (String, String, (Boolean) -> Unit) -> Unit,
) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var retry by remember { mutableStateOf<(() -> Unit)?>(null) }
    val handler by rememberUpdatedState(authenticated)
    fun back() {
        val view = browser
        if (!busy) {
            if (view?.canGoBack() == true) view.goBack() else close()
        }
    }
    BackHandler { back() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("OBS girişi", maxLines = 1) },
                navigationIcon = { TextButton(onClick = { back() }, enabled = !busy) { Text("Geri") } },
                actions = {
                    retry?.let { action -> TextButton(onClick = action, enabled = !busy) { Text("Yeniden dene") } }
                    TextButton(onClick = close, enabled = !busy) { Text("Kapat") }
                },
            )
        },
        snackbarHost = { SnackbarHost(notices) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (progress < 100) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    var attached = true
                    WebView(context).apply {
                        browser = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = true
                        }
                        webViewClient = object : WebViewClient() {
                            private var transferred = false
                            private var failed = false

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                !request.url.scheme.equals("https", ignoreCase = true)

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                failed = false
                                retry = null
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) failed = true
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (request.isForMainFrame) failed = true
                            }

                            override fun onPageFinished(view: WebView, url: String) = verify(view, url)

                            private fun verify(view: WebView, url: String) {
                                if (failed || transferred || !profile.isLoginDestination(url)) return
                                val checks = listOfNotNull(
                                    "document.readyState === 'complete'",
                                    profile.login.selectors["expirySignature"]?.let { "!document.querySelector(${JSONObject.quote(it)})" },
                                    profile.login.selectors["successSignature"]?.let { "!!document.querySelector(${JSONObject.quote(it)})" },
                                )
                                val script = checks.joinToString(" && ").ifEmpty { "true" }
                                view.evaluateJavascript(script) { verified ->
                                    if (!transferred && verified == "true" && view.url == url) {
                                        transferred = true
                                        val agent = view.settings.userAgentString
                                        handler(url, agent) { success ->
                                            if (!success) {
                                                transferred = false
                                                retry = { view.url?.let { verify(view, it) } }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(view: android.view.View) = Unit
                            override fun onViewDetachedFromWindow(view: android.view.View) { attached = false }
                        })
                        CookieManager.getInstance().removeAllCookies {
                            if (attached) {
                                WebStorage.getInstance().deleteAllData()
                                loadUrl(profile.loginUrl)
                            }
                        }
                    }
                },
                onRelease = { view ->
                    browser = null
                    retry = null
                    view.stopLoading()
                    view.clearHistory()
                    view.clearFormData()
                    view.clearCache(true)
                    view.destroy()
                    CookieManager.getInstance().removeAllCookies(null)
                    WebStorage.getInstance().deleteAllData()
                },
            )
        }
    }
}
