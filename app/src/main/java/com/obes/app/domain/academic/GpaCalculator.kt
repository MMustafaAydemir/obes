package com.obes.app.domain.academic

import java.security.MessageDigest
import java.text.Normalizer
import kotlinx.serialization.Serializable

@Serializable
data class GradingPolicy(
    val coefficients: Map<String, Double> = mapOf(
        "AA" to 4.0, "BA" to 3.5, "BB" to 3.0, "CB" to 2.5, "CC" to 2.0,
        "DC" to 1.5, "DD" to 1.0, "FD" to 0.5, "FF" to 0.0, "DZ" to 0.0,
    ),
    val excluded: Set<String> = setOf("MU", "G", "YT", "YZ", "M"),
    val thresholds: Map<String, Double> = mapOf(
        "AA" to 90.0, "BA" to 85.0, "BB" to 80.0, "CB" to 75.0, "CC" to 70.0,
        "DC" to 65.0, "DD" to 60.0, "FD" to 50.0, "FF" to 0.0,
    ),
) {
    init {
        require(coefficients.values.all { it in 0.0..4.0 })
        require(thresholds.keys.all { it in coefficients } && thresholds.values.all { it in 0.0..100.0 })
    }

    fun suggest(score: Double): String? =
        thresholds.entries.filter { score >= it.value }.maxByOrNull { it.value }?.key

    fun points(letter: String?): Double? {
        val key = letter?.trim()?.uppercase()
        if (key.isNullOrEmpty() || key in setOf("-", "--", "—")) return null
        return coefficients[key].takeUnless { key in excluded }
    }
}

enum class CreditBasis { ECTS, LOCAL }

sealed interface GradePrediction {
    data class Letter(val value: String) : GradePrediction

    data class Scores(
        val midterm: Double? = null,
        val finalExam: Double? = null,
        val makeup: Double? = null,
        val midtermWeight: Double,
        val finalWeight: Double,
    ) : GradePrediction {
        init {
            require(listOfNotNull(midterm, finalExam, makeup).all { it in 0.0..100.0 })
            require(midtermWeight in 0.0..100.0 && finalWeight in 0.0..100.0)
            require(midtermWeight + finalWeight > 0)
        }

        fun average(actual: PublishedGrade?): Double? {
            val mid = midterm ?: actual?.midterm
            val end = makeup ?: finalExam ?: actual?.makeup ?: actual?.finalExam
            if ((midtermWeight > 0 && mid == null) || (finalWeight > 0 && end == null)) return null
            return ((mid ?: 0.0) * midtermWeight + (end ?: 0.0) * finalWeight) / (midtermWeight + finalWeight)
        }
    }
}

class SimulationState private constructor(val predictions: Map<CourseId, GradePrediction>) {
    constructor() : this(emptyMap())

    fun withPrediction(course: CourseId, prediction: GradePrediction?): SimulationState =
        SimulationState(if (prediction == null) predictions - course else predictions + (course to prediction))
}

data class Gpa(val value: Double?, val credits: Double, val missingCredits: Set<CourseId>)
data class GpaBreakdown(val overall: Gpa, val terms: Map<String, Gpa>, val years: Map<String, Gpa>) {
    internal fun values() = AverageValues(overall.value, terms.mapValues { it.value.value }, years.mapValues { it.value.value })
}

@Serializable
data class AverageValues(
    val overall: Double? = null,
    val terms: Map<String, Double?> = emptyMap(),
    val years: Map<String, Double?> = emptyMap(),
)

@Serializable
data class LocalAverages(val local: AverageValues = AverageValues(), val ects: AverageValues = AverageValues()) {
    operator fun get(basis: CreditBasis): AverageValues = if (basis == CreditBasis.LOCAL) local else ects
}

data class PredictedGrade(val letter: String, val rawAverage: Double? = null)
data class GpaSimulation(val projected: GpaBreakdown, val predictions: Map<CourseId, PredictedGrade>)

class GpaCalculator(private val policy: GradingPolicy) {
    fun simulate(
        courses: List<Course>,
        state: SimulationState,
        basis: CreditBasis = CreditBasis.LOCAL,
        termLabels: Map<String, String> = emptyMap(),
    ): GpaSimulation {
        val predictions = courses.mapNotNull { course ->
            val prediction = when (val input = state.predictions[course.id]) {
                is GradePrediction.Letter -> input.value.trim().uppercase()
                    .takeIf { it in policy.coefficients || it in policy.excluded }?.let { PredictedGrade(it) }
                is GradePrediction.Scores -> input.average(course.grade)?.let { raw ->
                    policy.suggest(raw)?.let { PredictedGrade(it, raw) }
                }
                null -> null
            }
            prediction?.let { course.id to it }
        }.toMap()
        val projected = finalized(courses, termLabels, predictions).calculate(basis)
        return GpaSimulation(projected, predictions)
    }

