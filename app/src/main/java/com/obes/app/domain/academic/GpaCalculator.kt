package com.obes.app.domain.academic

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
data class GpaBreakdown(val overall: Gpa, val terms: Map<String, Gpa>)
data class PredictedGrade(val letter: String, val rawAverage: Double? = null)
data class GpaSimulation(
    val actual: GpaBreakdown,
    val projected: GpaBreakdown,
    val predictions: Map<CourseId, PredictedGrade>,
)

class GpaCalculator(private val policy: GradingPolicy) {
    fun simulate(
        courses: List<Course>,
        state: SimulationState = SimulationState(),
        basis: CreditBasis = CreditBasis.LOCAL,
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
        return GpaSimulation(breakdown(courses, emptyMap(), basis), breakdown(courses, predictions, basis), predictions)
    }

    private fun breakdown(
        courses: List<Course>,
        predictions: Map<CourseId, PredictedGrade>,
        basis: CreditBasis,
    ): GpaBreakdown {
        val ranked = courses.sortedWith(compareBy<Course>({ it.id.term.toLongOrNull() }, { it.id.term }))
        val scored = ranked.mapNotNull { course ->
            val letter = predictions[course.id]?.letter ?: course.grade?.letter
            policy.points(letter)?.let { course to it }
        }
        val latest = scored.associateBy { (course) -> course.id.code.trim().uppercase() }.values
        val byTerm = scored.groupBy { (course) -> course.id.term }
        return GpaBreakdown(
            weighted(latest, basis),
            ranked.map { it.id.term }.distinct().associateWith { weighted(byTerm[it].orEmpty(), basis) },
        )
    }

    private fun weighted(scored: Collection<Pair<Course, Double>>, basis: CreditBasis): Gpa {
        val missing = mutableSetOf<CourseId>()
        var total = 0.0
        var points = 0.0
        for ((course, coefficient) in scored) {
            val credits = if (basis == CreditBasis.ECTS) course.ects else course.localCredits
            if (credits == null || !credits.isFinite() || credits < 0) {
                missing += course.id
                continue
            }
            total += credits
            points += credits * coefficient
        }
        return Gpa(if (total > 0) points / total else null, total, missing)
    }
}
