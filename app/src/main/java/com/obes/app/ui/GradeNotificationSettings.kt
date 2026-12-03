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
internal fun GradeNotificationSettings(interval: GradeCheckInterval, onChange: (GradeCheckInterval) -> Unit) {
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

    val options = GradeCheckInterval.entries.map { it to if (it.enabled) "${it.hours} saat" else "Kapalı" }
    Panel {
        Text("Not bildirimleri", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Arka plan not kontrolü", Modifier.weight(1f))
            Switch(
                checked = interval.enabled,
                onCheckedChange = { select(if (it) GradeCheckInterval.EVERY_THREE_HOURS else GradeCheckInterval.OFF) },
                modifier = Modifier.named("Arka plan not kontrolü"),
            )
        }
        ChoiceMenu("Not kontrolü aralığı", options.toMap().getValue(interval), options, choose = ::select)
        if (interval.enabled && !allowed) {
            Text(
                "Bildirimler Android ayarlarında kapalı. Not bildirimleri için izin verin.",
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
