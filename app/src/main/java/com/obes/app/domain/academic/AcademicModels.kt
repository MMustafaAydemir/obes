package com.obes.app.domain.academic

import java.time.DayOfWeek
import java.time.LocalTime

data class CourseId(val term: String, val code: String, val section: String, val nameKey: String = "") {
    companion object {
        internal fun from(term: String, code: String, section: String, name: String): CourseId =
            CourseId(term, code, section, if (code.isBlank()) name.normalizedCourseName() else "")
    }
}

data class PublishedGrade(
    val midterm: Double? = null,
    val finalExam: Double? = null,
    val makeup: Double? = null,
    val letter: String? = null,
    val average: Double? = null,
)

data class PublishedExam(
    val id: String,
    val label: String,
    val score: Double? = null,
    val weightPercent: Double? = null,
    val classAverage: Double? = null,
    val hasDetail: Boolean = false,
    val postBack: ExamPostBack? = null,
) {
    companion object {
        const val MIDTERM = "midterm"
        const val FINAL = "final"
        const val MAKEUP = "makeup"
        const val EXCUSED_MAKEUP = "mazeret"
    }
}

@ConsistentCopyVisibility
data class ExamPostBack internal constructor(val target: String, val argument: String) {
    override fun toString() = "ExamPostBack(redacted)"
}

data class Course(
    val id: CourseId,
    val name: String,
    val localCredits: Double? = null,
    val ects: Double? = null,
    val grade: PublishedGrade? = null,
    val gradeUpdatedAt: Long? = null,
    val exams: List<PublishedExam> = emptyList(),
)

data class ClassSlot(
    val course: CourseId,
    val day: DayOfWeek,
    val start: LocalTime,
    val end: LocalTime,
    val room: String?,
    val instructor: String?,
)

enum class AttendanceComponent { THEORY, PRACTICE }

data class AttendanceRecord(
    val course: CourseId,
    val component: AttendanceComponent,
    val absentHours: Double?,
    val allowedHours: Double?,
    val totalHours: Double?,
    val allowedPercent: Double? = null,
    val markedOverLimit: Boolean = false,
    val failed: Boolean = false,
)

data class AcademicSnapshot(
    val courses: List<Course> = emptyList(),
    val schedule: List<ClassSlot> = emptyList(),
    val attendance: List<AttendanceRecord> = emptyList(),
    val termLabels: Map<String, String> = emptyMap(),
    val scheduleTerm: String? = null,
    val attendanceTerms: Set<String> = emptySet(),
    val gradesOnly: Boolean = false,
    val officialAgno: Double? = null,
    val officialTermAverages: Map<String, Double> = emptyMap(),
)

data class GradeChange(
    val course: CourseId,
    val before: PublishedGrade?,
    val after: PublishedGrade,
    val kind: GradeChangeKind,
)

enum class GradeChangeKind { PUBLISHED, UPDATED }

object GradeDiff {
    fun compare(before: List<Course>, after: List<Course>): List<GradeChange> {
        val existing = before.associate { it.id to it.grade }
        return after.mapNotNull { course ->
            val previous = existing[course.id]
            val current = course.grade ?: return@mapNotNull null
            val fields = current.values()
            val oldFields = previous?.values().orEmpty()
            if (fields.indices.none { fields[it] != null && fields[it] != oldFields.getOrNull(it) }) {
                return@mapNotNull null
            }
            val kind = if (oldFields.any { it != null }) GradeChangeKind.UPDATED else GradeChangeKind.PUBLISHED
            GradeChange(course.id, previous, current, kind)
        }
    }

    private fun PublishedGrade.values(): List<Any?> =
        listOf(midterm, finalExam, makeup, letter?.trim()?.uppercase()?.takeIf(String::isNotEmpty), average)
}
