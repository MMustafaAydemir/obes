package com.obes.app.ui

import com.obes.app.domain.academic.ScheduledExam
import java.time.LocalDate
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ExamCalendarScreenTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2027, 1, 5)
    private val exam = ScheduledExam("XYZ101", "Örnek", "Final", day.toEpochDay(), 570, null)
    private val start = day.atTime(9, 30).atZone(zone).toInstant()

    @Test fun allFiltersIncludeOnlyMatchingTypesAndLabs() {
        val examples = listOf("Vize", "Final · Lab", "Bütünleme", "Mazeret", "Ara Sınav", "Yarıyıl Sonu")
            .map { exam.copy(exam = it) }
        assertEquals(examples, examples.filter(ExamFilter.ALL::includes))
        assertEquals(listOf(examples[0], examples[4]), examples.filter(ExamFilter.MIDTERM::includes))
        assertEquals(listOf(examples[1], examples[5]), examples.filter(ExamFilter.FINAL::includes))
        assertEquals(examples[2], examples.single(ExamFilter.MAKEUP::includes))
        assertEquals(examples[3], examples.single(ExamFilter.EXCUSED::includes))
    }

    @Test fun countdownUsesCalendarZoneAndMinuteBoundaries() {
        assertEquals("2 gün kaldı", exam.remainingTime(start.minusSeconds(172800), zone))
        assertEquals("Yarın", exam.remainingTime(start.minusSeconds(86400), zone))
        assertEquals("1 sa 30 dk kaldı", exam.remainingTime(start.minusSeconds(5400), zone))
        assertEquals("1 saat kaldı", exam.remainingTime(start.minusSeconds(3600), zone))
        assertEquals("5 dk kaldı", exam.remainingTime(start.minusSeconds(300), zone))
        assertEquals("Şimdi", exam.remainingTime(start, zone))
        assertNull(exam.remainingTime(start.plusSeconds(60), zone))
    }

    @Test fun missingTimeDoesNotInventAStart() {
        val pending = exam.copy(startMinute = null)
        assertEquals("Bugün", pending.remainingTime(start.minusSeconds(9 * 3600), zone))
        assertEquals("Yarın", pending.remainingTime(start.minusSeconds(10 * 3600), zone))
        assertNull(pending.copy(epochDay = null).remainingTime(start, zone))
    }
}
