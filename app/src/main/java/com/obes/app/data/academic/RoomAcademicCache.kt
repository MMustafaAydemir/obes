package com.obes.app.data.academic

import androidx.room.withTransaction
import com.obes.app.data.local.*
import com.obes.app.data.proliz.AnnouncementText
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.data.remote.reportSyncDiagnostic
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.UniversityProfiles
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.Json

internal class RoomAcademicCache @Inject constructor(
    private val database: ObesDatabase,
    private val profiles: UniversityProfiles,
) : AcademicCache {
    private val dao = database.studentDataDao()

    override fun observe(account: StudyAccount): Flow<CachedAcademics> =
        dao.observeSnapshot(account.key).map { it?.validated(account)?.toDomain() ?: CachedAcademics() }
            .onStart { initializeAverages(account) }

    override suspend fun status(account: StudyAccount): SyncStatus =
        dao.readAccount(account.key)?.validated(account)?.toStatus() ?: SyncStatus()

    override suspend fun writePublicPage(account: StudyAccount, source: AnnouncementSourceType, departmentId: String?,
        page: Int, data: PublicPage, syncedAt: Long) {
        database.withTransaction {
            if (dao.readAccount(account.key) == null) dao.upsertAccount(readOrCreate(account))
            if (page == 1) dao.clearPublicPages(account.key, source.name)
            dao.upsertPublicPage(PublicPageEntity(account.key, source.name, departmentId, page,
                Json.encodeToString(data.items), data.nextUrl, syncedAt))
        }
    }

    override suspend fun writeCalendar(account: StudyAccount, calendar: ExamCalendar) {
        val encoded = Json.encodeToString(calendar)
        database.withTransaction {
            val previous = readOrCreate(account)
            val oldId = previous.examCalendarJson?.let { Json.decodeFromString<ExamCalendar>(it).departmentId }
            if (oldId != calendar.departmentId) dao.clearPublicPages(account.key, AnnouncementSourceType.DEPARTMENT.name)
            dao.upsertAccount(previous.copy(examCalendarJson = encoded))
        }
    }

    override suspend fun writeAnnouncements(account: StudyAccount, items: List<Announcement>, syncedAt: Long, emptyNotice: Regex?) =
        database.withTransaction {
            val previous = readOrCreate(account)
            val (placeholders, existing) = dao.readAnnouncements(account.key).partition {
                it.externalKey.startsWith("fallback:") && it.publishedAtText == null && it.summary == null &&
                    it.content == null && !it.hasDetail && emptyNotice?.matches(it.title) == true
            }
            val byId = existing.associateBy(AnnouncementEntity::externalKey)
            val byMatch = existing.groupBy(AnnouncementEntity::matchKey)
            val keysInFeed = items.groupingBy(Announcement::matchKey).eachCount()
            val idsInFeed = items.mapTo(hashSetOf(), Announcement::externalKey)
            dao.upsertAccount(previous.copy(lastAnnouncementsSyncAt = syncedAt))
            if (placeholders.isNotEmpty()) dao.deleteAnnouncementKeys(account.key, placeholders.map(AnnouncementEntity::externalKey))
            val updated = items.map { item ->
                val old = byId[item.externalKey] ?: byMatch[item.matchKey]?.singleOrNull()?.takeIf {
                    item.matchKey != null && keysInFeed[item.matchKey] == 1 && it.externalKey !in idsInFeed &&
                        (item.externalKey.startsWith("fallback:") || it.externalKey.startsWith("fallback:"))
                }
                AnnouncementEntity(account.key, old?.externalKey ?: item.externalKey, item.title,
                    item.publishedAtText ?: old?.publishedAtText, item.publishedAtEpochMillis ?: old?.publishedAtEpochMillis,
                    item.sender ?: old?.sender, item.category ?: old?.category, item.summary ?: old?.summary,
                    item.content ?: old?.content, if (item.content != null || old == null) Json.encodeToString(item.links) else old.linksJson,
                    item.hasDetail || old?.hasDetail == true, old?.isRead == true || item.isRead, item.matchKey ?: old?.matchKey)
            }
            if (updated.isNotEmpty()) dao.upsertAnnouncements(updated)
            updated.mapTo(hashSetOf(), AnnouncementEntity::externalKey)
        }

    override suspend fun readAnnouncement(account: StudyAccount, externalKey: String): Announcement? {
        dao.readAccount(account.key)?.validated(account) ?: return null
        return dao.readAnnouncement(account.key, externalKey)?.toAnnouncement()
    }

    override suspend fun markAnnouncementRead(account: StudyAccount, externalKey: String) = database.withTransaction {
        dao.readAccount(account.key)?.validated(account) ?: return@withTransaction
        dao.markAnnouncementRead(account.key, externalKey)
    }

    override suspend fun writeAnnouncementDetail(account: StudyAccount, externalKey: String, detail: AnnouncementText): Boolean =
        database.withTransaction {
            dao.readAccount(account.key)?.validated(account) ?: return@withTransaction false
            dao.storeAnnouncementDetail(account.key, externalKey, detail.content, Json.encodeToString(detail.links)) == 1
        }

    override suspend fun readExam(account: StudyAccount.Real, course: CourseId, examId: String): PublishedExam? {
        val enrollment = examEnrollment(account, course) ?: return null
        return dao.readExam(enrollment.id, examId)?.published()
    }

    override suspend fun writeExamAverage(
        account: StudyAccount.Real, course: CourseId, examId: String, average: Double,
    ): Boolean = database.withTransaction {
        val enrollment = examEnrollment(account, course) ?: return@withTransaction false
        dao.updateExamAverage(enrollment.id, examId, average) == 1
    }

    override suspend fun writeExamPostBack(
        account: StudyAccount.Real, course: CourseId, exams: List<String>, postBack: ExamPostBack,
    ) = database.withTransaction {
        val enrollment = examEnrollment(account, course) ?: return@withTransaction
        dao.updateExamPostBack(enrollment.id, exams, postBack.target, postBack.argument)
    }

    private suspend fun examEnrollment(account: StudyAccount.Real, course: CourseId): EnrollmentEntity? {
        dao.readAccount(account.key)?.validated(account) ?: return null
        return dao.readExamEnrollments(account.key, course.term, course.code).singleOrNull { it.courseId() == course }
    }

    override suspend fun setSession(account: StudyAccount.Real, session: SessionStatus) {
        database.withTransaction { dao.upsertAccount(readOrCreate(account).copy(sessionStatus = session.name)) }
    }

    override suspend fun clear(account: StudyAccount) {
        database.withTransaction {
            val previous = dao.readAccount(account.key)?.validated(account) ?: return@withTransaction
            dao.deleteEnrollments(account.key)
            dao.deleteTerms(account.key)
            dao.clearPublicPages(account.key)
            if (previous.lastAnnouncementsSyncAt != null) dao.deleteAnnouncements(account.key)
            dao.upsertAccount(previous.copy(
                lastSyncedAtEpochMillis = null, scheduleTerm = null, cumulativeGpa = null,
                officialAgno = null, officialDno = null, officialTotalCredits = null, officialSummaryUpdatedAt = null,
                gradeFingerprint = null, localAveragesJson = null, lastAnnouncementsSyncAt = null, examCalendarJson = null,
            ))
        }
    }

    override suspend fun reserveManual(account: StudyAccount.Real, now: Long, retryAt: Long): Long =
        database.withTransaction {
            val stored = readOrCreate(account)
            val remaining = stored.toStatus().remainingCooldown(now)
            if (remaining == 0L) dao.upsertAccount(stored.copy(manualRetryAt = retryAt))
            remaining
        }

    override suspend fun commit(
        account: StudyAccount, snapshot: AcademicSnapshot, now: Long, policy: GradingPolicy,
    ): List<GradeChange> {
        val (changes, diagnostic) = database.withTransaction {
            val previous = dao.readSnapshot(account.key)?.validated(account)
            val oldAccount = previous?.account ?: readOrCreate(account)
            val officialAgno = snapshot.officialAgno?.takeIf { account is StudyAccount.Real && it in 0.0..4.0 }
            val updated = oldAccount.copy(
                examCalendarJson = oldAccount.examCalendarJson?.let { encoded ->
                    if (snapshot.gradesOnly || account is StudyAccount.Demo) encoded
                    else Json.decodeFromString<ExamCalendar>(encoded).takeIf { it.departmentId != null }
                        ?.forSnapshot(snapshot, fullSync = true)?.let { Json.encodeToString(it) }
                },
                lastSyncedAtEpochMillis = if (snapshot.gradesOnly) oldAccount.lastSyncedAtEpochMillis else now,
                sessionStatus = if (account is StudyAccount.Real) SessionStatus.ACTIVE.name else oldAccount.sessionStatus,
                scheduleTerm = snapshot.scheduleTerm ?: oldAccount.scheduleTerm,
                officialAgno = officialAgno ?: oldAccount.officialAgno,
                officialSummaryUpdatedAt = if (officialAgno != null) now else oldAccount.officialSummaryUpdatedAt,
            )
            dao.upsertAccount(updated)
            val previousTerms = previous?.terms.orEmpty().associateBy(AcademicTermEntity::termKey)
            dao.upsertTerms(snapshot.termLabels.map { (key, label) ->
                val dno = snapshot.officialTermAverages[key]?.takeIf { it in 0.0..4.0 }
                AcademicTermEntity(account.key, key, label, if (account is StudyAccount.Real) {
                    dno ?: previousTerms[key]?.officialDno
                } else null)
            })
            val oldCourses = previous?.enrollments.orEmpty().associateBy { it.enrollment.courseId() }
            val oldExams = previous?.enrollments.orEmpty().associate { row ->
                row.enrollment.id to row.exams.associateBy(ExamEntity::examId)
            }
            val newCourses = snapshot.courses.associateBy(Course::id)
            val incomingSections = newCourses.keys.groupBy { it.copy(section = "") }
            val enrollmentIds = oldCourses.mapValues { (_, row) -> row.enrollment.id }.toMutableMap()
            val enrollments = newCourses.values.map { course ->
                val unsectioned = course.id.copy(section = "")
                val old = (oldCourses[course.id] ?: oldCourses[unsectioned]?.takeIf {
                    incomingSections[unsectioned]?.singleOrNull() == course.id
                })?.enrollment
                val courseKey = if (course.id.nameKey.isEmpty()) tuple(course.id.code, course.id.section)
                    else tuple(course.id.code, course.id.section, course.id.nameKey)
                val id = old?.id ?: tuple(account.key, course.id.term, courseKey)
                enrollmentIds[course.id] = id
                EnrollmentEntity(
                    id, account.key, course.id.term, old?.courseKey ?: courseKey, course.id.code, course.name,
                    course.localCredits ?: old?.localCredits, course.ects ?: old?.ectsCredits, course.id.section,
                )
            }
            dao.upsertEnrollments(enrollments)
            val priorGrades = previous?.courses().orEmpty().map { course ->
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
            dao.upsertExams(newCourses.values.flatMap { course ->
                if (course.grade == null) return@flatMap emptyList()
                val enrollment = enrollmentIds.getValue(course.id)
                val prior = oldExams[enrollment].orEmpty()
                val incoming = course.exams.associateBy(PublishedExam::id)
                incoming.values.map { exam ->
                    val old = prior[exam.id]
                    ExamEntity(
                        enrollment, exam.id, exam.label, exam.score, exam.weightPercent ?: old?.weightPercent,
                        exam.classAverage ?: old?.classAverage, exam.hasDetail || old?.hasDetail == true,
                        exam.postBack?.target, exam.postBack?.argument,
                    )
                } + prior.values.filter { it.examId !in incoming && it.score != null }.map { it.copy(score = null) }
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
            changes to refreshAverages(updated, policy)
        }
        reportSyncDiagnostic(SyncDiagnostic(diagnostic, "-", null, null, null, (account as? StudyAccount.Real)?.slot))
        return changes
    }

    private suspend fun initializeAverages(account: StudyAccount) {
        val stored = dao.readAccount(account.key)?.validated(account) ?: return
        if (stored.gradeFingerprint != null && stored.localAveragesJson != null) return
        val policy = profiles.load().firstOrNull { it.id == account.profileId }?.grading ?: return
        database.withTransaction {
            val current = dao.readAccount(account.key)?.validated(account) ?: return@withTransaction
            if (current.gradeFingerprint == null || current.localAveragesJson == null) refreshAverages(current, policy)
        }
    }

    private suspend fun refreshAverages(account: StudentAccountEntity, policy: GradingPolicy): SyncErrorCode {
        val rows = dao.readAverageInputs(account.id)
        val courses = rows.map {
            Course(CourseId.from(it.termKey, it.courseCode, it.section.orEmpty(), it.courseName), it.courseName,
                it.localCredits, it.ectsCredits, PublishedGrade(letter = it.letterGrade))
        }
        val labels = rows.associate { it.termKey to it.termLabel.orEmpty() }
        val grades = GpaCalculator(policy).finalized(courses, labels)
        val fingerprint = grades.fingerprint()
        if (fingerprint == account.gradeFingerprint && account.localAveragesJson != null) {
            return SyncErrorCode.GPA_RECALC_SKIPPED_NO_LETTER_CHANGE
        }
        val averages = if (grades.isEmpty) LocalAverages() else LocalAverages(
            grades.calculate(CreditBasis.LOCAL).values(), grades.calculate(CreditBasis.ECTS).values(),
        )
        dao.writeLocalAverages(account.id, fingerprint, Json.encodeToString(averages))
        return if (grades.isEmpty && account.gradeFingerprint == null) SyncErrorCode.GPA_RECALC_SKIPPED_NO_LETTER_CHANGE
            else SyncErrorCode.GPA_RECALCULATED_ON_LETTER_DIFF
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

private fun AccountSnapshot.courses(): List<Course> = enrollments.map { row ->
    val entity = row.enrollment
    Course(
        entity.courseId(), entity.courseName, entity.localCredits, entity.ectsCredits,
        row.grade?.let { PublishedGrade(it.midterm, it.finalExam, it.makeup, it.letterGrade, it.average) },
        row.grade?.updatedAtEpochMillis,
        row.exams.map(ExamEntity::published),
    )
}

private fun ExamEntity.published() = PublishedExam(examId, label, score, weightPercent, classAverage, hasDetail,
    postBackTarget?.let { target -> postBackArgument?.let { ExamPostBack(target, it) } })

private fun AnnouncementEntity.toAnnouncement() = Announcement(externalKey, title, publishedAtText, publishedAtEpochMillis,
    sender, category, summary, content, Json.decodeFromString<List<AnnouncementLink>>(linksJson), hasDetail, isRead, matchKey)

private fun AccountSnapshot.toDomain(): CachedAcademics {
    val labels = terms.associate { it.termKey to it.label }.toMutableMap()
    for (row in enrollments) {
        val term = row.enrollment.termKey
        labels.getOrPut(term) { AcademicPeriod.parse(term, "").fallbackLabel }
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
            courses(), schedule, attendance, labels,
            scheduleTerm, attendance.map { it.course.term }.toSet(),
            officialAgno = account.officialAgno?.takeIf { account.officialSummaryUpdatedAt != null && it in 0.0..4.0 },
            officialTermAverages = if (account.isDemo) emptyMap() else terms.mapNotNull { term ->
                term.officialDno?.takeIf { it in 0.0..4.0 }?.let { term.termKey to it }
            }.toMap(),
        ),
        account.toStatus(),
        account.localAveragesJson?.let { Json.decodeFromString<LocalAverages>(it) } ?: LocalAverages(),
        AnnouncementFeed(announcements.map(AnnouncementEntity::toAnnouncement)
            .sortedWith(compareByDescending<Announcement> { it.publishedAtEpochMillis }.thenBy { it.externalKey }),
            account.lastAnnouncementsSyncAt),
        officialAgnoSyncedAt = account.officialSummaryUpdatedAt,
        webAnnouncements = publicPages.toFeeds(),
        examCalendar = account.examCalendarJson?.let { Json.decodeFromString<ExamCalendar>(it) }
            ?.takeIf { account.isDemo || it.departmentId != null },
    )
}

private fun EnrollmentEntity.courseId() = CourseId.from(termKey, courseCode, section.orEmpty(), courseName)
private fun tuple(vararg parts: String) = parts.joinToString("") { "${it.length}:$it" }
private fun LocalTime.toMinute() = hour * 60 + minute
private fun time(minutes: Int) = LocalTime.of(minutes / 60, minutes % 60)

internal fun List<PublicPageEntity>.toFeeds() = groupBy { AnnouncementSourceType.valueOf(it.source) }
    .mapValues { (_, pages) ->
        val ordered = pages.sortedBy { it.page }
        val last = ordered.last()
        val items = ordered.flatMap { Json.decodeFromString<List<PublicAnnouncement>>(it.itemsJson) }
            .distinctBy { it.url ?: it.title }
        PublicFeed(last.departmentId, items, ordered.first().syncedAt, last.page, last.nextUrl)
    }
