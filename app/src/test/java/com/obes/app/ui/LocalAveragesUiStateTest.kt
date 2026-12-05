package com.obes.app.ui

import com.obes.app.domain.academic.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LocalAveragesUiStateTest {
    @Test
    fun `the active period stays empty while dashboard labels and basis use the stored averages`() {
        val labels = mapOf("fall" to "2025-2026 Güz", "spring" to "2025-2026 Bahar", "active" to "2026-2027 Güz")
        val course = Course(CourseId("active", "EX101", "1"), "Sample", 3.0, 4.0, PublishedGrade(midterm = 70.0))
        val local = AverageValues(3.25, mapOf("fall" to 3.0, "spring" to 3.5), mapOf("2025-2026" to 3.25))
        val ects = AverageValues(3.4, mapOf("fall" to 3.2, "spring" to 3.6), mapOf("2025-2026" to 3.4))
        val snapshot = AcademicSnapshot(courses = listOf(course), termLabels = labels, scheduleTerm = "active")
        val initial = ObesUiState(cached = CachedAcademics(snapshot, averages = LocalAverages(local, ects)))
        assertEquals("active", initial.term)
        assertEquals("2026-2027", initial.termYear)
        assertEquals("—", initial.averages.terms[initial.term].formatted())
        assertEquals("—", initial.averages.years[initial.termYear].formatted())
        assertEquals("spring", initial.latestGradedTerm)
        assertEquals("2025-2026", initial.latestGradedYear)
        assertEquals(3.25, initial.averages.overall)
        val ectsState = initial.copy(controls = initial.controls.copy(basis = CreditBasis.ECTS, term = "spring"))
        assertEquals(3.4, ectsState.averages.overall)
        assertEquals(3.6, ectsState.averages.terms[ectsState.term])
        assertEquals(3.4, ectsState.averages.years[ectsState.termYear])
    }
}
