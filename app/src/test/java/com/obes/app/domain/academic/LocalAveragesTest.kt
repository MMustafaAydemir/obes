package com.obes.app.domain.academic

import com.obes.app.data.samsunProfile
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LocalAveragesTest {
    private val calculator = GpaCalculator(samsunProfile().grading)
    // The opaque term keys deliberately sort in the wrong order.
    private val labels = linkedMapOf("active" to "2026-2027 Güz", "z-fall" to "2025-2026 Güz",
        "a-spring" to "2025-2026 Bahar", "summer" to "2025–2026 Yaz")

    @Test
    fun `fall and spring have separate means and the ungraded new year stays empty`() {
        val courses = listOf(
            course("z-fall", "A", "AA", 3.0, 5.0),
            course("z-fall", "B", "CC", 1.0, 5.0),
            course("a-spring", "C", "BB", 2.0, 4.0),
            course("active", "D", null, 12.0, 20.0).copy(grade = PublishedGrade(midterm = 66.0)),
        )
        val grades = calculator.finalized(courses, labels)
        val result = grades.calculate(CreditBasis.LOCAL)
        assertEquals(3.5, result.terms.getValue("z-fall").value)
        assertEquals(3.0, result.terms.getValue("a-spring").value)
        assertEquals(20.0 / 6, result.years.getValue("2025-2026").value)
        assertEquals(20.0 / 6, result.overall.value)
        assertNull(result.terms.getValue("active").value)
        assertNull(result.years.getValue("2026-2027").value)
        assertEquals(grades.fingerprint(), calculator.finalized(courses.reversed(), labels).fingerprint())
    }

    @Test
    fun `retakes use the newest valid grade in the matching year and overall and preserve term history`() {
        val courses = listOf(
            course("active", "SMP101", "BB"),
            course("summer", "  smp 101 ", "DD"),
            course("z-fall", "SMP101", "FF"),
            course("a-spring", "SMP101", "MU"),
        )
        val result = calculator.finalized(courses, labels).calculate(CreditBasis.LOCAL)
        assertEquals(0.0, result.terms.getValue("z-fall").value)
        assertEquals(1.0, result.years.getValue("2025-2026").value)
        assertEquals(3.0, result.years.getValue("2026-2027").value)
        assertEquals(3.0, result.overall.value)
        assertEquals(3.0, result.overall.credits)
    }

    @Test
    fun `retakes can match a missing code by normalized name without merging distinct known codes`() {
        val courses = listOf(
            course("z-fall", "SMP101", "FF").copy(name = "  Sample\u00a0 Course "),
            course("active", "", "BB").copy(name = "sample course"),
        )
        assertEquals(3.0, calculator.finalized(courses, labels).calculate(CreditBasis.LOCAL).overall.value)
        val other = course("a-spring", "SMP201", "AA").copy(name = "Sample Course")
        assertEquals(7.0 / 3, calculator.finalized(courses + other, labels).calculate(CreditBasis.LOCAL).overall.value)
    }

    @Test
    fun `exempt and pending grades and nonpositive or missing weights are excluded`() {
        val courses = listOf("MU", "G", "YT", "", "-", "—", "ZZ").mapIndexed { i, letter ->
            course("z-fall", "X$i", letter, 30.0, 30.0)
        } + listOf(
            course("z-fall", "ZERO", "AA", 0.0, -1.0),
            course("z-fall", "MISSING", "AA", null, Double.NaN),
            course("z-fall", "VALID", "DZ", 2.0, 4.0),
        )
        for (basis in CreditBasis.entries) {
            val result = calculator.finalized(courses, labels).calculate(basis)
            assertEquals(0.0, result.overall.value)
            assertEquals(setOf(courses[7].id, courses[8].id), result.overall.missingCredits)
            val none = calculator.finalized(courses.dropLast(1), labels).calculate(basis)
            assertNull(none.overall.value)
            assertNull(none.terms.getValue("z-fall").value)
            assertNull(none.years.getValue("2025-2026").value)
        }
    }

    @Test
    fun `local credits and ECTS produce independent term year and overall results`() {
        val courses = listOf(
            course("z-fall", "A", "AA", 3.0, 2.0),
            course("z-fall", "B", "CC", 1.0, 6.0),
            course("a-spring", "C", "BB", 3.0, 6.0),
            course("active", "D", "AA", 1.0, 2.0),
        )
        val grades = calculator.finalized(courses, labels)
        val local = grades.calculate(CreditBasis.LOCAL)
        val ects = grades.calculate(CreditBasis.ECTS)
        assertEquals(3.5, local.terms.getValue("z-fall").value)
        assertEquals(2.5, ects.terms.getValue("z-fall").value)
        assertEquals(23.0 / 7, local.years.getValue("2025-2026").value)
        assertEquals(38.0 / 14, ects.years.getValue("2025-2026").value)
        assertEquals(27.0 / 8, local.overall.value)
        assertEquals(46.0 / 16, ects.overall.value)
    }

    private fun course(term: String, code: String, letter: String?, local: Double? = 3.0, ects: Double? = 5.0) =
        Course(CourseId(term, code, "1"), code, local, ects, PublishedGrade(letter = letter))
}
