package com.obes.app.ui

import com.obes.app.domain.academic.AccountSlot
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalFocusManager

internal fun nativeLoginBlockReason(
    busy: Boolean, loading: Boolean, captchaReady: Boolean,
    username: String, password: String, answer: String,
): String? = when {
    busy -> "Giriş işlemi sürüyor."
    loading -> "Güvenlik görseli yükleniyor."
    !captchaReady -> "Giriş yapmak için güvenlik görselini getir veya yenile."
    username.isBlank() || password.isEmpty() || answer.isBlank() -> "Kullanıcı adı, parola ve güvenlik kodunu gir."
    else -> null
}

@Composable
fun LoginScreen(state: ObesUiState, viewModel: ObesViewModel, notices: SnackbarHostState) {
    val profile = state.loginProfile
    val slot = state.preferences.activeSlot
    val currentNative by viewModel.nativeLogin.collectAsStateWithLifecycle()
    val native = currentNative.takeIf { it.target == profile?.let { NativeLoginTarget(slot, it.id) } } ?: NativeLoginUi()
    val bitmap = remember(native.image) { native.image?.decodeChallenge() }
    val focus = LocalFocusManager.current

    // The fields live only in the composition, so the system never bundles them as saved state.
    var username by remember(slot, profile?.id) { mutableStateOf("") }
    var password by remember(slot, profile?.id) { mutableStateOf("") }
    var revealPassword by remember(slot, profile?.id) { mutableStateOf(false) }
    var answer by remember(slot, native.image) { mutableStateOf("") }
    var rememberCredentials by remember(slot, profile?.id) { mutableStateOf(false) }

    DisposableEffect(viewModel, slot, profile?.id) {
        val owner = Any()
        if (profile?.nativeLogin != null) viewModel.attachNativeLogin(owner, slot, profile.id)
        onDispose { viewModel.detachNativeLogin(owner) }
    }

    Scaffold(snackbarHost = { SnackbarHost(notices) }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.preferences.activeSlot == AccountSlot.SECONDARY) {
                Text("İkincil Bölüm", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = viewModel::toggleWorkspace, enabled = !state.busy) { Text("Birincil Bölüme Dön") }
            }
            Surface(
                shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("OBES", style = MaterialTheme.typography.displaySmall)
                    Text("Öğrenci Bilgi Sistemi", style = MaterialTheme.typography.titleMedium)
                }
            }
            if (state.profiles.isEmpty()) Text("Üniversite profili yüklenemedi.")
            else ChoiceMenu("Üniversite seç", profile?.name.orEmpty(),
                state.profiles.map { it.id to it.name }, enabled = !state.busy, choose = viewModel::selectProfile)
            if (profile?.nativeLogin != null) {
                OutlinedTextField(
                    username, { username = it }, label = { Text("Öğrenci numarası / Kullanıcı adı") },
                    singleLine = true, enabled = !state.busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                )
                OutlinedTextField(
                    password, { password = it }, label = { Text("Parola") }, singleLine = true,
                    enabled = !state.busy,
                    visualTransformation = if (revealPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                    trailingIcon = {
                        IconButton(
                            onClick = { revealPassword = !revealPassword },
                            modifier = Modifier.named(if (revealPassword) "Parolayı gizle" else "Parolayı göster"),
                        ) { PasswordEye(revealPassword) }
                    },
                )
                bitmap?.let {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Image(it.asImageBitmap(), "OBS güvenlik görseli",
                                Modifier.heightIn(min = 42.dp, max = 100.dp).fillMaxWidth())
                            OutlinedTextField(
                                answer, { answer = it }, label = { Text("Görseldeki güvenlik kodu") },
                                singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            )
                        }
                    }
                }
                if (native.loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().named("Güvenlik görseli yükleniyor"))
                }
                TextButton(onClick = { viewModel.loadNativeChallenge(slot, profile.id) }, enabled = !state.busy && !native.loading) {
                    Text(if (bitmap == null) "Güvenlik görselini getir" else "Güvenlik görselini yenile")
                }
                val imageError = "Güvenlik görseli okunamadı (Kod: INTERACTIVE_CAPTCHA_UNAVAILABLE)."
                    .takeIf { native.image != null && bitmap == null }
                (native.error ?: imageError)?.let {
                    Text(it, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Checkbox(rememberCredentials, { rememberCredentials = it }, enabled = !state.busy,
                        modifier = Modifier.named("Giriş bilgilerimi şifreli sakla"))
                    Column(Modifier.weight(1f).padding(top = 6.dp)) {
                        Text("Oturumu yerinde yenilemek için bilgilerimi cihazda şifreli sakla.")
                        Text("Kayıtlı kopya Android Keystore ile yalnızca bu cihazda tutulur. Yenileme sırasında güvenlik kodunu siz girersiniz.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                val blocked = nativeLoginBlockReason(state.busy, native.loading, bitmap != null, username, password, answer)
                Button(
                    onClick = {
                        focus.clearFocus()
                        viewModel.signInNative(username, password, answer, rememberCredentials, slot, profile.id)
                    },
                    enabled = blocked == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text("Giriş Yap") }
                if (!state.busy && !native.loading && native.error == null && imageError == null) {
                    blocked?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().named("İşlem sürüyor"))
            OutlinedButton(
                onClick = {
                    username = ""
                    password = ""
                    viewModel.openBrowser(slot)
                },
                enabled = profile != null && !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text("Tarayıcı / e-Devlet ile Giriş (WebView)") }
            OutlinedButton(onClick = { viewModel.enterDemo() }, enabled = profile != null && !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Demo Modu ile İncele") }
            if (state.preferences.activeSlot == AccountSlot.PRIMARY &&
                state.preferences.active == null) {
                TextButton(onClick = viewModel::toggleWorkspace, enabled = !state.busy) { Text("İkincil Bölüm") }
            }
            if (state.preferences.active != null) {
                TextButton(onClick = viewModel::returnToCache, enabled = !state.busy) { Text("Kayıtlı verilere dön") }
            }
        }
    }
}

@Composable
private fun PasswordEye(revealed: Boolean) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(24.dp)) {
        val stroke = 1.7.dp.toPx()
        val center = size.height / 2
        val eye = Path().apply {
            moveTo(stroke, center)
            quadraticTo(size.width / 2, -size.height * 0.12f, size.width - stroke, center)
            quadraticTo(size.width / 2, size.height * 1.12f, stroke, center)
            close()
        }
        drawPath(eye, color, style = Stroke(stroke))
        drawCircle(color, radius = size.width * 0.11f, style = Stroke(stroke))
        if (revealed) drawLine(color, Offset(stroke * 2, stroke * 2),
            Offset(size.width - stroke * 2, size.height - stroke * 2), stroke)
    }
}

internal fun ByteArray.decodeChallenge(): Bitmap? {
    val shape = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(this, 0, size, shape)
    if (shape.outWidth !in 1..2048 || shape.outHeight !in 1..1024) return null
    return BitmapFactory.decodeByteArray(this, 0, size)
}
