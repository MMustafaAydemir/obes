package com.obes.app.ui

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.obes.app.domain.academic.*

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
    var editor by remember { mutableStateOf<CourseId?>(null) }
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
                    Metric("Dönem Ortalaması", averages.terms[state.term].formatted(), Modifier.weight(1f))
                    Metric("Yıl Ortalaması", averages.years[state.termYear].formatted(), Modifier.weight(1f), state.termYear)
                }
                Metric("Genel Ortalama (AGNO)", averages.overall.formatted())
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GradeValue("Vize", course.grade?.midterm.formatted(1), Modifier.weight(1f))
                    GradeValue("Final", course.grade?.finalExam.formatted(1), Modifier.weight(1f))
                    GradeValue("Büt", course.grade?.makeup.formatted(1), Modifier.weight(1f))
                    GradeValue("Harf", course.grade?.letter ?: "—", Modifier.weight(1f))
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
}

@Composable
private fun GradeValue(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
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
