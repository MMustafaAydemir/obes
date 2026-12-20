package com.obes.app.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.obes.app.domain.academic.*
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
fun GradesScreen(state: ObesUiState, viewModel: ObesViewModel) {
    val data = state.cached.data
    val controls = state.controls
    val courses = data.courses.filter { it.id.term == state.term }
    val policy = state.profile?.grading ?: GradingPolicy()
    val simulation = remember(data.courses, data.termLabels, policy, controls.simulator, controls.predictions, controls.basis) {
        if (controls.simulator && controls.predictions.predictions.isNotEmpty()) {
            GpaCalculator(policy).simulate(data.courses, controls.predictions, controls.basis, data.termLabels)
        } else null
    }
    val averages = state.averages
    val online = if (state.preferences.active is StudyAccount.Real) rememberOnline() else false
    val dialog by viewModel.examDialog.collectAsStateWithLifecycle()
    var editor by remember(state.preferences.active, controls.simulator, state.term) { mutableStateOf<CourseId?>(null) }
    ScreenList {
        item {
            SectionTitle("Notlar")
            Spacer(Modifier.height(6.dp))
            TermPicker(state, viewModel)
        }
        item {
            Panel {
                Text("Ortalama ağırlığı", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(controls.basis == CreditBasis.LOCAL, { viewModel.setBasis(CreditBasis.LOCAL) },
                        label = { Text("Yerel Kredi") })
                    FilterChip(controls.basis == CreditBasis.ECTS, { viewModel.setBasis(CreditBasis.ECTS) },
                        label = { Text("AKTS") })
                }
                if (controls.basis == CreditBasis.ECTS && data.courses.any { it.ects == null }) {
                    Text("Bazı derslerin AKTS bilgisi eksik. Bu dersler AKTS ortalamasına dahil edilmez.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AGNO Simülatörü", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Switch(controls.simulator, viewModel::setSimulator, Modifier.named("AGNO Simülatörü"))
                }
            }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Metric("Dönem Ortalaması", state.termAverage(state.term).formatted(), Modifier.weight(1f),
                        state.termAverageSource(state.term))
                    val year = state.termYear
                    val yearSource = if (year != null && year == state.officialAgnoAcademicYear) "$year · Resmî OBS" else year
                    Metric("Yıl Ortalaması", state.yearAverage(year).formatted(), Modifier.weight(1f), yearSource)
                }
                Metric(if (state.usesOfficialAgno) "Resmî OBS AGNO" else "Genel Ortalama (AGNO)", state.displayAgno.formatted())
                if (controls.simulator) {
                    val projected = if (simulation != null && simulation.predictions.isNotEmpty()) {
                        simulation.projected.overall.value
                    } else averages.overall
                    val delta = projected?.let { value -> averages.overall?.let { value - it } }
                    val difference = delta?.let { (if (it >= 0) "+" else "") + it.formatted() } ?: "—"
                    HorizontalDivider()
                    Metric("Simüle AGNO", projected.formatted(), Modifier.named("Simüle AGNO ${projected.formatted()}"))
                    Text("Fark $difference", style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = viewModel::resetPredictions) { Text("Sıfırla") }
                }
            }
        }
        if (courses.isEmpty()) item { Panel { Text("Bu dönem için not kaydı yok.") } }
        items(courses, key = { "${it.id.term}|${it.id.code}|${it.id.section}|${it.id.nameKey}" }) { course ->
            Panel {
                if (course.id.code.isNotBlank()) Text(course.id.code, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(course.name, style = MaterialTheme.typography.titleMedium)
                val fixed = listOf(PublishedExam.MIDTERM, PublishedExam.FINAL, PublishedExam.MAKEUP)
                val exams = course.exams.associateBy(PublishedExam::id)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val labels = listOf("Vize", "Final", "Büt")
                    val scores = listOf(course.grade?.midterm, course.grade?.finalExam, course.grade?.makeup)
                    fixed.forEachIndexed { index, id ->
                        GradeValue(labels[index], scores[index].formatted(1), Modifier.weight(1f)
                            .examTap(course, exams[id], controls.simulator) { viewModel.openExam(course.id, id, online) },
                            exams[id]?.classAverage.takeUnless { controls.simulator })
                    }
                    GradeValue("Harf", course.grade?.letter ?: "—", Modifier.weight(1f))
                }
                course.exams.filterNot { it.id in fixed }.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { exam ->
                            GradeValue(exam.label, exam.score.formatted(1), Modifier.weight(1f)
                                .examTap(course, exam, controls.simulator) { viewModel.openExam(course.id, exam.id, online) },
                                exam.classAverage.takeUnless { controls.simulator })
                        }
                    }
                }
                if (controls.simulator) {
                    val prediction = simulation?.predictions?.get(course.id)
                    val courseLabel = course.id.code.ifBlank { course.name }
                    prediction?.let {
                        Text("Tahmin  ${it.letter}" + (it.rawAverage?.let { avg -> " · ${avg.formatted(1)}" } ?: ""),
                            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    ChoiceMenu(
                        "${courseLabel} harf notu seç", "Harf notu seç",
                        listOf(null to "Tahmini kaldır") + policy.coefficients.keys.map { it to it },
                    ) { letter -> viewModel.predict(course.id, letter?.let { GradePrediction.Letter(it) }) }
                    TextButton(onClick = { editor = course.id }, modifier = Modifier.named("${courseLabel} sınav puanları")) {
                        Text("Sınav puanları ve ağırlıklar")
                    }
                }
            }
        }
    }
    editor?.let { id ->
        courses.find { it.id == id }?.let {
            ExamEditor(
                it, controls.predictions.predictions[id] as? GradePrediction.Scores, policy,
                close = { editor = null }, apply = { prediction -> viewModel.predict(id, prediction); editor = null },
            )
        }
    }
    dialog?.let {
        ExamDetails(
            it, online, close = viewModel::closeExam,
            refresh = { viewModel.refreshExam(online) },
            recover = viewModel::recoverExpiredSession,
        )
    }
}

