package com.obes.app.domain.academic

enum class AttendanceRisk { SAFE, WARNING, CRITICAL, FAILED_DZ }

data class AttendanceProgress(
    val absentPercent: Double?,
    val remainingHours: Double?,
    val risk: AttendanceRisk,
)

data class CourseAttendance(
    val course: CourseId,
    val components: Map<AttendanceComponent, AttendanceProgress>,
    val risk: AttendanceRisk,
)

object AttendanceCalculator {
    fun calculate(records: List<AttendanceRecord>): List<CourseAttendance> =
        records.groupBy(AttendanceRecord::course).map { (course, components) ->
            val progress = components.associate { it.component to progress(it) }
            CourseAttendance(course, progress, progress.values.maxOf { it.risk })
        }

    fun progress(record: AttendanceRecord): AttendanceProgress {
        val absent = record.absentHours
        val total = record.totalHours?.takeIf { it > 0.0 }
        val limit = record.allowedHours ?: total?.let { hours -> record.allowedPercent?.let { hours * it / 100 } }
        val used = if (absent != null && limit != null && limit > 0) absent / limit else null
        val risk = when {
            record.failed || (absent != null && limit != null && absent > limit) -> AttendanceRisk.FAILED_DZ
            record.markedOverLimit || (used != null && used >= 0.9) -> AttendanceRisk.CRITICAL
            used != null && used >= 0.75 -> AttendanceRisk.WARNING
            else -> AttendanceRisk.SAFE
        }
        return AttendanceProgress(
            if (absent != null && total != null) 100 * absent / total else null,
            if (absent != null && limit != null) (limit - absent).coerceAtLeast(0.0) else null,
            risk,
        )
    }
}
