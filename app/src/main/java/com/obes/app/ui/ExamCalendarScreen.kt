package com.obes.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.obes.app.data.background.EXAM_CHANNEL
import com.obes.app.data.background.notificationsAllowed
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.ExamReminder
import java.time.Instant
import java.time.Duration
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ProgramScreen(state: ObesUiState, viewModel: ObesViewModel) {
    val enabled = state.profile?.calendar != null || state.cached.examCalendar != null
    val exams = enabled && state.controls.showExams
    Column(Modifier.fillMaxSize()) {
        if (enabled) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(!exams, { viewModel.showExams(false) }, label = { Text("Dersler") })
                FilterChip(exams, { viewModel.showExams(true) }, label = { Text("Sınavlar") })
            }
        }
        if (exams) ExamCalendarScreen(state, viewModel)
        else ScheduleScreen(state.cached.data.schedule, state.cached.data.courses)
    }
}

private val dateLabel = DateTimeFormatter.ofPattern("d MMMM uuuu, EEEE", Turkish)
private val syncLabel = DateTimeFormatter.ofPattern("d MMM, HH:mm", Turkish)

internal enum class ExamFilter(val label: String) {
    ALL("Tümü"), MIDTERM("Vize"), FINAL("Final"), MAKEUP("Bütünleme"), EXCUSED("Mazeret");

    fun includes(exam: ScheduledExam): Boolean {
        val kind = exam.exam.substringBefore(" ·").trim()
        return this == ALL || kind == label ||
            (this == MIDTERM && kind == "Ara Sınav") || (this == FINAL && kind == "Yarıyıl Sonu")
    }
}

