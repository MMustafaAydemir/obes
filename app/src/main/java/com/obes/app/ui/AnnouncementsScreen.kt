package com.obes.app.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.obes.app.domain.academic.AnnouncementSourceType
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val announcementDate = DateTimeFormatter.ofPattern("d MMMM uuuu HH:mm", Turkish)

@Composable
internal fun AnnouncementsScreen(state: ObesUiState, viewModel: ObesViewModel) {
    val selected = state.controls.announcementSource
    Column(Modifier.fillMaxWidth()) {
        TabRow(selectedTabIndex = selected.ordinal) {
            AnnouncementSourceType.entries.forEach { source ->
                Tab(selected = source == selected, onClick = { viewModel.selectAnnouncementSource(source) },
                    text = { Text(source.label) })
            }
        }
        key(state.preferences.active, selected) {
            if (selected == AnnouncementSourceType.OBS) ObsAnnouncements(state, viewModel)
            else PublicAnnouncements(state, viewModel, selected)
        }
    }
}

@Composable
private fun ObsAnnouncements(state: ObesUiState, viewModel: ObesViewModel) {
    val feed = state.cached.announcements
    val online = rememberOnline()
    val dialog by viewModel.announcementDialog.collectAsStateWithLifecycle()
    val notice by viewModel.announcementsNotice.collectAsStateWithLifecycle()
    val config = state.profile?.announcements
    LaunchedEffect(state.preferences.active, state.busy, config, feed.lastSuccessAt) {
        viewModel.ensureAnnouncements()
    }
    ScreenList {
        item {
            SectionTitle("Duyurular")
            feed.lastSuccessAt?.let { value ->
                val date = Instant.ofEpochMilli(value).atZone(config?.let { ZoneId.of(it.zoneId) } ?: ZoneId.systemDefault())
                Text("Son eşitleme · ${announcementDate.format(date)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        notice?.let { message ->
            item { Text(message, color = MaterialTheme.colorScheme.error) }
        }
        if (feed.items.isEmpty() && !state.busy) {
            item {
                val message = when {
                    config == null -> "Bu üniversite için duyurular yapılandırılmamış."
                    feed.lastSuccessAt != null -> "Henüz duyuru bulunmuyor"
                    notice != null -> "Çevrimdışı duyuru kaydı yok."
                    else -> "Duyuruları görmek için yenileyin."
                }
                Panel { Text(message) }
            }
        }
        items(feed.items, key = { it.externalKey }) { item ->
            Card(
                onClick = { viewModel.openAnnouncement(item.externalKey, online) },
                colors = CardDefaults.cardColors(containerColor = if (item.isRead) MaterialTheme.colorScheme.surfaceContainerLow
                    else MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                    val metadata = listOfNotNull(item.publishedAtText, item.category, item.sender).distinct()
                    if (metadata.isNotEmpty()) Text(metadata.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    if (!item.isRead) Text("Okunmadı", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    dialog?.let {
        val needsLogin = state.cached.sync.session.requiresLogin && it.item.content == null && it.item.hasDetail
        AnnouncementDialog(it, viewModel::closeAnnouncement, if (needsLogin && online) viewModel::recoverExpiredSession else null)
    }
}

@Composable
private fun AnnouncementDialog(detail: AnnouncementDialogUi, close: () -> Unit, recover: (() -> Unit)?) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text(detail.item.title) },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val item = detail.item
                val metadata = listOfNotNull(item.publishedAtText, item.category, item.sender).distinct()
                if (metadata.isNotEmpty()) Text(metadata.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                (item.content ?: item.summary)?.let { Text(it) }
                if (detail.loading) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.named("Duyuru ayrıntısı yükleniyor"))
                        Text("Ayrıntı yükleniyor")
                    }
                }
                detail.notice?.let { Text(it) }
                if (item.content == null && item.summary == null && !detail.loading && detail.notice == null) {
                    Text("Bu duyuru için ayrıntı paylaşılmamış.")
                }
                for (link in item.links) TextButton(onClick = {
                    try {
                        uriHandler.openUri(link.url)
                    } catch (_: ActivityNotFoundException) {
                        // The phone has no handler for an HTTPS link.
                    } catch (_: IllegalArgumentException) {
                        // The platform rejected this link.
                    }
                }) { Text(link.label) }
            }
        },
        dismissButton = { recover?.let { TextButton(onClick = it) { Text("Oturumu Yenile") } } },
        confirmButton = { TextButton(onClick = close) { Text("Kapat") } },
    )
}