    internal fun finalized(
        courses: List<Course>,
        termLabels: Map<String, String>,
        predictions: Map<CourseId, PredictedGrade> = emptyMap(),
    ): FinalizedGrades {
        val terms = (termLabels.keys + courses.map { it.id.term }).associateWith { key ->
            AcademicPeriod.parse(key, termLabels[key].orEmpty())
        }
        val finalized = courses.mapNotNull { course ->
            val letter = (predictions[course.id]?.letter ?: course.grade?.letter)?.trim()?.uppercase() ?: return@mapNotNull null
            val coefficient = policy.points(letter) ?: return@mapNotNull null
            FinalizedGrade(
                course.id, terms.getValue(course.id.term), course.name.normalizedCourseName(),
                letter, coefficient, course.localCredits?.takeIf(Double::isFinite), course.ects?.takeIf(Double::isFinite),
            )
        }
        return FinalizedGrades(finalized, terms.values)
    }
}

internal class FinalizedGrades(
    grades: List<FinalizedGrade>,
    private val periods: Collection<AcademicPeriod>,
) {
    val isEmpty: Boolean = grades.isEmpty()

    private val codesByName = grades.filter { it.code.isNotEmpty() }.groupBy(FinalizedGrade::name)
        .mapValues { (_, matches) -> matches.map(FinalizedGrade::code).distinct().singleOrNull() }
    private val ranked = grades.sortedWith(
        compareBy(AcademicPeriod.chronological, FinalizedGrade::period)
            .thenBy(::courseKey).thenBy { it.id.section }.thenBy { it.letter }
            .thenBy { it.localCredits }.thenBy { it.ects },
    )

    @OptIn(ExperimentalStdlibApi::class)
    fun fingerprint(): String {
        val input = buildString {
            append("local-gpa-v1")
            for (grade in ranked) {
                val fields = listOf(grade.id.term, courseKey(grade), grade.id.section, grade.letter,
                    grade.localCredits, grade.ects, grade.coefficient, grade.period.yearStart, grade.period.season)
                for (field in fields) {
                    val value = field?.toString().orEmpty()
                    append(value.length).append(':').append(value)
                }
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(input.encodeToByteArray()).toHexString()
    }

    fun calculate(basis: CreditBasis): GpaBreakdown {
        val byTerm = ranked.groupBy { it.id.term }
        val byYear = ranked.groupBy { it.period.academicYear }
        val years = periods.mapNotNull(AcademicPeriod::academicYear).distinct()
        return GpaBreakdown(
            weighted(ranked.associateBy(::courseKey).values, basis),
            periods.associate { it.key to weighted(byTerm[it.key].orEmpty(), basis) },
            years.associateWith { weighted(byYear[it].orEmpty().associateBy(::courseKey).values, basis) },
        )
    }

    private fun courseKey(grade: FinalizedGrade): String {
        val code = grade.code.ifEmpty { codesByName[grade.name].orEmpty() }
        return if (code.isEmpty()) "name:${grade.name}" else "code:$code"
    }

    private fun weighted(grades: Collection<FinalizedGrade>, basis: CreditBasis): Gpa {
        val missing = mutableSetOf<CourseId>()
        val weights = grades.mapNotNull { grade ->
            val weight = if (basis == CreditBasis.LOCAL) grade.localCredits else grade.ects
            if (weight == null || weight <= 0) {
                missing += grade.id
                null
            } else {
                weight to grade.coefficient
            }
        }
        if (weights.isEmpty()) return Gpa(null, 0.0, missing)
        val total = weights.sumOf { it.first }
        val points = weights.sumOf { (weight, coefficient) -> weight * coefficient }
        if (total.isFinite() && points.isFinite()) return Gpa(points / total, total, missing)
        val scale = weights.maxOf { it.first }
        val scaledTotal = weights.sumOf { it.first / scale }
        val scaledPoints = weights.sumOf { (weight, coefficient) -> (weight / scale) * coefficient }
        return Gpa(scaledPoints / scaledTotal, total.coerceAtMost(Double.MAX_VALUE), missing)
    }
}

internal data class FinalizedGrade(
    val id: CourseId,
    val period: AcademicPeriod,
    val name: String,
    val letter: String,
    val coefficient: Double,
    val localCredits: Double?,
    val ects: Double?,
) {
    val code: String = id.code.normalizedCourseText("").trim()
}

private val courseWhitespace = Regex("""[\s\p{Z}]+""")

internal fun String.normalizedCourseName(): String =
    normalizedCourseText(" ").trim()

private fun String.normalizedCourseText(space: String): String =
    Normalizer.normalize(this, Normalizer.Form.NFKC).replace(courseWhitespace, space).uppercase().replace('İ', 'I')
