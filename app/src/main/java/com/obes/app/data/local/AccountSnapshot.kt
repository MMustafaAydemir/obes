package com.obes.app.data.local

import androidx.room.Embedded
import androidx.room.Relation

data class AccountSnapshot(
    @Embedded val account: StudentAccountEntity,
    @Relation(parentColumn = "id", entityColumn = "accountId")
    val terms: List<AcademicTermEntity>,
    @Relation(entity = EnrollmentEntity::class, parentColumn = "id", entityColumn = "accountId")
    val enrollments: List<EnrollmentSnapshot>,
    @Relation(parentColumn = "id", entityColumn = "accountId")
    val announcements: List<AnnouncementEntity> = emptyList(),
    @Relation(parentColumn = "id", entityColumn = "accountId")
    val publicPages: List<PublicPageEntity> = emptyList(),
)

data class EnrollmentSnapshot(
    @Embedded val enrollment: EnrollmentEntity,
    @Relation(parentColumn = "id", entityColumn = "enrollmentId")
    val grade: GradeEntity?,
    @Relation(parentColumn = "id", entityColumn = "enrollmentId")
    val exams: List<ExamEntity>,
    @Relation(parentColumn = "id", entityColumn = "enrollmentId")
    val slots: List<ScheduleSlotEntity>,
    @Relation(parentColumn = "id", entityColumn = "enrollmentId")
    val attendance: List<AttendanceEntity>,
)
