package com.obes.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.ThemeMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay

internal val Turkish = Locale.forLanguageTag("tr-TR")
internal fun Double?.formatted(precision: Int = 2): String =
    this?.let { String.format(Turkish, "%.${precision}f", it) } ?: "—"

@Composable
internal fun ScreenList(content: LazyListScope.() -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
internal fun SectionTitle(title: String) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun <T> ChoiceMenu(label: String, value: String, items: List<Pair<T, String>>, enabled: Boolean = true, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled && items.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().named(label).semantics { stateDescription = value }) {
            Text(value.ifBlank { label }, Modifier.weight(1f))
            Text("▾")
        }
        DropdownMenu(expanded, { expanded = false }) {
            items.forEach { (key, title) ->
                DropdownMenuItem(text = { Text(title) }, onClick = { expanded = false; choose(key) })
            }
        }
    }
}

@Composable
internal fun TermPicker(state: ObesUiState, viewModel: ObesViewModel) {
    val terms = state.cached.data.termLabels
    if (terms.isNotEmpty()) {
        val choices = state.termsNewestFirst.map { it.key to terms.getValue(it.key) }
        ChoiceMenu("Dönem seç", terms[state.term].orEmpty(), choices, choose = viewModel::selectTerm)
    }
}

@Composable
internal fun minuteClock(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val untilNextMinute = 60_000L - (System.currentTimeMillis() % 60_000L)
            delay(untilNextMinute)
            now = LocalDateTime.now()
        }
    }
    return now
}

