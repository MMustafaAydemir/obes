package com.obes.app.data.proliz

import com.obes.app.data.fixture
import com.obes.app.data.samsunProfile
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProlizParserTest {
    private val pages = samsunProfile().pages

    @Test
    fun `grades retain real midterms and distinguish missing scores`() {
        val result = GradeParser(pages.getValue("grades")).parse(fixture("not_listesi"))
        assertEquals(ProlizTerm("20261", "2026-2027 Güz"), result.term)
        assertEquals(8, result.items.size)
        val english = result.items.single { it.courseCode == "DEMO103" }
        assertEquals(74.0, english.midterm)
        assertNull(english.finalExam)
        assertNull(english.letterGrade)
        val math = result.items.single { it.courseCode == "DEMO101" }
        assertNull(math.midterm)
        assertEquals("Sonuçlandırılmadı", math.result)
    }

    @Test
    fun `schedule reads one responsive layout and pairs courses with their day and time`() {
        val result = ScheduleParser(pages.getValue("schedule")).parse(fixture("ders_programi"))
        assertEquals("20261", result.term.key)
        assertEquals(24, result.items.size)
        val slot = result.items.single { it.day == DayOfWeek.THURSDAY && it.startsAt == LocalTime.of(8, 30) }
        assertEquals(LocalTime.of(9, 15), slot.endsAt)
        assertEquals("DEMO106", slot.courseCode)
        assertEquals("1", slot.section)
        assertEquals("Örnek Derslik 6", slot.classroom)
        assertFalse(slot.instructor.isNullOrBlank())
    }

    @Test
    fun `attendance keeps unrecorded hours distinct from zero and reads limits from the tooltip`() {
        val result = AttendanceParser(pages.getValue("attendance")).parse(fixture("devamsizlik"))
        assertEquals("20261", result.term.key)
        assertEquals(8, result.items.size)
        val math = result.items.single { it.courseCode == "DEMO101" }
        assertNull(math.theory.absentHours)
        assertNull(math.practice.absentHours)
        val english = result.items.single { it.courseCode == "DEMO103" }
        assertEquals(ProlizAttendanceHours(0.0, 0.0, false, 0.0, 20.0), english.practice)
        val design = result.items.single { it.courseCode == "DEMO104" }
        assertEquals(ProlizAttendanceHours(11.0, 9.0, true, 30.0, 30.0), design.theory)
        assertEquals(ProlizAttendanceHours(7.0, 4.0, true, 20.0, 20.0), design.practice)
        assertTrue(design.failedForAttendance)
    }

    @Test
    fun `a missing grade table surfaces a format error instead of an empty snapshot`() {
        val parser = GradeParser(pages.getValue("grades"))
        assertThrows(ProlizFormatException::class.java) { parser.parse(fixture("login")) }
    }
}
