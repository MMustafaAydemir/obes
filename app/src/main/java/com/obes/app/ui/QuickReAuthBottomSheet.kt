package com.obes.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickReAuthBottomSheet(
    state: QuickReAuthUi,
    chooseMethod: (Boolean) -> Unit,
    reload: () -> Unit,
    verify: (String) -> Unit,
    dismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val bitmap = remember(state.image) { state.image?.decodeChallenge()?.asImageBitmap() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    // Keep only this transient input buffer. The code is cleared before it is submitted.
    var code by remember(state.image) { mutableStateOf("") }
    val ready = state.phase == QuickReAuthPhase.READY
    val submit = {
        if (ready && bitmap != null && code.isNotBlank()) {
            val answer = code
            code = ""
            keyboard?.hide()
            verify(answer)
        }
    }

    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Oturumu Yenile", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = dismiss) { Icon(Icons.Filled.Close, "Oturum yenilemeyi kapat") }
            }
            if (state.phase == QuickReAuthPhase.CHOOSE_METHOD) {
                Text("e-Devlet üzerinden üniversitenin Öğrenci Bilgi Sistemi’ne giriş yapabilirsiniz. e-Devlet kendi kimlik doğrulamasını isteyebilir.")
                Text("Başarılı e-Devlet girişi bu bölümdeki hesabı değiştirir ve kayıtlı OBS parolasını siler. Bölümünüzü yeniden seçmeniz gerekebilir.",
                    style = MaterialTheme.typography.bodySmall)
                Button(onClick = { chooseMethod(true) }, modifier = Modifier.fillMaxWidth()) {
                    Text("e-Devlet ile yeni giriş")
                }
                OutlinedButton(onClick = { chooseMethod(false) }, modifier = Modifier.fillMaxWidth()) {
                    Text("OBS ile devam et")
                }
                return@Column
            }
            if (state.phase == QuickReAuthPhase.LOADING) {
                LinearProgressIndicator(Modifier.fillMaxWidth().named("Güvenlik görseli yükleniyor"))
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    bitmap?.let {
                        Image(it, "OBS güvenlik görseli", Modifier.weight(1f).heightIn(min = 42.dp, max = 86.dp))
                    } ?: Spacer(Modifier.weight(1f))
                    IconButton(onClick = reload, enabled = ready) {
                        Icon(Icons.Filled.Refresh, "Güvenlik görselini yenile")
                    }
                }
                if (bitmap != null) {
                    OutlinedTextField(
                        value = code, onValueChange = { code = it }, enabled = ready,
                        singleLine = true, label = { Text("Güvenlik kodu") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                    if (ready) LaunchedEffect(bitmap) {
                        focus.requestFocus()
                        keyboard?.show()
                    }
                }
            }
            val error = state.error ?: "Güvenlik görseli okunamadı. Görseli yenileyin."
                .takeIf { state.image != null && bitmap == null }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Button(
                onClick = submit, enabled = ready && bitmap != null && code.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                if (state.phase == QuickReAuthPhase.VERIFYING) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Doğrulanıyor…")
                } else {
                    Text("Doğrula ve Yenile")
                }
            }
        }
    }
}