private fun Modifier.examTap(course: Course, exam: PublishedExam?, simulator: Boolean, open: () -> Unit): Modifier =
    if (simulator || exam == null) this
    else named("${course.id.code.ifBlank { course.name }} ${exam.label} sınav detayı")
        .clickable(role = Role.Button, onClickLabel = "Sınav detayını aç", onClick = open)

@Composable
private fun GradeValue(label: String, value: String, modifier: Modifier, classAverage: Double? = null) {
    Column(modifier.heightIn(min = 48.dp), verticalArrangement = Arrangement.Center) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleMedium)
        if (classAverage != null) {
            Text("Sınıf " + classAverage.formatted(), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ExamDetails(
    dialog: ExamDialogUi, online: Boolean, close: () -> Unit, refresh: () -> Unit, recover: () -> Unit,
) {
    val exam = dialog.exam
    val weight = exam.weightPercent?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString().replace('.', ',') }
    val title = if (weight == null) exam.label else "${exam.label} (%$weight)"
    AlertDialog(
        onDismissRequest = close,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Column {
                Text(dialog.course.name, style = MaterialTheme.typography.titleLarge)
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric("Senin Notun", exam.score.formatted())
                HorizontalDivider()
                val notice = when {
                    dialog.session.requiresLogin -> dialog.session.loginMessage()
                    dialog.connectionError -> dialog.notice
                    dialog.realAccount && !online -> "İnternet bağlantısı yok."
                    else -> dialog.notice
                }
                if (exam.classAverage != null || (!dialog.loading && notice == null)) {
                    Metric("Sınıf Ortalaması", exam.classAverage.formatted())
                } else {
                    Text("Sınıf Ortalaması", style = MaterialTheme.typography.labelMedium)
                }
                exam.comparison()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (dialog.loading) {
                    CircularProgressIndicator(Modifier.size(20.dp).named("Sınıf ortalaması yükleniyor"), strokeWidth = 2.dp)
                }
                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (!dialog.loading && exam.classAverage == null && notice == null) {
                    Text(
                        if (dialog.realAccount) "Bu sınav için sınıf ortalaması alınamadı."
                        else "Bu sınav için sınıf ortalaması henüz açıklanmamış",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Kapat") } },
        dismissButton = {
            if (dialog.session.requiresLogin && online) {
                TextButton(onClick = recover) { Text("Oturumu Yenile") }
            } else if (dialog.connectionError) {
                TextButton(onClick = refresh, enabled = online && !dialog.loading) { Text("Tekrar Dene") }
            } else if (dialog.realAccount && online) {
                TextButton(onClick = refresh, enabled = !dialog.loading) { Text("Yenile") }
            }
        },
    )
}

private fun PublishedExam.comparison(): String? {
    val score = score ?: return null
    val average = classAverage ?: return null
    val difference = BigDecimal.valueOf(score).subtract(BigDecimal.valueOf(average))
        .setScale(2, RoundingMode.HALF_UP).toDouble()
    return when {
        difference > 0 -> "Sınıf ortalamasının +${difference.formatted()} üstünde"
        difference < 0 -> "Sınıf ortalamasının ${difference.formatted()} altında"
        else -> "Sınıf ortalamasıyla eşit"
    }
}

@Composable
internal fun rememberOnline(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    fun onlineNow() = manager?.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    var online by remember(manager) { mutableStateOf(onlineNow()) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                online = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }

            override fun onLost(network: Network) {
                online = onlineNow()
            }
        }
        manager?.registerDefaultNetworkCallback(callback)
        online = onlineNow()
        onDispose { manager?.unregisterNetworkCallback(callback) }
    }
    return online
}

@Composable
private fun ExamEditor(
    course: Course,
    initial: GradePrediction.Scores?,
    policy: GradingPolicy,
    close: () -> Unit,
    apply: (GradePrediction.Scores) -> Unit,
) {
    var midterm by rememberSaveable { mutableStateOf(initial?.midterm?.toString().orEmpty()) }
    var finalExam by rememberSaveable { mutableStateOf(initial?.finalExam?.toString().orEmpty()) }
    var makeup by rememberSaveable { mutableStateOf(initial?.makeup?.toString().orEmpty()) }
    var midWeight by rememberSaveable { mutableStateOf((initial?.midtermWeight ?: 40.0).toString()) }
    var finalWeight by rememberSaveable { mutableStateOf((initial?.finalWeight ?: 60.0).toString()) }
    val entered = listOf(midterm, finalExam, makeup, midWeight, finalWeight)
    val valid = entered.all { it.isBlank() || it.asScore() != null }
    val weights = listOf(midWeight.asScore(), finalWeight.asScore())
    val prediction = if (valid && weights.all { it != null } && weights.filterNotNull().sum() > 0) {
        GradePrediction.Scores(midterm.asScore(), finalExam.asScore(), makeup.asScore(),
            weights[0]!!, weights[1]!!)
    } else null
    val average = prediction?.average(course.grade)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Sınav tahmini") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(course.name, style = MaterialTheme.typography.titleSmall)
                ScoreInput("Vize puanı", midterm, { midterm = it }, course.grade?.midterm)
                ScoreInput("Final puanı", finalExam, { finalExam = it }, course.grade?.finalExam)
                ScoreInput("Büt puanı", makeup, { makeup = it }, course.grade?.makeup)
                ScoreInput("Vize ağırlığı", midWeight, { midWeight = it })
                ScoreInput("Final veya büt ağırlığı", finalWeight, { finalWeight = it })
                Text(if (average == null) "Tahmin için eksik puanları ve ağırlıkları girin."
                    else "Ham ortalama ${average.formatted(1)} · Öneri ${policy.suggest(average) ?: "—"}",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { prediction?.let(apply) }, enabled = average != null) { Text("Uygula") } },
        dismissButton = { TextButton(onClick = close) { Text("Vazgeç") } },
    )
}

@Composable
private fun ScoreInput(label: String, value: String, change: (String) -> Unit, actual: Double? = null) {
    OutlinedTextField(
        value, change, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        placeholder = { actual?.let { Text(it.formatted(1)) } },
        isError = value.isNotBlank() && value.asScore() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

private fun String.asScore() = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