@Composable
fun DashboardScreen(state: ObesUiState, viewModel: ObesViewModel) {
    val data = state.cached.data
    val currentTerm = data.scheduleTerm ?: data.termLabels.keys.maxOrNull()
    val now = minuteClock()
    val today = data.schedule.filter { it.day == now.dayOfWeek }
    val names = data.courses.associateBy(Course::id)
    val alerts = remember(data.attendance, currentTerm) {
        AttendanceCalculator.calculate(data.attendance.filter { it.course.term == currentTerm })
            .filter { it.risk != AttendanceRisk.SAFE }.sortedByDescending { it.risk }.take(3)
    }
    val recent = data.courses.filter { it.gradeUpdatedAt != null }.sortedByDescending { it.gradeUpdatedAt }.take(3)
    ScreenList {
        item {
            SectionTitle("Özet")
            Text(now.format(DateTimeFormatter.ofPattern("d MMMM EEEE", Turkish)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val year = state.latestGradedYear
                    val term = state.latestGradedTerm
                    Metric("Genel Ortalama (AGNO)", state.displayAgno.formatted())
                    if (state.usesOfficialAgno) {
                        Text(if (state.displayAgno == null) "OBS ortalaması henüz alınmadı" else "Resmî OBS ortalaması",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val yearSource = if (year != null && year == state.officialAgnoAcademicYear) "$year · Resmî OBS" else year
                        Metric("Son Kesinleşen Yıl Ortalaması", state.yearAverage(year).formatted(), Modifier.weight(1f), yearSource)
                        val termSource = listOfNotNull(data.termLabels[term], state.termAverageSource(term))
                            .joinToString(" · ").ifEmpty { null }
                        Metric("Son Kesinleşen Dönem Ortalaması", state.termAverage(term).formatted(),
                            Modifier.weight(1f), termSource)
                    }
                    val calculationLabel = when {
                        state.officialAgnoAcademicYear != null -> null
                        state.usesOfficialAgno -> "Yıl ortalamasını OBES hesaplar"
                        else -> "Kesinleşmiş harf notlarıyla hesaplanır"
                    }
                    if (calculationLabel != null) Text(calculationLabel, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Son senkronizasyon", style = MaterialTheme.typography.titleSmall)
                        Text(state.cached.sync.lastSuccessAt?.let { millis ->
                            Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Turkish))
                        } ?: "Henüz eşitlenmedi", style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = { viewModel.refresh() }, enabled = !state.busy) { Text("Yenile") }
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        item { SectionTitle("Bugünün dersleri") }
        if (today.isEmpty()) item { Panel { Text("Bugün için ders kaydı yok.") } }
        items(today.take(4)) { slot ->
            Panel { Text(names[slot.course]?.name ?: slot.course.code, style = MaterialTheme.typography.titleMedium)
                Text("${slot.start}–${slot.end}" + (slot.room?.let { " · $it" } ?: "")) }
        }
        item { SectionTitle("Son açıklanan notlar") }
        if (recent.isEmpty()) item { Panel { Text("Henüz açıklanan not yok.") } }
        items(recent) { course ->
            Panel {
                Text(course.name, style = MaterialTheme.typography.titleMedium)
                Text(gradeLine(course.grade), style = MaterialTheme.typography.bodyMedium)
            }
        }
        item { SectionTitle("Devamsızlık uyarıları") }
        if (alerts.isEmpty()) item { Panel { Text("Bu dönem için devamsızlık uyarısı yok.") } }
        items(alerts) { alert ->
            Panel {
                Text(names[alert.course]?.name ?: alert.course.code, style = MaterialTheme.typography.titleMedium)
                RiskBadge(alert.risk)
            }
        }
    }
}

@Composable
internal fun Metric(label: String, value: String, modifier: Modifier = Modifier, detail: String? = null) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(value, style = MaterialTheme.typography.headlineMedium)
    }
}

internal fun gradeLine(grade: PublishedGrade?): String {
    val scores = listOf(
        "Vize" to grade?.midterm, "Final" to grade?.finalExam, "Büt" to grade?.makeup,
    ).mapNotNull { (label, score) -> score?.let { "$label ${it.formatted(1)}" } }
    return (listOfNotNull(grade?.letter) + scores).joinToString(" · ").ifBlank { "Not bekleniyor" }
}

@Composable
fun ScheduleScreen(schedule: List<ClassSlot>, courses: List<Course> = emptyList()) {
    val now = minuteClock()
    val names = courses.associate { it.id to it.name }
    val days = DayOfWeek.entries.take(if (schedule.any { it.day == DayOfWeek.SUNDAY }) 7 else 6)
    var selected by rememberSaveable { mutableStateOf(now.dayOfWeek.takeIf { it in days } ?: DayOfWeek.MONDAY) }
    val slots = schedule.filter { it.day == selected }.sortedBy { it.start }
    val ongoing = if (selected == now.dayOfWeek) slots.firstOrNull { now.toLocalTime() >= it.start && now.toLocalTime() < it.end } else null
    val next = if (selected == now.dayOfWeek) slots.firstOrNull { now.toLocalTime() < it.start } else null
    ScreenList {
        item { SectionTitle("Haftalık program") }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                days.forEach { day ->
                    val label = day.getDisplayName(TextStyle.SHORT, Turkish).replaceFirstChar { it.titlecase(Turkish) }
                    FilterChip(selected == day, { selected = day }, label = { Text(label) },
                        modifier = Modifier.named(day.getDisplayName(TextStyle.FULL, Turkish)))
                }
            }
        }
        if (slots.isEmpty()) item { Panel { Text("Seçili gün için ders kaydı yok.") } }
        items(slots) { slot ->
            val status = when (slot) { ongoing -> "Devam ediyor"; next -> "Sıradaki ders"; else -> null }
            val colors = MaterialTheme.colorScheme
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (status != null) colors.primaryContainer else colors.surfaceContainerLow,
                    contentColor = if (status != null) colors.onPrimaryContainer else colors.onSurface,
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("${slot.start}–${slot.end}" + (status?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelLarge)
                    Text(names[slot.course] ?: slot.course.code, style = MaterialTheme.typography.titleMedium)
                    slot.room?.let { Text("Derslik  $it", style = MaterialTheme.typography.bodyMedium) }
                    slot.instructor?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}

@Composable
fun AttendanceScreen(state: ObesUiState, viewModel: ObesViewModel) {
    val data = state.cached.data
    val records = data.attendance.filter { it.course.term == state.term }
    val summaries = remember(records) { AttendanceCalculator.calculate(records) }
    val names = data.courses.associateBy(Course::id)
    ScreenList {
        item { SectionTitle("Devamsızlık") }
        item { TermPicker(state, viewModel) }
        if (summaries.isEmpty()) item { Panel { Text("Bu dönem için devamsızlık kaydı yok.") } }
        items(summaries) { summary ->
            Panel {
                Text(names[summary.course]?.name ?: summary.course.code, style = MaterialTheme.typography.titleMedium)
                RiskBadge(summary.risk)
                records.filter { it.course == summary.course }.forEach { record ->
                    val progress = summary.components.getValue(record.component)
                    val label = if (record.component == AttendanceComponent.THEORY) "Teorik" else "Uygulama"
                    val absent = record.absentHours
                    val remaining = progress.remainingHours
                    if (record.totalHours == 0.0 && absent == 0.0) return@forEach
                    Text(label, style = MaterialTheme.typography.titleSmall)
                    if (absent == null) Text("Yoklama henüz girilmedi.", style = MaterialTheme.typography.bodyMedium)
                    else {
                        if (remaining != null) {
                            val allowance = absent + remaining
                            val use = if (allowance > 0) (absent / allowance).toFloat() else 0f
                            LinearProgressIndicator(progress = { use.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().named("$label devamsızlık hakkı"))
                        }
                        Text("Kullanılan ${absent.formatted(1)} saat" +
                            (remaining?.let { " · Kalan ${it.formatted(1)} saat" } ?: " · Kalan hak bilinmiyor"),
                            style = MaterialTheme.typography.bodyMedium)
                        progress.absentPercent?.let { Text("Ders saatlerinin %${it.formatted(1)}’i",
                            style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RiskBadge(risk: AttendanceRisk) {
    val label = when (risk) {
        AttendanceRisk.SAFE -> "Güvenli"
        AttendanceRisk.WARNING -> "Uyarı"
        AttendanceRisk.CRITICAL -> "Kritik"
        AttendanceRisk.FAILED_DZ -> "Devamsızlıktan kaldı"
    }
    val colors = MaterialTheme.colorScheme
    val tone = when (risk) {
        AttendanceRisk.SAFE -> colors.secondaryContainer to colors.onSecondaryContainer
        AttendanceRisk.WARNING -> colors.tertiaryContainer to colors.onTertiaryContainer
        else -> colors.errorContainer to colors.onErrorContainer
    }
    Surface(color = tone.first, contentColor = tone.second, shape = MaterialTheme.shapes.small) {
        Text(label, Modifier.padding(horizontal = 9.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun SettingsScreen(state: ObesUiState, viewModel: ObesViewModel) {
    val updates: AppUpdateViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val themes = listOf(ThemeMode.SYSTEM to "Sistem", ThemeMode.LIGHT to "Açık",
        ThemeMode.DARK to "Koyu", ThemeMode.AMOLED to "AMOLED Saf Siyah")
    val demo = state.preferences.active is StudyAccount.Demo
    val hasSavedCredentials by viewModel.hasSavedCredentials.collectAsStateWithLifecycle()
    var clear by rememberSaveable { mutableStateOf(false) }
    ScreenList {
        item { SectionTitle("Ayarlar") }
        item {
            Panel {
                Text("Görünüm", style = MaterialTheme.typography.titleMedium)
                ChoiceMenu("Tema seç", themes.toMap().getValue(state.preferences.theme), themes, choose = viewModel::setTheme)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Dinamik renk", Modifier.weight(1f))
                    Switch(state.preferences.dynamicColor, viewModel::setDynamic,
                        modifier = Modifier.named("Dinamik renk"))
                }
            }
        }
        item {
            if (!demo && state.preferences.real != null) {
                SyncSettings(
                    interval = state.preferences.gradeCheckInterval,
                    fullSync = state.preferences.fullBackgroundSync,
                    busy = state.busy,
                    onChange = viewModel::setGradeInterval,
                    onScopeChange = viewModel::setFullBackgroundSync,
                    onRefresh = viewModel::refresh,
                )
            }
        }
        item { AppUpdateSettings(updates) }
        item {
            Panel {
                val section = if (state.preferences.activeSlot == AccountSlot.SECONDARY) "İkincil Bölüm" else "Birincil Bölüm"
                Text(if (demo) "Demo Modu" else section, style = MaterialTheme.typography.titleMedium)
                Text(state.profile?.name.orEmpty())
                if (demo) TextButton(onClick = { viewModel.exitDemo() }, enabled = !state.busy) {
                    Text("Demo Modunu Kapat")
                } else TextButton(onClick = { viewModel.enterDemo() }, enabled = !state.busy) {
                    Text("Demo Modunu Aç")
                }
                if (state.preferences.real != null && !demo) {
                    TextButton(onClick = { viewModel.signOut() }, enabled = !state.busy) { Text("Oturumu kapat") }
                }
                TextButton(onClick = viewModel::openLogin, enabled = !state.busy) { Text("Giriş ekranını aç") }
            }
        }
        item {
            Panel {
                Text("Cihazdaki veriler", style = MaterialTheme.typography.titleMedium)
                Text(if (hasSavedCredentials) "Şifreli giriş bilgileri kayıtlı." else "Şifreli giriş bilgisi yok.")
                if (hasSavedCredentials) {
                    TextButton(onClick = { viewModel.clearSavedCredentials() }, enabled = !state.busy) {
                        Text("Kayıtlı giriş bilgilerini sil")
                    }
                }
                TextButton(onClick = { clear = true }, enabled = !state.busy) { Text("Yerel önbelleği temizle") }
            }
        }
    }
    if (clear) AlertDialog(
        onDismissRequest = { clear = false }, title = { Text("Önbellek temizlensin mi?") },
        text = { Text("Seçili hesabın cihazdaki notları, ders programı ve devamsızlık kayıtları kaldırılacak.") },
        confirmButton = { TextButton(onClick = { clear = false; viewModel.clearCache() }) { Text("Temizle") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Vazgeç") } },
    )
}
