package com.obes.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.obes.app.BuildConfig
import com.obes.app.data.update.AppUpdateError

@Composable
internal fun AppUpdateSettings(model: AppUpdateViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var installError by remember { mutableStateOf<String?>(null) }
    var askPermission by remember { mutableStateOf(false) }

    fun openInstaller() {
        val ready = state as? AppUpdateState.Ready ?: return
        if (!ready.apk.isFile) {
            installError = "APK cihazda bulunamadı. Sürümü yeniden denetleyin."
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", ready.apk)
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (_: ActivityNotFoundException) {
            installError = "Android paket yükleyicisi açılamadı."
        } catch (_: SecurityException) {
            installError = "Android kuruluma izin vermedi."
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) openInstaller()
        else installError = "OBES için uygulama yükleme izni kapalı."
    }
    val busy = state == AppUpdateState.Checking || state == AppUpdateState.Downloading
    Panel {
        Text("Uygulama güncellemeleri", style = MaterialTheme.typography.titleMedium)
        Text("Sürüm ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { installError = null; model.check() }, enabled = !busy) {
            Text("Güncelleştirmeleri denetle")
        }
        when (val current = state) {
            AppUpdateState.Checking, AppUpdateState.Downloading -> {
                LinearProgressIndicator()
                Text(if (current == AppUpdateState.Checking) "GitHub denetleniyor…" else "Güncelleştirme indiriliyor…")
            }
            AppUpdateState.Current -> Text("En güncel sürümdesiniz.")
            is AppUpdateState.Ready -> {
                Text("Güncelleştirme kuruluma hazır.")
                TextButton(onClick = {
                    installError = null
                    if (context.packageManager.canRequestPackageInstalls()) openInstaller()
                    else askPermission = true
                }) { Text("Kurulumu başlat") }
            }
            is AppUpdateState.Failed -> Text(current.reason.description, color = MaterialTheme.colorScheme.error)
            else -> Unit
        }
        installError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }

    (state as? AppUpdateState.Available)?.let { available ->
        AlertDialog(
            onDismissRequest = model::dismiss,
            title = { Text("Güncelleştirme mevcut") },
            text = { Text("OBES ${available.update.version} sürümü hazır. Güncelleştirmek ister misiniz?") },
            confirmButton = { TextButton(onClick = model::download) { Text("Güncelleştir") } },
            dismissButton = { TextButton(onClick = model::dismiss) { Text("Şimdi değil") } },
        )
    }
    if (askPermission) {
        AlertDialog(
            onDismissRequest = { askPermission = false },
            title = { Text("Kurulum izni gerekli") },
            text = { Text("Android, OBES'in güncelleştirmeyi kurabilmesi için uygulama yükleme izni istiyor.") },
            confirmButton = {
                TextButton(onClick = {
                    askPermission = false
                    try {
                        permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    } catch (_: ActivityNotFoundException) {
                        installError = "Android kurulum izinleri açılamadı."
                    }
                }) { Text("Android ayarlarını aç") }
            },
            dismissButton = { TextButton(onClick = { askPermission = false }) { Text("Vazgeç") } },
        )
    }
}

private val AppUpdateError.description get() = when (this) {
    AppUpdateError.RELEASE_UNAVAILABLE -> "GitHub sürümleri denetlenemedi. Tekrar deneyin."
    AppUpdateError.INVALID_RELEASE -> "Yeni sürüme ait doğrulanabilir bir APK bulunamadı."
    AppUpdateError.DOWNLOAD_FAILED -> "Güncelleştirme indirilemedi. Tekrar deneyin."
    AppUpdateError.INVALID_APK -> "İndirilen APK'nın sürümü veya bütünlüğü doğrulanamadı."
    AppUpdateError.INCOMPATIBLE_SIGNATURE -> "Yeni APK'nın imzası cihazdaki OBES ile eşleşmiyor."
}
