package com.obes.app.data.academic

import androidx.room.withTransaction
import com.obes.app.data.local.*
import com.obes.app.domain.academic.*
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class RoomAcademicCache @Inject constructor(private val database: ObesDatabase) : AcademicCache {
    private val dao = database.studentDataDao()

    override fun observe(account: StudyAccount): Flow<CachedAcademics> =
        dao.observeSnapshot(account.key).map { it?.validated(account)?.toDomain() ?: CachedAcademics() }

    override suspend fun status(account: StudyAccount): SyncStatus =
        dao.readAccount(account.key)?.validated(account)?.toStatus() ?: SyncStatus()

    override suspend fun setSession(account: StudyAccount.Real, session: SessionStatus) {
        database.withTransaction { dao.upsertAccount(readOrCreate(account).copy(sessionStatus = session.name)) }
    }

    override suspend fun clear(account: StudyAccount) {
        database.withTransaction {
            val previous = dao.readAccount(account.key)?.validated(account) ?: return@withTransaction
            dao.deleteEnrollments(account.key)
            dao.deleteTerms(account.key)
            dao.upsertAccount(previous.copy(lastSyncedAtEpochMillis = null, scheduleTerm = null, cumulativeGpa = null))
        }
    }

    override suspend fun reserveManual(account: StudyAccount.Real, now: Long, retryAt: Long): Long =
        database.withTransaction {
            val stored = readOrCreate(account)
            val remaining = stored.toStatus().remainingCooldown(now)
            if (remaining == 0L) dao.upsertAccount(stored.copy(manualRetryAt = retryAt))
            remaining
        }

    override suspend fun commit(account: StudyAccount, snapshot: AcademicSnapshot, now: Long): List<GradeChange> =
        database.withTransaction {
            val previous = dao.readSnapshot(account.key)?.validated(account)
            val oldAccount = previous?.account ?: readOrCreate(account)
            val updated = oldAccount.copy(
                lastSyncedAtEpochMillis = if (snapshot.gradesOnly) oldAccount.lastSyncedAtEpochMillis else now,
                sessionStatus = if (account is StudyAccount.Real) SessionStatus.ACTIVE.name else oldAccount.sessionStatus,
                scheduleTerm = snapshot.scheduleTerm ?: oldAccount.scheduleTerm,
            )
            dao.upsertAccount(updated)
            dao.upsertTerms(snapshot.termLabels.map { (key, label) -> AcademicTermEntity(account.key, key, label) })
            val oldCourses = previous?.enrollments.orEmpty().associateBy { it.enrollment.courseId() }
            val newCourses = snapshot.courses.associateBy(Course::id)
            val incomingSections = newCourses.keys.groupBy { it.copy(section = "") }
            val enrollmentIds = oldCourses.mapValues { (_, row) -> row.enrollment.id }.toMutableMap()
            val enrollments = newCourses.values.map { course ->
                val unsectioned = course.id.copy(section = "")
                val old = (oldCourses[course.id] ?: oldCourses[unsectioned]?.takeIf {
                    incomingSections[unsectioned]?.singleOrNull() == course.id
                })?.enrollment
                val courseKey = tuple(course.id.code, course.id.section)
                val id = old?.id ?: tuple(account.key, course.id.term, courseKey)
                enrollmentIds[course.id] = id
                EnrollmentEntity(
                    id, account.key, course.id.term, old?.courseKey ?: courseKey, course.id.code, course.name,
                    course.localCredits ?: old?.localCredits, course.ects ?: old?.ectsCredits, course.id.section,
                )
            }
            dao.upsertEnrollments(enrollments)
            val priorGrades = previous?.toDomain()?.data?.courses.orEmpty().map { course ->
                val migrated = incomingSections[course.id]?.singleOrNull()
                if (course.id.section.isEmpty() && migrated != null) course.copy(id = migrated) else course
            }.associateBy(Course::id)
            val changes = GradeDiff.compare(priorGrades.values.toList(), newCourses.values.toList())
            val changedIds = changes.mapTo(hashSetOf(), GradeChange::course)
            dao.upsertGrades(newCourses.values.mapNotNull { course ->
                course.grade?.let {
                    val timestamp = if (course.id in changedIds) now else priorGrades[course.id]?.gradeUpdatedAt
                    GradeEntity(
                        enrollmentIds.getValue(course.id), it.midterm, it.finalExam, it.makeup, it.letter, it.average,
                        timestamp,
                    )
                }
            })
            snapshot.scheduleTerm?.let { term ->
                dao.deleteSchedule(account.key, term)
                dao.upsertSchedule(snapshot.schedule.map {
                    ScheduleSlotEntity(
                        enrollmentIds.getValue(it.course), it.day.value, it.start.toMinute(), it.end.toMinute(),
                        it.room, it.instructor,
                    )
                })
            }
            if (snapshot.attendanceTerms.isNotEmpty()) {
                dao.deleteAttendance(account.key, snapshot.attendanceTerms)
                dao.upsertAttendance(snapshot.attendance.map {
                    AttendanceEntity(
                        enrollmentIds.getValue(it.course), it.component.name, it.absentHours ?: 0.0, it.allowedHours,
                        it.absentHours != null, it.totalHours, it.allowedPercent, it.markedOverLimit, it.failed,
                    )
                })
            }
            changes
        }

    private suspend fun readOrCreate(account: StudyAccount): StudentAccountEntity =
        dao.readAccount(account.key)?.validated(account)
            ?: StudentAccountEntity(account.key, account.profileId, account is StudyAccount.Demo)
}

