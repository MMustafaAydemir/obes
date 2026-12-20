package com.obes.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.obes.app.domain.academic.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val lastUpdate = DateTimeFormatter.ofPattern("d MMMM uuuu HH:mm", Turkish)

@Composable
internal fun PublicAnnouncements(state: ObesUiState, model: ObesViewModel, source: AnnouncementSourceType) {
    val account = state.preferences.active ?: return
    val directory = state.profile?.calendar
    val isDepartment = source == AnnouncementSourceType.DEPARTMENT
    val department = directory?.departments?.find { it.id == state.cached.examCalendar?.departmentId && isDepartment }
    val scope = ObesViewModel.PublicScope(account, source, department?.id)
    val demo = account is StudyAccount.Demo
    val feed = state.cached.webAnnouncements[source]?.takeIf { it.departmentId == scope.department }
    val failure by model.publicError.collectAsStateWithLifecycle()
    val available = demo || state.profile?.webAnnouncements != null && directory != null
    val needsDepartment = isDepartment && department == null && !demo
    val label = when {
        demo -> "Demo · " + source.label
        isDepartment -> department?.name ?: "Bölüm duyuruları"
        else -> state.profile?.name.orEmpty()
    }
    var attempted by remember(scope) { mutableStateOf(false) }
    var selected by remember(scope) { mutableStateOf<PublicAnnouncement?>(null) }
    LaunchedEffect(scope, state.busy, feed, available) {
        if (available && !needsDepartment && feed == null && !attempted && !state.busy) {
            attempted = true
            model.refreshPublic()
        }
    }
    key(scope) {
        ScreenList {
            item {
                Text(label, style = MaterialTheme.typography.titleMedium)
                feed?.let {
                    val zone = directory?.zoneId?.let(ZoneId::of) ?: ZoneId.systemDefault()
                    val time = Instant.ofEpochMilli(it.lastSuccessAt).atZone(zone)
                    Text("Son eşitleme · ${lastUpdate.format(time)}", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!available) {
                item { Text("Bu kaynak yapılandırılmamış.") }
                return@ScreenList
            }
            if (needsDepartment && account is StudyAccount.Real) {
                item {
                    Text("Duyurular ve sınav takvimi için bölümünüzü onaylayın.")
                    DepartmentPicker(state, model, account)
                }
                return@ScreenList
            }
            if (failure == scope && !state.busy) item {
                Text(if (feed == null) "Duyurular alınamadı." else "Kaynak güncellenemedi. Kayıtlı duyurular gösteriliyor.",
                    color = MaterialTheme.colorScheme.error)
                TextButton(onClick = model::refresh) { Text("Tekrar dene") }
            }
            if (feed == null) {
                if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                return@ScreenList
            }
            if (feed.items.isEmpty()) item { Panel { Text("Henüz duyuru bulunmuyor") } }
            items(feed.items, key = { it.url ?: it.title }) { item ->
                Card(onClick = { selected = item }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(item.title, Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                }
            }
            if (feed.nextUrl != null) item {
                OutlinedButton(onClick = { model.refreshPublic(append = true) }, enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth()) { Text("Daha fazla göster") }
            }
        }
    }
    selected?.let { item ->
        val uri = LocalUriHandler.current
        var failed by remember(item) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { selected = null },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleLarge)
                    Text(listOfNotNull(item.date, label).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    item.summary?.let { Text(it) }
                    if (failed) Text("Bağlantı açılamadı.", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                item.url?.let { url ->
                    TextButton(onClick = {
                        try {
                            uri.openUri(url)
                        } catch (_: IllegalArgumentException) {
                            failed = true
                        } catch (_: android.content.ActivityNotFoundException) {
                            failed = true
                        }
                    }) { Text("Devamı için tıklayınız") }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Kapat") } },
        )
    }
}