internal fun ScheduledExam.remainingTime(now: Instant, zone: ZoneId): String? {
    val day = date ?: return null
    val today = now.atZone(zone).toLocalDate()
    val days = day.toEpochDay() - today.toEpochDay()
    if (days < 0) return null
    val start = startsAt(zone) ?: return when (days) {
        0L -> "Bugün"
        1L -> "Yarın"
        else -> "$days gün kaldı"
    }
    val remaining = Duration.between(now, Instant.ofEpochMilli(start))
    val minutes = remaining.toMinutes()
    return when {
        remaining.isNegative -> null
        minutes == 0L -> "Şimdi"
        minutes < 60 -> "$minutes dk kaldı"
        minutes < 1440 -> if (minutes % 60 == 0L) "${minutes / 60} saat kaldı" else "${minutes / 60} sa ${minutes % 60} dk kaldı"
        days == 1L -> "Yarın"
        else -> "$days gün kaldı"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExamCalendarScreen(state: ObesUiState, viewModel: ObesViewModel) {
    val calendar = state.cached.examCalendar
    val account = state.preferences.active as? StudyAccount.Real
    var filter by rememberSaveable(account, calendar?.departmentId, calendar?.term) {
        mutableStateOf(ExamFilter.ALL)
    }
    var settingsOpen by rememberSaveable(account, calendar?.departmentId) { mutableStateOf(false) }
    val now = minuteClock().atZone(ZoneId.systemDefault()).toInstant()
    LaunchedEffect(account, state.busy, calendar?.departmentId, calendar?.term, calendar?.syncedAt) {
        viewModel.ensureCalendar()
    }
    ScreenList {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("Sınav takvimi") }
                if (account != null && calendar?.departmentId != null) {
                    TextButton({ settingsOpen = !settingsOpen }) {
                        Text(if (settingsOpen) "Kapat" else "Takvim ayarları")
                    }
                }
            }
            if (account != null) state.profile?.calendar?.let { directory ->
                val source = directory.departments.find { it.id == calendar?.departmentId }
                if (source != null) Text("Kaynak · " + source.name, style = MaterialTheme.typography.bodyMedium)
                if (source == null || settingsOpen) {
                    DepartmentPicker(state, viewModel, account)
                    if (source != null) ReminderOptions(state.preferences.reminder(account.slot)) {
                        viewModel.setExamReminder(account, it)
                    }
                }
            }
            if (calendar != null) Text(calendar.label, style = MaterialTheme.typography.titleMedium)
            if (calendar != null && calendar.syncedAt > 0) {
                val last = Instant.ofEpochMilli(calendar.syncedAt).atZone(calendar.zone)
                Text("Son başarılı eşitleme · ${syncLabel.format(last)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (calendar == null && account != null) return@ScreenList
        if (calendar == null || (calendar.syncedAt == 0L && calendar.checkedAt == 0L)) {
            item {
                Panel {
                    Text(if (state.busy) "Takvim yükleniyor…" else "Kayıtlı sınav takvimi yok.")
                    if (!state.busy) {
                        TextButton(onClick = viewModel::refresh) { Text("Takvimi yenile") }
                    }
                }
            }
            return@ScreenList
        }
        item {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExamFilter.entries.forEach { option ->
                    FilterChip(selected = filter == option, onClick = { filter = option },
                        label = { Text(option.label) })
                }
            }
        }
        if (account != null && (calendar.incomplete || calendar.sources.isEmpty())) item {
            val message = when {
                calendar.sources.isEmpty() -> "Bu dönem için henüz sınav duyurusu bulunamadı."
                calendar.exams.isEmpty() -> "Sınav programı okunamadı."
                else -> "Takvimin bir bölümü doğrulanamadı. Önceki kayıtlar gösterilebilir."
            }
            Text(message, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = viewModel::refresh, enabled = !state.busy) { Text("Tekrar dene") }
        }
        val sorted = calendar.exams.filter(filter::includes)
            .sortedWith(compareBy<ScheduledExam> { it.epochDay ?: Long.MAX_VALUE }
                .thenBy { it.startMinute ?: Int.MAX_VALUE }.thenBy { it.course })
        if (sorted.isEmpty() && (calendar.exams.isNotEmpty() || !calendar.incomplete)) item {
            Panel {
                Text(if (filter == ExamFilter.ALL) "Aldığınız derslerle eşleşen sınav bulunamadı."
                    else "Bu sınav türünde kayıtlı dersiniz yok.")
            }
        }
        val (pending, dated) = sorted.partition { it.date == null }
        val (past, upcoming) = dated.partition {
            val start = it.startsAt(calendar.zone)
            if (start != null) start < now.toEpochMilli() else it.date!!.isBefore(now.atZone(calendar.zone).toLocalDate())
        }
        for ((heading, exams) in listOf("Yaklaşan sınavlar" to upcoming, "Tarihi açıklanmadı" to pending,
            "Geçmiş sınavlar" to past.asReversed())) {
            if (exams.isEmpty()) continue
            item { Text("$heading (${exams.size})", style = MaterialTheme.typography.titleMedium) }
            items(exams) { exam ->
                Panel {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(exam.date?.let(dateLabel::format) ?: "Tarih bekleniyor", Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                            Text(exam.exam, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(exam.course, style = MaterialTheme.typography.titleMedium)
                    if (exam.code.isNotBlank()) Text(exam.code, style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(exam.time?.toString() ?: "Saat bekleniyor", style = MaterialTheme.typography.titleSmall)
                        exam.duration?.let { Text("$it dk", style = MaterialTheme.typography.bodyMedium) }
                        exam.room?.let { Text("Derslik · $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                    exam.remainingTime(now, calendar.zone)?.let {
                        Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                    if (exam.changed) Text("Tarih veya saat değişti", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun ReminderOptions(selected: ExamReminder, change: (ExamReminder) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(notificationsAllowed(context, EXAM_CHANNEL)) }
    LifecycleResumeEffect(context) {
        allowed = notificationsAllowed(context, EXAM_CHANNEL)
        onPauseOrDispose {}
    }
    var pending by rememberSaveable { mutableStateOf<ExamReminder?>(null) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = notificationsAllowed(context, EXAM_CHANNEL)
        denied = !allowed
        if (allowed) pending?.let(change)
        pending = null
    }
    val choices = listOf(ExamReminder.OFF to "Kapalı", ExamReminder.HALF_HOUR to "30 dakika önce",
        ExamReminder.ONE_HOUR to "1 saat önce", ExamReminder.ONE_DAY to "1 gün önce")
    Panel {
        Text("Sınav hatırlatıcısı", style = MaterialTheme.typography.titleSmall)
        ChoiceMenu("Hatırlatma zamanı", choices.toMap().getValue(selected), choices) { next ->
            denied = false
            if (next != ExamReminder.OFF && Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                pending = next
                request.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else change(next)
        }
        if (!allowed && (denied || selected != ExamReminder.OFF)) {
            Text("Hatırlatıcılar için bildirim izni gerekiyor.", color = MaterialTheme.colorScheme.error)
        } else if (selected != ExamReminder.OFF) {
            Text("Bu bölümde saati belli sınavlar için geçerlidir. Android bildirimi geciktirebilir.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun DepartmentPicker(state: ObesUiState, viewModel: ObesViewModel, account: StudyAccount.Real) {
    val directory = state.profile?.calendar ?: return
    val calendar = state.cached.examCalendar
    val source = directory.departments.find { it.id == calendar?.departmentId }
    val courses = calendar?.activeCourses(state.cached.data) ?: state.cached.data.enrolled()
    val suggestion = remember(courses) { directory.suggest(courses) }
    var selected by remember(account, source, suggestion) { mutableStateOf(source ?: suggestion) }
    ChoiceMenu("Bölüm", selected?.name ?: "Bölüm seçin",
        directory.departments.map { it to it.name }, !state.busy) { selected = it }
    if (courses.isEmpty()) Text("Önce derslerinizi OBS ile eşitleyin.")
    selected?.takeIf { it != source }?.let { department ->
        if (suggestion == department) Text("Ders kodlarınıza göre önerildi.")
        Button({ viewModel.selectDepartment(account, department.id) }, enabled = !state.busy) {
            Text("Bölümü onayla")
        }
    }
}
