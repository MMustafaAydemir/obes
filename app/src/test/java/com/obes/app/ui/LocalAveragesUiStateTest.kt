package com.obes.app.ui

import com.obes.app.domain.academic.*
import com.obes.app.data.samsunProfile
import com.obes.app.domain.profile.LocalPreferences
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LocalAveragesUiStateTest {
    @Test
    fun `latest transcript period takes precedence over a newer local estimate and both credit bases`() {
        val profile = samsunProfile()
        val labels = mapOf("fall" to "2023-2024 Güz", "spring" to "2023-2024 Bahar", "active" to "2024-2025 Güz")
        val state = ObesUiState(
            profiles = listOf(profile),
            preferences = LocalPreferences(accountId = "sample", accountProfile = profile.id),
            cached = CachedAcademics(
                data = AcademicSnapshot(termLabels = labels, officialTermAverages = mapOf("spring" to 3.42)),
                averages = LocalAverages(
                    local = AverageValues(terms = mapOf("spring" to 3.62, "active" to 2.85)),
                    ects = AverageValues(terms = mapOf("spring" to 3.47, "active" to 2.95)),
                ),
            ),
        )
        assertEquals("spring", state.latestGradedTerm)
        assertEquals(3.42, state.termAverage("spring"))
        assertEquals("Resmî transkript", state.termAverageSource("spring"))
        assertEquals(3.42, state.copy(controls = state.controls.copy(basis = CreditBasis.ECTS)).termAverage("spring"))
        assertEquals(2.85, state.termAverage("active"))
        assertEquals("OBES hesabı", state.termAverageSource("active"))
    }

    @Test
    fun `an official cumulative value represents the finished year only when all grades belong to it`() {
        val profile = samsunProfile()
        val labels = mapOf("fall" to "2025-2026 Güz", "spring" to "2025-2026 Bahar", "current" to "2026-2027 Güz")
        fun course(term: String, letter: String?) =
            Course(CourseId(term, "EX01", "1"), "Sample", grade = PublishedGrade(letter = letter))
        val data = AcademicSnapshot(
            courses = listOf(course("fall", "BB"), course("spring", "AA"), course("current", null)),
            termLabels = labels, scheduleTerm = "current", officialAgno = 3.54,
        )
        val state = ObesUiState(
            profiles = listOf(profile),
            preferences = LocalPreferences(accountId = "sample", accountProfile = profile.id),
            cached = CachedAcademics(data, averages = LocalAverages(local = AverageValues(years = mapOf("2025-2026" to 3.61)))),
        )
        val year = "2025-2026"
        assertEquals(year, state.officialAgnoAcademicYear)
        assertEquals(3.54, state.yearAverage(year))
        assertEquals(year, state.latestGradedYear)
        assertNull(state.yearAverage("2026-2027"))

        fun withGradeIn(term: String) = state.copy(cached = state.cached.copy(
            data = data.copy(courses = data.courses + course(term, "BB")),
        ))
        for (otherYear in listOf("current", "20241", "unknown")) {
            assertNull(withGradeIn(otherYear).officialAgnoAcademicYear)
            assertEquals(3.61, withGradeIn(otherYear).yearAverage(year))
        }
        val stillInYear = state.copy(cached = state.cached.copy(data = data.copy(scheduleTerm = "spring")))
        assertNull(stillInYear.officialAgnoAcademicYear)
    }

    @Test
    fun `official AGNO is independent of the selected local simulation weight`() {
        val profile = samsunProfile()
        val state = ObesUiState(
            profiles = listOf(profile),
            preferences = LocalPreferences(accountId = "sample", accountProfile = profile.id),
            cached = CachedAcademics(
                data = AcademicSnapshot(officialAgno = 3.42),
                averages = LocalAverages(local = AverageValues(3.60), ects = AverageValues(3.52)),
            ),
        )
        assertEquals(3.42, state.displayAgno)
        assertEquals(3.42, state.copy(controls = state.controls.copy(basis = CreditBasis.ECTS)).displayAgno)
        assertEquals(3.60, state.averages.overall)
        assertNull(state.copy(cached = state.cached.copy(data = AcademicSnapshot())).displayAgno)
    }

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
