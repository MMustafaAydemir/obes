package com.obes.app.data.background

import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.ExamReminder
import com.obes.app.domain.profile.LocalPreferences
import java.time.Instant
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ExamReminderTest {
    private val slot = AccountSlot.PRIMARY
    private val real = StudyAccount.Real("fixture", "account")
    private val prefs = LocalPreferences().withAccount(slot, real).withReminder(real, ExamReminder.ONE_HOUR)
    private val exam = ScheduledExam("X", "Example", "Final", LocalDate.of(2027, 1, 10).toEpochDay(), 600, null)
    private val calendar = ExamCalendar("1", "Test", "Europe/Istanbul",
        listOf(exam, exam.copy(code = "Y"), exam.copy(startMinute = null), exam.copy(epochDay = null)), 12)
    private val at = Instant.parse("2027-01-10T07:00:00Z").toEpochMilli()
    private val plan = ReminderPlan(slot, at, 60)

    @Test
    fun `only known times are scheduled using university time with simultaneous exams grouped`() {
        assertEquals(setOf(at), calendar.startTimes())
        assertEquals(at - 3600000, plan.due)
        assertFalse(plan.valid(prefs, calendar, plan.due - 1))
        assertTrue(plan.valid(prefs, calendar, plan.due))
        assertFalse(plan.valid(prefs, calendar, at))
    }

    @Test
    fun `logout cancellation reschedule and demo suppress stale reminders`() {
        assertFalse(plan.valid(prefs, null, plan.due))
        assertFalse(plan.valid(prefs, calendar.copy(exams = listOf(exam.copy(startMinute = 750))), plan.due))
        for (settings in listOf(prefs.withAccount(slot, null), prefs.copy(demoProfile = "fixture"),
            prefs.withReminder(real, ExamReminder.OFF), prefs.withReminder(real, ExamReminder.ONE_DAY),
            prefs.withAccount(slot, real.copy(localId = "replacement")))) {
            assertFalse(plan.valid(settings, calendar, plan.due))
        }
        assertEquals(ExamReminder.OFF, prefs.reminder(AccountSlot.SECONDARY))
    }
}
