package com.obes.app.domain.academic

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.Serializable

@Serializable
data class ScheduledExam(
    val code: String,
    val course: String,
    val exam: String,
    val epochDay: Long?,
    val startMinute: Int?,
    val room: String?,
    val duration: Int? = null,
    val changed: Boolean = false,
    val section: String = "",
) {
    val date get() = epochDay?.let(LocalDate::ofEpochDay)
    val time get() = startMinute?.let { LocalTime.of(it / 60, it % 60) }

    fun startsAt(zone: ZoneId): Long? {
        val day = date ?: return null
        return day.atTime(time ?: return null).atZone(zone).toInstant().toEpochMilli()
    }

    override fun toString() = "ScheduledExam(redacted)"
}

@Serializable
data class ExamCalendar(
    val term: String,
    val label: String,
    val zoneId: String,
    val exams: List<ScheduledExam>,
    val syncedAt: Long,
    val departmentId: String? = null,
    val sources: Map<String, String> = emptyMap(),
    val incomplete: Boolean = false,
    val checkedAt: Long = 0,
    val enrollment: Set<String>? = null,
) {
    val zone get() = ZoneId.of(zoneId)

    override fun toString() = "ExamCalendar(redacted)"
}

internal fun AcademicSnapshot.calendarTerm() = scheduleTerm ?: courses.map { it.id.term }.distinct()
    .map { AcademicPeriod.parse(it, termLabels[it].orEmpty()) }.maxWithOrNull(AcademicPeriod.chronological)?.key

internal fun AcademicSnapshot.enrolled() = calendarTerm().let { term -> courses.filter { it.id.term == term } }

private fun Course.calendarKey() = listOf(id.code, id.section, name).joinToString("\u0000")

internal fun ExamCalendar.activeCourses(data: AcademicSnapshot) =
    data.enrolled().filter { enrollment == null || it.calendarKey() in enrollment }

// Room retains historical enrollments. Only a full sync can replace this roster.
internal fun ExamCalendar.forSnapshot(data: AcademicSnapshot, fullSync: Boolean = false): ExamCalendar {
    val current = data.calendarTerm().orEmpty()
    val label = data.termLabels[current] ?: AcademicPeriod.parse(current, "").fallbackLabel
    val base = if (term == current) this else ExamCalendar(current, label, zoneId, emptyList(), 0, departmentId)
    val courses = if (fullSync) data.enrolled() else base.activeCourses(data)
    val roster = if (fullSync) courses.mapTo(mutableSetOf()) { it.calendarKey() } else base.enrollment
    return base.copy(label = label, enrollment = roster, exams = base.exams.filter { exam ->
        courses.any { it.id.code == exam.code && it.id.section == exam.section && it.name == exam.course }
    })
}
