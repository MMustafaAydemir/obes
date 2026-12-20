package com.obes.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.obes.app.data.background.gradeNotificationsAllowed
import com.obes.app.domain.profile.GradeCheckInterval

@Composable
internal fun SyncSettings(
    interval: GradeCheckInterval,
    fullSync: Boolean,
    busy: Boolean,
    onChange: (GradeCheckInterval) -> Unit,
    onScopeChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var allowed by remember(context) { mutableStateOf(gradeNotificationsAllowed(context)) }
    var pending by rememberSaveable { mutableStateOf<GradeCheckInterval?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = gradeNotificationsAllowed(context)
        pending?.let(onChange)
        pending = null
    }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = gradeNotificationsAllowed(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun select(next: GradeCheckInterval) {
        if (next.enabled && !interval.enabled && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pending = next
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onChange(next)
        }
    }

    val options = GradeCheckInterval.entries.filter { it.enabled }.map {
        it to if (it.minutes < 60) "${it.minutes} dakika" else "${it.minutes / 60} saat"
    }
    Panel {
        Text("Senkronizasyon", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onRefresh, enabled = !busy) {
            Text(if (busy) "İşlem sürüyor…" else "Şimdi eşitle")
        }
        Text("Seçili hesabın tüm akademik verilerini yeniler.", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Arka planda eşitle", Modifier.weight(1f))
            Switch(
                checked = interval.enabled,
                onCheckedChange = { select(if (it) GradeCheckInterval.EVERY_THREE_HOURS else GradeCheckInterval.OFF) },
                modifier = Modifier.named("Arka planda eşitle"),
            )
        }
        if (interval.enabled) {
            Text("Eşitleme aralığı", style = MaterialTheme.typography.labelLarge)
            ChoiceMenu("Eşitleme aralığı", options.toMap().getValue(interval), options, choose = ::select)
            val scopes = listOf(false to "Notlar ve sınıf ortalamaları", true to "Tüm akademik veriler")
            ChoiceMenu("Eşitlenecek veriler", scopes.toMap().getValue(fullSync), scopes, choose = onScopeChange)
            Text("İnternet bağlantısıyla, oturumu açık her hesap ayrı eşitlenir. Android çalışmayı geciktirebilir.",
                style = MaterialTheme.typography.bodySmall)
        }
        if (interval.enabled && !allowed) {
            Text(
                "Eşitleme açık. Yeni notlardan haberdar olmak için bildirim izni verin.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            }) { Text("Bildirim ayarlarını aç") }
        }
    }
}