private val StudyAccount.key: String
    get() = when (this) {
        is StudyAccount.Demo -> "demo:$profileId"
        is StudyAccount.Real -> localId
    }

private fun StudentAccountEntity.validated(scope: StudyAccount): StudentAccountEntity {
    check(universityProfileId == scope.profileId && isDemo == (scope is StudyAccount.Demo))
    return this
}

private fun AccountSnapshot.validated(scope: StudyAccount): AccountSnapshot {
    account.validated(scope)
    return this
}

private fun StudentAccountEntity.toStatus(): SyncStatus =
    SyncStatus(lastSyncedAtEpochMillis, SessionStatus.valueOf(sessionStatus), manualRetryAt)

private fun AccountSnapshot.toDomain(): CachedAcademics {
    val courses = enrollments.map { row ->
        val entity = row.enrollment
        Course(
            entity.courseId(), entity.courseName, entity.localCredits, entity.ectsCredits,
            row.grade?.let { PublishedGrade(it.midterm, it.finalExam, it.makeup, it.letterGrade, it.average) },
            row.grade?.updatedAtEpochMillis,
        )
    }
    val scheduleTerm = account.scheduleTerm ?: enrollments.asSequence()
        .filter { it.slots.isNotEmpty() }.map { it.enrollment.termKey }.maxOrNull()
    val schedule = enrollments.filter { it.enrollment.termKey == scheduleTerm }.flatMap { row ->
        row.slots.map {
            ClassSlot(
                row.enrollment.courseId(), DayOfWeek.of(it.dayOfWeek), time(it.startMinuteOfDay),
                time(it.endMinuteOfDay), it.classroom, it.instructor,
            )
        }
    }.sortedWith(compareBy(ClassSlot::day, ClassSlot::start))
    val attendance = enrollments.flatMap { row ->
        row.attendance.map {
            AttendanceRecord(
                row.enrollment.courseId(), AttendanceComponent.valueOf(it.component.uppercase()),
                it.absentHours.takeIf { _ -> it.hasRecordedHours }, it.allowedHours, it.totalHours, it.allowedPercent,
                it.markedOverLimit, it.failed,
            )
        }
    }
    return CachedAcademics(
        AcademicSnapshot(
            courses, schedule, attendance, terms.associate { it.termKey to it.label },
            scheduleTerm, attendance.map { it.course.term }.toSet(),
        ),
        account.toStatus(),
    )
}

private fun EnrollmentEntity.courseId() = CourseId(termKey, courseCode, section.orEmpty())
private fun tuple(vararg parts: String) = parts.joinToString("") { "${it.length}:$it" }
private fun LocalTime.toMinute() = hour * 60 + minute
private fun time(minutes: Int) = LocalTime.of(minutes / 60, minutes % 60)
