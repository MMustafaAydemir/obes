package com.obes.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface StudentDataDao {
    @Transaction
    @Query("SELECT * FROM student_accounts WHERE id = :accountId")
    fun observeSnapshot(accountId: String): Flow<AccountSnapshot?>

    @Transaction
    @Query("SELECT * FROM student_accounts WHERE id = :accountId")
    suspend fun readSnapshot(accountId: String): AccountSnapshot?

    @Query("SELECT * FROM student_accounts WHERE id = :accountId")
    suspend fun readAccount(accountId: String): StudentAccountEntity?

    @Query("SELECT * FROM announcements WHERE accountId = :accountId")
    suspend fun readAnnouncements(accountId: String): List<AnnouncementEntity>

    @Query("SELECT * FROM announcements WHERE accountId = :accountId AND externalKey = :externalKey")
    suspend fun readAnnouncement(accountId: String, externalKey: String): AnnouncementEntity?

    @Query("UPDATE announcements SET isRead = 1 WHERE accountId = :accountId AND externalKey = :externalKey")
    suspend fun markAnnouncementRead(accountId: String, externalKey: String)

    @Query("UPDATE announcements SET content = :content, linksJson = :linksJson WHERE accountId = :accountId AND externalKey = :externalKey")
    suspend fun storeAnnouncementDetail(accountId: String, externalKey: String, content: String, linksJson: String): Int

    @Query("DELETE FROM announcements WHERE accountId = :accountId")
    suspend fun deleteAnnouncements(accountId: String)

    @Query("DELETE FROM announcements WHERE accountId = :accountId AND externalKey IN (:keys)")
    suspend fun deleteAnnouncementKeys(accountId: String, keys: List<String>)

    @Query("DELETE FROM public_announcement_pages WHERE accountId = :accountId AND (:source IS NULL OR source = :source)")
    suspend fun clearPublicPages(accountId: String, source: String? = null)

    @Upsert suspend fun upsertPublicPage(page: PublicPageEntity)

    @Upsert suspend fun upsertAnnouncements(announcements: List<AnnouncementEntity>)

    @Query("""
        SELECT * FROM enrollments
        WHERE accountId = :accountId AND termKey = :term AND courseCode = :courseCode
    """)
    suspend fun readExamEnrollments(accountId: String, term: String, courseCode: String): List<EnrollmentEntity>

    @Query("SELECT * FROM exams WHERE enrollmentId = :enrollmentId AND examId = :examId")
    suspend fun readExam(enrollmentId: String, examId: String): ExamEntity?

    @Query("UPDATE exams SET classAverage = :classAverage WHERE enrollmentId = :enrollmentId AND examId = :examId")
    suspend fun updateExamAverage(enrollmentId: String, examId: String, classAverage: Double): Int

    @Query("""
        UPDATE exams SET hasDetail = 1, postBackTarget = :target, postBackArgument = :argument
        WHERE enrollmentId = :enrollmentId AND examId IN (:exams)
    """)
    suspend fun updateExamPostBack(enrollmentId: String, exams: List<String>, target: String, argument: String)

    @Query(
        """
        SELECT e.termKey, e.courseCode, e.courseName, e.section, e.localCredits, e.ectsCredits,
               g.letterGrade, t.label AS termLabel
        FROM enrollments e
        JOIN grades g ON g.enrollmentId = e.id
        LEFT JOIN academic_terms t ON t.accountId = e.accountId AND t.termKey = e.termKey
        WHERE e.accountId = :accountId AND g.letterGrade IS NOT NULL
        """,
    )
    suspend fun readAverageInputs(accountId: String): List<AverageInput>

    @Query("UPDATE student_accounts SET gradeFingerprint = :fingerprint, localAveragesJson = :json WHERE id = :accountId")
    suspend fun writeLocalAverages(accountId: String, fingerprint: String, json: String)

    @Query("DELETE FROM enrollments WHERE accountId = :accountId")
    suspend fun deleteEnrollments(accountId: String)

    @Query("DELETE FROM academic_terms WHERE accountId = :accountId")
    suspend fun deleteTerms(accountId: String)

    @Query("DELETE FROM schedule_slots WHERE enrollmentId IN (SELECT id FROM enrollments WHERE accountId = :accountId AND termKey = :term)")
    suspend fun deleteSchedule(accountId: String, term: String)

    @Query("DELETE FROM attendance WHERE enrollmentId IN (SELECT id FROM enrollments WHERE accountId = :accountId AND termKey IN (:terms))")
    suspend fun deleteAttendance(accountId: String, terms: Set<String>)

    @Upsert suspend fun upsertTerms(terms: List<AcademicTermEntity>)
    @Query("SELECT * FROM student_accounts WHERE id = :accountId")
    fun observeAccount(accountId: String): Flow<StudentAccountEntity?>

    @Query("SELECT * FROM enrollments WHERE accountId = :accountId ORDER BY termKey, courseCode")
    fun observeEnrollments(accountId: String): Flow<List<EnrollmentEntity>>

    @Query(
        """
        SELECT grades.* FROM grades
        JOIN enrollments ON enrollmentId = enrollments.id
        WHERE accountId = :accountId
        ORDER BY termKey, courseCode
        """,
    )
    fun observeGrades(accountId: String): Flow<List<GradeEntity>>

    @Query(
        """
        SELECT schedule_slots.* FROM schedule_slots
        JOIN enrollments ON enrollmentId = enrollments.id
        WHERE accountId = :accountId AND termKey = :termKey
        ORDER BY dayOfWeek, startMinuteOfDay
        """,
    )
    fun observeSchedule(accountId: String, termKey: String): Flow<List<ScheduleSlotEntity>>

    @Query(
        """
        SELECT attendance.* FROM attendance
        JOIN enrollments ON enrollmentId = enrollments.id
        WHERE accountId = :accountId AND termKey = :termKey
        ORDER BY courseCode, component
        """,
    )
    fun observeAttendance(accountId: String, termKey: String): Flow<List<AttendanceEntity>>

    @Upsert suspend fun upsertAccount(account: StudentAccountEntity)
    @Upsert suspend fun upsertEnrollments(enrollments: List<EnrollmentEntity>)
    @Upsert suspend fun upsertGrades(grades: List<GradeEntity>)
    @Upsert suspend fun upsertExams(exams: List<ExamEntity>)
    @Upsert suspend fun upsertSchedule(slots: List<ScheduleSlotEntity>)
    @Upsert suspend fun upsertAttendance(attendance: List<AttendanceEntity>)
}

data class AverageInput(
    val termKey: String,
    val courseCode: String,
    val courseName: String,
    val section: String?,
    val localCredits: Double?,
    val ectsCredits: Double?,
    val letterGrade: String,
    val termLabel: String?,
)
