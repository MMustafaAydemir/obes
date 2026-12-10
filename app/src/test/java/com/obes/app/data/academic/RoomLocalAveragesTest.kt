package com.obes.app.data.academic

import androidx.room.withTransaction
import com.obes.app.data.local.*
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.data.remote.reportSyncDiagnostic
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.UniversityProfiles
import io.mockk.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class RoomLocalAveragesTest {
    private val profile = samsunProfile()
    private val active = StudyAccount.Real(profile.id, "student-fixture")
    private val demo = StudyAccount.Demo(profile.id)
    private val demoKey = "demo:${profile.id}"
    private val dao = mockk<StudentDataDao>()
    private val database = mockk<ObesDatabase>()
    private val accounts = mutableMapOf<String, StudentAccountEntity>()
    private val terms = mutableMapOf<Pair<String, String>, AcademicTermEntity>()
    private val enrollments = mutableMapOf<String, EnrollmentEntity>()
    private val grades = mutableMapOf<String, GradeEntity>()
    private val exams = mutableMapOf<Pair<String, String>, ExamEntity>()
    private val announcements = mutableMapOf<Pair<String, String>, AnnouncementEntity>()
    private val diagnostics = mutableListOf<SyncDiagnostic>()
    private val labels = mapOf("fall" to "2025-2026 Güz", "spring" to "2025-2026 Bahar", "active" to "2026-2027 Güz")
    private val profiles = mockk<UniversityProfiles>()

    @BeforeEach
    fun bindDao() {
        coEvery { profiles.load() } returns listOf(profile)
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { database.withTransaction<Any?>(any()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
        mockkStatic(::reportSyncDiagnostic)
        every { reportSyncDiagnostic(capture(diagnostics)) } just Runs
        every { database.studentDataDao() } returns dao
        coEvery { dao.readAccount(any()) } answers { accounts[firstArg<String>()] }
        coEvery { dao.readAnnouncements(any()) } answers {
            val account = firstArg<String>()
            announcements.values.filter { it.accountId == account }
        }
        coEvery { dao.upsertAnnouncements(any()) } answers {
            firstArg<List<AnnouncementEntity>>().forEach { announcements[it.accountId to it.externalKey] = it }
        }
        coEvery { dao.markAnnouncementRead(any(), any()) } answers {
            val key = firstArg<String>() to secondArg<String>()
            announcements[key]?.let { announcements[key] = it.copy(isRead = true) }
        }
        coEvery { dao.deleteAnnouncementKeys(any(), any()) } answers {
            val account = firstArg<String>()
            secondArg<List<String>>().forEach { announcements.remove(account to it) }
        }
        coEvery { dao.readSnapshot(any()) } answers { snapshot(firstArg()) }
        every { dao.observeSnapshot(any()) } answers {
            val id = firstArg<String>()
            flow { emit(snapshot(id)) }
        }
        coEvery { dao.upsertAccount(any()) } answers { firstArg<StudentAccountEntity>().let { accounts[it.id] = it } }
        coEvery { dao.upsertTerms(any()) } answers {
            firstArg<List<AcademicTermEntity>>().forEach { terms[it.accountId to it.termKey] = it }
        }
        coEvery { dao.upsertEnrollments(any()) } answers { firstArg<List<EnrollmentEntity>>().forEach { enrollments[it.id] = it } }
        coEvery { dao.upsertGrades(any()) } answers { firstArg<List<GradeEntity>>().forEach { grades[it.enrollmentId] = it } }
        coEvery { dao.upsertExams(any()) } answers {
            firstArg<List<ExamEntity>>().forEach { exams[it.enrollmentId to it.examId] = it }
        }
        coEvery { dao.readExamEnrollments(any(), any(), any()) } answers {
            val account = firstArg<String>()
            val term = secondArg<String>()
            val code = thirdArg<String>()
            enrollments.values.filter { it.accountId == account && it.termKey == term && it.courseCode == code }
        }
        coEvery { dao.readExam(any(), any()) } answers { exams[firstArg<String>() to secondArg<String>()] }
        coEvery { dao.updateExamAverage(any(), any(), any()) } answers {
            val key = firstArg<String>() to secondArg<String>()
            val exam = exams[key]
            if (exam == null) 0 else {
                exams[key] = exam.copy(classAverage = thirdArg())
                1
            }
        }
        coEvery { dao.updateExamPostBack(any(), any(), any(), any()) } answers {
            val enrollment = firstArg<String>()
            secondArg<List<String>>().forEach { id ->
                val key = enrollment to id
                exams[key]?.let {
                    exams[key] = it.copy(hasDetail = true, postBackTarget = thirdArg(), postBackArgument = arg(3))
                }
            }
        }
        coEvery { dao.readAverageInputs(any()) } answers {
            val id = firstArg<String>()
            enrollments.values.filter { it.accountId == id }.mapNotNull { e ->
                val letter = grades[e.id]?.letterGrade ?: return@mapNotNull null
                AverageInput(e.termKey, e.courseCode, e.courseName, e.section, e.localCredits, e.ectsCredits, letter,
                    terms[id to e.termKey]?.label)
            }
        }
        coEvery { dao.writeLocalAverages(any(), any(), any()) } answers {
            val id = firstArg<String>()
            accounts[id] = accounts.getValue(id).copy(gradeFingerprint = secondArg(), localAveragesJson = thirdArg())
        }
    }

    @AfterEach
    fun releaseStatics() {
        unmockkStatic(::reportSyncDiagnostic)
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    @Test
    fun `raw scores with or without a finalized grade preserve all cached averages`() = runTest {
        val initial = AcademicSnapshot(
            courses = listOf(course("fall", "A", "AA"), course("spring", "B", "BB"), course("active", "C", null)),
            termLabels = labels,
        )
        val cache = newCache()
        cache.commit(active, initial, 1L, profile.grading)
        val before = accounts.getValue(active.localId)
        val cached = cache.observe(active).first().averages
        val rawChanges = initial.courses.map { it.copy(grade = it.grade!!.copy(midterm = 63.0, finalExam = 88.0)) }
        cache.commit(active, initial.copy(courses = rawChanges, gradesOnly = true), 2L, profile.grading)

        val after = accounts.getValue(active.localId)
        assertEquals(before.gradeFingerprint, after.gradeFingerprint)
        assertEquals(before.localAveragesJson, after.localAveragesJson)
        val reopened = newCache().observe(active).first()
        assertEquals(cached, reopened.averages)
        assertEquals(88.0, reopened.data.courses.single { it.id.term == "active" }.grade?.finalExam)
        assertEquals(3.5, reopened.averages.local.overall)
        assertEquals(3.5, reopened.averages.local.years["2025-2026"])
        assertEquals(4.0, reopened.averages.local.terms["fall"])
        assertNull(reopened.averages.local.terms["active"])
        assertEquals(SyncErrorCode.GPA_RECALC_SKIPPED_NO_LETTER_CHANGE, diagnostics.last().code)
        coVerify(exactly = 1) { dao.writeLocalAverages(active.localId, any(), any()) }
    }

    @Test
    fun `publishing a letter persists each average and leaves other accounts isolated`() = runTest {
        val cache = newCache()
        val pending = course("fall", "A", null)
        cache.commit(demo, AcademicSnapshot(listOf(course("fall", "DEMO", "AA")), termLabels = labels), 1, profile.grading)
        val demoRow = accounts.getValue(demoKey)
        cache.commit(active, AcademicSnapshot(listOf(pending), termLabels = labels), 1, profile.grading)
        val empty = accounts.getValue(active.localId)
        assertNull(cache.observe(active).first().averages.local.overall)
        cache.commit(active, AcademicSnapshot(listOf(pending.copy(grade = PublishedGrade(midterm = 65.0, finalExam = 80.0))),
            termLabels = labels, gradesOnly = true), 2, profile.grading)
        assertEquals(empty.gradeFingerprint, accounts.getValue(active.localId).gradeFingerprint)
        assertEquals(SyncErrorCode.GPA_RECALC_SKIPPED_NO_LETTER_CHANGE, diagnostics.last().code)

        val published = pending.copy(localCredits = null, ects = null, grade = PublishedGrade(letter = "bb"))
        cache.commit(active, AcademicSnapshot(listOf(published), termLabels = labels, gradesOnly = true), 3, profile.grading)
        val finalized = accounts.getValue(active.localId)
        assertNotEquals(empty.gradeFingerprint, finalized.gradeFingerprint)
        assertTrue(finalized.gradeFingerprint!!.matches(Regex("[0-9a-f]{64}")))
        for (basis in CreditBasis.entries) {
            val values = newCache().observe(active).first().averages[basis]
            assertEquals(3.0, values.overall)
            assertEquals(3.0, values.terms["fall"])
            assertEquals(3.0, values.years["2025-2026"])
        }
        assertEquals(demoRow, accounts.getValue(demoKey))
        assertEquals(4.0, cache.observe(demo).first().averages.local.overall)
        assertEquals(SyncErrorCode.GPA_RECALCULATED_ON_LETTER_DIFF, diagnostics.last().code)

        cache.commit(active, AcademicSnapshot(listOf(published.copy(grade = PublishedGrade(letter = "AA"))),
            termLabels = labels), 4, profile.grading)
        assertEquals(4.0, cache.observe(active).first().averages.local.overall)
        assertNotEquals(finalized.gradeFingerprint, accounts.getValue(active.localId).gradeFingerprint)
        cache.commit(active, AcademicSnapshot(listOf(pending), termLabels = labels), 5, profile.grading)
        assertEquals(LocalAverages(), cache.observe(active).first().averages)
        assertEquals(SyncErrorCode.GPA_RECALCULATED_ON_LETTER_DIFF, diagnostics.last().code)
        assertTrue(diagnostics.none { "student-fixture" in it.line() || "Course" in it.line() })
    }

    @Test
    fun `official term values survive grade-only syncs and stay within the account and term`() = runTest {
        val cache = newCache()
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val snapshot = AcademicSnapshot(termLabels = labels)
        cache.commit(active, snapshot.copy(officialTermAverages = mapOf("fall" to 3.42)), 1, profile.grading)
        cache.commit(secondary, snapshot.copy(officialTermAverages = mapOf("fall" to 2.25)), 2, profile.grading)
        cache.commit(active, snapshot.copy(gradesOnly = true), 3, profile.grading)
        assertEquals(mapOf("fall" to 3.42), newCache().observe(active).first().data.officialTermAverages)
        assertEquals(mapOf("fall" to 2.25), newCache().observe(secondary).first().data.officialTermAverages)
    }

    @Test
    fun `opening an upgraded offline account backfills from saved letters exactly once`() = runTest {
        val id = active.localId
        accounts[id] = StudentAccountEntity(id, profile.id, false, officialAgno = 3.99)
        enrollments["enrollment"] = EnrollmentEntity("enrollment", id, "20251", "A", "A", "Sample Course", 3.0, 5.0)
        grades["enrollment"] = GradeEntity("enrollment", null, null, null, "CC")
        val cached = newCache().observe(active).first()
        assertEquals("2025-2026 Güz", cached.data.termLabels["20251"])
        assertEquals(2.0, cached.averages.local.overall)
        assertEquals(2.0, newCache().observe(active).first().averages.local.years["2025-2026"])
        coVerify(exactly = 1) { dao.writeLocalAverages(id, any(), any()) }
    }

    @Test
    fun `primary and secondary at one university retain separate terms years and overall GPA`() = runTest {
        val cache = newCache()
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        cache.commit(active, AcademicSnapshot(listOf(course("fall", "PRIMARY-COURSE", "AA")), termLabels = labels), 1, profile.grading)
        cache.commit(secondary, AcademicSnapshot(listOf(course("fall", "SECONDARY-COURSE", "CC")), termLabels = labels), 2, profile.grading)
        for ((account, expected, subject) in listOf(Triple(active, 4.0, "PRIMARY-COURSE"), Triple(secondary, 2.0, "SECONDARY-COURSE"))) {
            val result = newCache().observe(account).first()
            assertEquals(subject, result.data.courses.single().id.code)
            assertEquals(expected, result.averages.local.overall)
            assertEquals(expected, result.averages.local.terms["fall"])
            assertEquals(expected, result.averages.local.years["2025-2026"])
        }
        assertNotEquals(accounts[active.localId]?.gradeFingerprint, accounts[secondary.localId]?.gradeFingerprint)
    }

    @Test
    fun `exam detail and partial refresh stay in one account without changing grades or GPA`() = runTest {
        val cache = newCache()
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val course = course("fall", "SYN", "BB")
        val id = PublishedExam.MIDTERM
        val sample = PublishedExam(id, "Vize", score = 74.0, classAverage = 68.5)
        fun snapshot(exam: PublishedExam) = AcademicSnapshot(listOf(course.copy(exams = listOf(exam))), termLabels = labels)
        cache.commit(active, snapshot(sample), 1, profile.grading)
        cache.commit(secondary, snapshot(sample.copy(classAverage = 81.25)), 2, profile.grading)
        cache.commit(demo, snapshot(sample.copy(classAverage = null)), 3, profile.grading)
        val postBack = ExamPostBack("grd_not_listesi\$ctl04\$btnIstatistik", "")
        assertNull(cache.readExam(active, course.id, id)?.postBack)
        cache.writeExamPostBack(active, course.id, listOf(id), postBack)
        assertEquals(postBack, cache.readExam(active, course.id, id)?.postBack)
        assertNull(cache.readExam(secondary, course.id, id)?.postBack)
        assertTrue(cache.writeExamAverage(active, course.id, id, 66.75))
        val before = cache.observe(active).first()
        val changes = cache.commit(active, snapshot(sample.copy(classAverage = null)).copy(gradesOnly = true), 4, profile.grading)
        assertTrue(changes.isEmpty())
        assertEquals(66.75, cache.readExam(active, course.id, id)?.classAverage)
        assertEquals(81.25, cache.readExam(secondary, course.id, id)?.classAverage)
        assertNull(cache.observe(demo).first().data.courses.single().exams.single().classAverage)
        assertEquals(before.averages, cache.observe(active).first().averages)
        assertEquals(before.data.courses.single().gradeUpdatedAt, cache.observe(active).first().data.courses.single().gradeUpdatedAt)
    }

    @Test
    fun `announcement refresh keeps read details and archived rows in only the matching account`() = runTest {
        val cache = newCache()
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val cached = Announcement("fallback:one", "Sentetik duyuru", content = "Sentetik ayrıntı", matchKey = "one")
        val placeholder = Announcement("fallback:placeholder", "Genel duyuru bulunmamaktadır.")
        cache.writeAnnouncements(active, listOf(cached, placeholder), 1L)
        cache.writeAnnouncements(secondary, listOf(cached.copy(content = "Ayrı sentetik içerik")), 1L)
        cache.markAnnouncementRead(active, cached.externalKey)
        cache.writeAnnouncements(active, listOf(cached.copy(externalKey = "id:one", title = "Güncel başlık", content = null)), 2L)
        cache.writeAnnouncements(active, emptyList(), 3L, profile.announcements!!.emptyNoticePattern!!.toRegex())
        val primary = cache.observe(active).first().announcements
        assertEquals(3L, primary.lastSuccessAt)
        assertEquals(cached.copy(title = "Güncel başlık", isRead = true), primary.items.single())
        assertEquals(cached.copy(content = "Ayrı sentetik içerik"), cache.observe(secondary).first().announcements.items.single())
        assertTrue(cache.observe(demo).first().announcements.items.isEmpty())
    }

    private fun snapshot(id: String): AccountSnapshot? = accounts[id]?.let { account ->
        AccountSnapshot(account, terms.values.filter { it.accountId == id }, enrollments.values.filter { it.accountId == id }
            .map { enrollment ->
                EnrollmentSnapshot(enrollment, grades[enrollment.id], exams.values.filter { it.enrollmentId == enrollment.id },
                    emptyList(), emptyList())
            }, announcements.values.filter { it.accountId == id })
    }

    private fun newCache() = RoomAcademicCache(database, profiles)

    private fun course(term: String, code: String, letter: String?) =
        Course(CourseId(term, code, "1"), "Sample Course $code", 3.0, 5.0, PublishedGrade(letter = letter))
}
