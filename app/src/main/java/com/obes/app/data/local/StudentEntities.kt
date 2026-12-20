package com.obes.app.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "student_accounts")
data class StudentAccountEntity(
    @PrimaryKey val id: String,
    val universityProfileId: String,
    val isDemo: Boolean,
    val cumulativeGpa: Double? = null,
    val lastSyncedAtEpochMillis: Long? = null,
    @ColumnInfo(defaultValue = "'UNKNOWN'") val sessionStatus: String = "UNKNOWN",
    val manualRetryAt: Long? = null,
    val scheduleTerm: String? = null,
    // Kept for version 4 compatibility. Local averages have their own columns.
    val officialAgno: Double? = null,
    val officialDno: Double? = null,
    val officialTotalCredits: Double? = null,
    val officialSummaryUpdatedAt: Long? = null,
    val gradeFingerprint: String? = null,
    val localAveragesJson: String? = null,
    val lastAnnouncementsSyncAt: Long? = null,
    val examCalendarJson: String? = null,
)

@Entity(
    tableName = "academic_terms",
    primaryKeys = ["accountId", "termKey"],
    foreignKeys = [
        ForeignKey(
            entity = StudentAccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class AcademicTermEntity(
    val accountId: String,
    val termKey: String,
    val label: String,
    val officialDno: Double? = null,
)

@Entity(
    tableName = "enrollments",
    foreignKeys = [
        ForeignKey(
            entity = StudentAccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["accountId", "termKey", "courseKey"], unique = true)],
)
data class EnrollmentEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val termKey: String,
    val courseKey: String,
    val courseCode: String,
    val courseName: String,
    val localCredits: Double?,
    val ectsCredits: Double?,
    val section: String? = null,
)

@Entity(
    tableName = "grades",
    foreignKeys = [
        ForeignKey(
            entity = EnrollmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["enrollmentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class GradeEntity(
    @PrimaryKey val enrollmentId: String,
    val midterm: Double?,
    val finalExam: Double?,
    val makeup: Double?,
    val letterGrade: String?,
    val average: Double? = null,
    val updatedAtEpochMillis: Long? = null,
)

@Entity(
    tableName = "exams",
    primaryKeys = ["enrollmentId", "examId"],
    foreignKeys = [
        ForeignKey(
            entity = EnrollmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["enrollmentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ExamEntity(
    val enrollmentId: String,
    val examId: String,
    val label: String,
    val score: Double?,
    val weightPercent: Double?,
    val classAverage: Double?,
    val hasDetail: Boolean,
    val postBackTarget: String? = null,
    val postBackArgument: String? = null,
)

@Entity(
    tableName = "schedule_slots",
    primaryKeys = ["enrollmentId", "dayOfWeek", "startMinuteOfDay", "endMinuteOfDay"],
    foreignKeys = [
        ForeignKey(
            entity = EnrollmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["enrollmentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ScheduleSlotEntity(
    val enrollmentId: String,
    val dayOfWeek: Int,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val classroom: String?,
    val instructor: String?,
)

@Entity(
    tableName = "attendance",
    primaryKeys = ["enrollmentId", "component"],
    foreignKeys = [
        ForeignKey(
            entity = EnrollmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["enrollmentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class AttendanceEntity(
    val enrollmentId: String,
    val component: String,
    val absentHours: Double,
    val allowedHours: Double?,
    @ColumnInfo(defaultValue = "1") val hasRecordedHours: Boolean = true,
    val totalHours: Double? = null,
    val allowedPercent: Double? = null,
    @ColumnInfo(defaultValue = "0") val markedOverLimit: Boolean = false,
    @ColumnInfo(defaultValue = "0") val failed: Boolean = false,
)
