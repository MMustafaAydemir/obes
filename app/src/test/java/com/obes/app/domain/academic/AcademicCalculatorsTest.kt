package com.obes.app.domain.academic

import com.obes.app.data.samsunProfile
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AcademicCalculatorsTest {
    private val calculator = GpaCalculator(samsunProfile().grading)

    @Test
    fun `weighted term GPA counts FF and DZ but excludes exempt and missing grades`() {
        val courses = listOf(
            course("20251", "A", "AA", 3.0, 6.0),
            course("20251", "B", "FF", 1.0, 2.0),
            course("20251", "C", "DZ", 2.0, 3.0),
            course("20251", "D", "MU", 20.0, 20.0),
            course("20251", "E", null, 20.0, 20.0),
        )
        val local = calculator.finalized(courses, emptyMap()).calculate(CreditBasis.LOCAL).terms.getValue("20251")
        val ects = calculator.finalized(courses, emptyMap()).calculate(CreditBasis.ECTS).overall
        assertEquals(2.0, local.value)
        assertEquals(6.0, local.credits)
        assertEquals(24.0 / 11, ects.value)
        assertEquals(11.0, ects.credits)
    }

    @Test
    fun `new terms replace only valid repeated grades in overall GPA`() {
        val first = course("20251", "A", "FF")
        val next = course("20252", "A", "BB")
        val missing = course("20261", "A", null)
        val exempt = course("20262", "A", "MU")
        assertEquals(0.0, calculator.finalized(listOf(first), emptyMap()).calculate(CreditBasis.LOCAL).overall.value)
        val result = calculator.finalized(listOf(exempt, missing, first, next), emptyMap()).calculate(CreditBasis.LOCAL)
        assertEquals(3.0, result.overall.value)
        assertEquals(0.0, result.terms.getValue("20251").value)
        assertNull(result.terms.getValue("20261").value)
        assertNull(result.terms.getValue("20262").value)
    }

    @Test
    fun `letter and weighted exams project GPA without modifying courses or earlier state`() {
        val original = course("20251", "A", "FF")
        val repeated = course("20252", "A", null).copy(grade = PublishedGrade(midterm = 60.0))
        val other = course("20252", "B", null)
        val input = listOf(original, repeated, other)
        val base = SimulationState()
        val state = base.withPrediction(repeated.id, GradePrediction.Scores(
            finalExam = 50.0, makeup = 100.0, midtermWeight = 40.0, finalWeight = 60.0,
        )).withPrediction(other.id, GradePrediction.Letter("AA"))
        val result = calculator.simulate(input, state)
        assertEquals(PredictedGrade("BB", 84.0), result.predictions.getValue(repeated.id))
        assertEquals(0.0, calculator.finalized(input, emptyMap()).calculate(CreditBasis.LOCAL).overall.value)
        assertEquals(3.5, result.projected.overall.value)
        assertEquals(3.5, result.projected.terms.getValue("20252").value)
        assertNull(repeated.grade?.letter)
        assertTrue(base.predictions.isEmpty())
        assertFalse(state.withPrediction(other.id, null).predictions.containsKey(other.id))
        assertTrue(state.predictions.containsKey(other.id))
    }

    @Test
    fun `incomplete exam inputs and unavailable ECTS do not invent a zero or a weight`() {
        val course = course("20251", "A", "AA").copy(ects = null)
        val state = SimulationState().withPrediction(course.id, GradePrediction.Scores(
            midterm = 60.0, midtermWeight = 40.0, finalWeight = 60.0,
        ))
        val result = calculator.simulate(listOf(course), state, CreditBasis.ECTS)
        assertTrue(result.predictions.isEmpty())
        assertEquals(setOf(course.id), result.projected.overall.missingCredits)
        assertNull(result.projected.overall.value)
    }

    @Test
    fun `grade diff reports publications and updates by course term and section`() {
        val pending = course("20251", "A", null)
        val previous = course("20251", "B", "CB")
        val nextTerm = course("20252", "B", "CB")
        val same = course("20251", "C", "AA")
        val diff = GradeDiff.compare(
            listOf(pending, previous, same),
            listOf(pending.copy(grade = PublishedGrade(midterm = 70.0)), previous.copy(grade = PublishedGrade(letter = "BB")), same, nextTerm),
        )
        assertEquals(listOf(GradeChangeKind.PUBLISHED, GradeChangeKind.UPDATED, GradeChangeKind.PUBLISHED), diff.map { it.kind })
        assertEquals("CB", diff[1].before?.letter)
        assertEquals("BB", diff[1].after.letter)
        assertTrue(GradeDiff.compare(listOf(same), listOf(same.copy(grade = null))).isEmpty())
    }

    @Test
    fun `attendance evaluates exact limits, percentage fallback and risk boundaries`() {
        val id = CourseId("20251", "A", "1")
        val record = AttendanceRecord(id, AttendanceComponent.THEORY, 2.0, 8.0, 40.0)
        assertEquals(AttendanceProgress(5.0, 6.0, AttendanceRisk.SAFE), AttendanceCalculator.progress(record))
        assertEquals(AttendanceRisk.WARNING, AttendanceCalculator.progress(record.copy(absentHours = 6.0)).risk)
        assertEquals(AttendanceRisk.CRITICAL, AttendanceCalculator.progress(record.copy(absentHours = 8.0)).risk)
        assertEquals(AttendanceRisk.FAILED_DZ, AttendanceCalculator.progress(record.copy(absentHours = 9.0)).risk)
        val percentage = record.copy(absentHours = 7.0, allowedHours = null, allowedPercent = 25.0)
        assertEquals(AttendanceProgress(17.5, 3.0, AttendanceRisk.SAFE), AttendanceCalculator.progress(percentage))
        val unknown = record.copy(absentHours = null, totalHours = null, failed = true, component = AttendanceComponent.PRACTICE)
        assertEquals(AttendanceProgress(null, null, AttendanceRisk.FAILED_DZ), AttendanceCalculator.progress(unknown))
        assertEquals(AttendanceRisk.FAILED_DZ, AttendanceCalculator.calculate(listOf(record, unknown)).single().risk)
    }

    private fun course(term: String, code: String, letter: String?, credits: Double = 3.0, ects: Double = 4.0) =
        Course(CourseId(term, code, "1"), code, credits, ects, PublishedGrade(letter = letter))
}
