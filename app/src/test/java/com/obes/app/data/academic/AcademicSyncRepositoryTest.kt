package com.obes.app.data.academic

import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.session.ObsCookieStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.data.samsunProfile
import com.obes.app.domain.profile.UniversityProfile
import com.obes.app.domain.academic.*
import java.io.IOException
import com.obes.app.data.remote.ObsRequestTrace
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AcademicSyncRepositoryTest {
    @Test
    fun `announcements failure leaves already committed academic data and cached notices available`() = runTest {
        val cached = Announcement("fixture", "Sentetik duyuru", content = "Sentetik ayrıntı", isRead = true)
        cache.writeAnnouncements(real, listOf(cached), 7L)
        val messages = mutableListOf<AnnouncementDiagnostic>()
        val announcements = object : AnnouncementSource {
            override suspend fun fetch(account: StudyAccount.Real, profile: com.obes.app.domain.profile.UniversityProfile): List<Announcement> {
                assertEquals(realSnapshot, cache.observe(real).first().data)
                throw IOException("Synthetic connection failure")
            }

            override suspend fun detail(account: StudyAccount.Real, profile: com.obes.app.domain.profile.UniversityProfile, announcement: Announcement) =
                error("Unexpected detail call")
        }
        val repository = AcademicSyncRepository(cache, ObsAcademicSource { _, _ -> realSnapshot },
            DemoAcademicSource { realSnapshot }, announcements = announcements, reportAnnouncements = messages::add) { time }
        assertInstanceOf(SyncResult.Updated::class.java, repository.refresh(real, profile))
        assertEquals(AnnouncementFeed(listOf(cached), 7L), repository.observe(real).first().announcements)
        assertEquals(2, messages.size)
        assertInstanceOf(AnnouncementDiagnostic.Failed::class.java, messages.last())
    }

    @Test
    fun `calendar refresh replaces a moved exam and preserves the previous calendar on errors`() = runTest {
        val item = ScheduledExam("DEMO101", "Course", "Final", 20000, 540, null, section = "1")
        val initial = ExamCalendar("20261", "2026-2027 Güz", "Europe/Istanbul", listOf(item), 0, "yazilimmuhendisligi")
        val delayed = initial.copy(exams = listOf(item.copy(startMinute = 600)))
        var attempt = 0
        val source = DepartmentCalendar { _, _, _ ->
            when (++attempt) {
                1 -> initial
                2 -> delayed
                else -> throw SessionExpiredException()
            }
        }
        val repo = AcademicSyncRepository(cache, ObsAcademicSource { _, _ -> realSnapshot },
            DemoAcademicSource { realSnapshot }, calendars = source) { time }
        repo.selectDepartment(real, profile, "yazilimmuhendisligi")
        repo.refresh(real, profile)
        val original = repo.observe(real).first()
        assertEquals(initial.copy(syncedAt = time), original.examCalendar)
        assertEquals(SyncResult.Cooldown(30000), repo.refreshCalendar(real, profile, true))
        time += 30000
        repo.refreshCalendar(real, profile, true)
        val updated = repo.observe(real).first()
        assertEquals(delayed.copy(syncedAt = time), updated.examCalendar)
        assertEquals(original.sync.lastSuccessAt, updated.sync.lastSuccessAt)
        time += 30000
        assertInstanceOf(SyncResult.Updated::class.java, repo.refresh(real, profile))
        assertEquals(updated.examCalendar, repo.observe(real).first().examCalendar)
        assertInstanceOf(SyncResult.Unavailable::class.java, repo.refreshCalendar(real, profile, false))
        assertEquals(updated.examCalendar, repo.observe(real).first().examCalendar)
        assertTrue(!cache.status(real).session.requiresLogin)
    }

    @Test
    fun partialPublicRefreshPreservesSuccessTimeAndAccountIsolation() = runTest {
        val second = StudyAccount.Real(profile.id, "secondary:sample")
        val repo = AcademicSyncRepository(cache, ObsAcademicSource { _, _ -> error("Unexpected OBS request") },
            DemoAcademicSource { realSnapshot }, calendars = DepartmentCalendar { _, previous, courses ->
                assertEquals(listOf(course), courses)
                previous.copy(incomplete = true)
            }) { time }
        cache.commit(real, realSnapshot, time, profile.grading)
        cache.setSession(real, SessionStatus.EXPIRED)
        val previous = ExamCalendar("20261", "2026-2027 Güz", "Europe/Istanbul",
            listOf(ScheduledExam(course.id.code, course.name, "Final", 20800, 540, null, section = "1")),
            100, "yazilimmuhendisligi")
        cache.writeCalendar(real, previous)
        repo.selectDepartment(second, profile, "makinemuhendisligi")
        assertInstanceOf(SyncResult.Unavailable::class.java, repo.refreshCalendar(real, profile, true))
        val first = repo.observe(real).first()
        assertEquals(previous.copy(incomplete = true, checkedAt = time), first.examCalendar)
        assertEquals(SessionStatus.EXPIRED, first.sync.session)
        assertEquals("makinemuhendisligi", repo.observe(second).first().examCalendar?.departmentId)
        assertTrue(repo.observe(second).first().examCalendar!!.exams.isEmpty())
    }

    @Test
    fun publicFeedsWorkWithExpiredSessionAndPreserveCacheOnError() = runTest {
        val source = AnnouncementSourceType.DEPARTMENT
        val calls = mutableListOf<Int>()
        val repo = AcademicSyncRepository(cache, ObsAcademicSource { _, _ -> error("Unexpected OBS") },
            DemoAcademicSource { realSnapshot }, publicAnnouncements = PublicAnnouncementSource { _, _, id, page, next ->
                assertEquals("yazilimmuhendisligi", id)
                calls += page
                if (page == 2) {
                    assertEquals("next", next)
                    throw IOException()
                }
                PublicPage(listOf(PublicAnnouncement("Test", null, null, "sample")), "next")
            }) { time }
        cache.setSession(real, SessionStatus.EXPIRED)
        repo.selectDepartment(real, profile, "yazilimmuhendisligi")
        suspend fun load(id: String, manual: Boolean = false, append: Boolean = false) =
            repo.refreshPublicAnnouncements(real, profile, source, id, manual, append)
        assertInstanceOf(SyncResult.Unavailable::class.java, load("other"))
        assertInstanceOf(SyncResult.Updated::class.java, load("yazilimmuhendisligi", true))
        assertEquals(SyncResult.Cooldown(30000), load("yazilimmuhendisligi", true))
        val original = repo.observe(real).first()
        assertInstanceOf(SyncResult.Unavailable::class.java, load("yazilimmuhendisligi", append = true))
        assertEquals(original, repo.observe(real).first())
        assertEquals(SessionStatus.EXPIRED, original.sync.session)
        val demo = StudyAccount.Demo(profile.id)
        repo.refreshPublicAnnouncements(demo, profile, source, null, false, false)
        assertTrue(repo.observe(demo).first().webAnnouncements.getValue(source).items.all { it.url == null })
        assertEquals(listOf(1, 2), calls)
    }

    private val profile = samsunProfile()
    private val real = StudyAccount.Real(profile.id, "private-account")
    private val course = Course(CourseId("20261", "DEMO101", "1"), "Course", 3.0, grade = PublishedGrade(letter = "BB"))
    private val realSnapshot = AcademicSnapshot(courses = listOf(course))
    private var time = 10_000L
    private val cache = MemoryAcademicCache()

    @Test
    fun `sync groups statistics by course and skips unchanged averages during grade checks`() = runTest {
        val exam = PublishedExam("midterm", "Vize", 70.0, hasDetail = true)
        val sample = course.copy(exams = listOf(exam, exam.copy(id = "vize maz"),
            exam.copy(id = "inline", classAverage = 54.0), exam.copy(id = "plain", hasDetail = false)))
        val other = sample.copy(id = course.id.copy(section = "2"))
        val old = sample.copy(id = course.id.copy(term = "20251"))
        var snapshot = realSnapshot.copy(courses = listOf(old, sample, other), scheduleTerm = "20261")
        val calls = mutableListOf<Pair<CourseId, Set<String>>>()
        val remote = object : ObsAcademicSource {
            override suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile) = snapshot
            override suspend fun fetchExamAverages(
                account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examIds: Set<String>,
                savePostBack: suspend (List<String>, ExamPostBack) -> Unit,
            ): Map<String, ExamAverageLookup> {
                assertNotNull(cache.readExam(account, course, "midterm"))
                calls += course to examIds
                if (course == sample.id) throw ObsAccessException(SyncErrorCode.http(500))
                return examIds.associateWith { FetchedExamAverage(if (it == "midterm") 55.0 else 62.0, false) }
            }
        }
        val repo = AcademicSyncRepository(cache, remote, DemoAcademicSource { snapshot }) { time }
        val ids = setOf("midterm", "vize maz")
        assertInstanceOf(SyncResult.Updated::class.java, repo.refresh(real, profile))
        assertEquals(listOf(sample.id to ids, other.id to ids, old.id to ids), calls)
        assertEquals(55.0, cache.readExam(real, other.id, "midterm")?.classAverage)
        assertEquals(62.0, cache.readExam(real, other.id, "vize maz")?.classAverage)
        assertEquals(54.0, cache.readExam(real, other.id, "inline")?.classAverage)
        assertNull(cache.readExam(real, sample.id, "midterm")?.classAverage)
        assertNull(cache.readExam(StudyAccount.Real(profile.id, "secondary:test"), other.id, "midterm"))
        calls.clear()
        snapshot = snapshot.copy(courses = listOf(old, sample, other.copy(exams = other.exams.map {
            if (it.id == "midterm") it.copy(score = 75.0) else it
        })))
        assertEquals(SyncResult.Updated(emptyList()), repo.refresh(real, profile, SyncTrigger.GRADE_CHECK))
        assertEquals(listOf(sample.id to ids, other.id to setOf("midterm")), calls)
        assertEquals(SyncResult.Cooldown(30000), repo.refresh(real, profile))
    }

    @Test
    fun `statistics expiry stops remaining courses after saving grades and earlier averages`() = runTest {
        val sample = course.copy(exams = listOf(PublishedExam("midterm", "Vize", 70.0, hasDetail = true)))
        val courses = (1..3).map { sample.copy(id = sample.id.copy(section = it.toString())) }
        val snapshot = realSnapshot.copy(courses = courses)
        var calls = 0
        val remote = object : ObsAcademicSource {
            override suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile) = snapshot
            override suspend fun fetchExamAverages(
                account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examIds: Set<String>,
                savePostBack: suspend (List<String>, ExamPostBack) -> Unit,
            ): Map<String, ExamAverageLookup> {
                if (++calls == 2) throw SessionExpiredException()
                return mapOf("midterm" to FetchedExamAverage(56.0, false))
            }
        }
        val repo = AcademicSyncRepository(cache, remote, DemoAcademicSource { snapshot }) { time }
        assertEquals(SyncResult.SessionExpired, repo.resumeAfterSignIn(real, profile))
        assertEquals(2, calls)
        assertEquals(SessionStatus.EXPIRED, cache.status(real).session)
        assertEquals(56.0, cache.readExam(real, sample.id, "midterm")?.classAverage)
        assertEquals(70.0, cache.readExam(real, courses.last().id, "midterm")?.score)
    }

    @Test
    fun `exam details use the cache and manual refresh shares the cooldown without discarding values`() = runTest {
        val grades = profile.pages.getValue("grades")
        val statistics = checkNotNull(grades.examStatistics).copy(popupPaths = emptySet())
        val postbackProfile = profile.copy(pages = profile.pages + ("grades" to grades.copy(examStatistics = statistics)))
        val examId = PublishedExam.MIDTERM
        val sample = course.copy(exams = listOf(PublishedExam(examId, "Vize", score = 71.0)))
        val snapshot = realSnapshot.copy(courses = listOf(sample))
        val diagnostics = mutableListOf<SyncDiagnostic>()
        var calls = 0
        val remote = object : ObsAcademicSource {
            override suspend fun fetch(account: StudyAccount.Real, profile: com.obes.app.domain.profile.UniversityProfile) = snapshot
            override suspend fun fetchExamAverage(
                account: StudyAccount.Real, profile: com.obes.app.domain.profile.UniversityProfile, course: CourseId, examId: String,
                savePostBack: suspend (List<String>, ExamPostBack) -> Unit,
            ): FetchedExamAverage {
                assertEquals(real, account)
                assertEquals(sample.id, course)
                assertEquals(PublishedExam.MIDTERM, examId)
                if (++calls == 1) return FetchedExamAverage(63.45, inline = false)
                throw SessionExpiredException()
            }
        }
        val repository = AcademicSyncRepository(cache, remote, DemoAcademicSource { snapshot }, diagnostics::add) { time }
        repository.refresh(real, postbackProfile)
        assertEquals(ExamAverageResult.Cooldown(30_000), repository.fetchExamAverage(real, postbackProfile, sample.id, examId, force = true))
        assertEquals(ExamAverageResult.Updated, repository.fetchExamAverage(real, postbackProfile, sample.id, examId, force = false))
        assertEquals(ExamAverageResult.Cached, repository.fetchExamAverage(real, postbackProfile, sample.id, examId, force = false))
        time += 30_000
        assertEquals(ExamAverageResult.SessionExpired, repository.fetchExamAverage(real, postbackProfile, sample.id, examId, force = true))
        assertEquals(63.45, cache.readExam(real, sample.id, examId)?.classAverage)
        assertEquals(SessionStatus.EXPIRED, cache.status(real).session)
        assertEquals(2, calls)
        assertEquals(listOf("GRADES_TRIGGER_SUMMARY slot=PRIMARY courses=1 coursesWithTrigger=0 exams=1",
            "code=EXAM_AVG_DETAIL_FETCHED slot=PRIMARY source=direct",
            "code=SESSION_EXPIRED slot=PRIMARY exception=SessionExpiredException"), diagnostics.map(SyncDiagnostic::line))
    }

    @Test
    fun `exam diagnostics distinguish missing action from an unrecognized detail response`() = runTest {
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val exam = PublishedExam(PublishedExam.FINAL, "Final", score = 72.0)
        val sample = course.copy(exams = listOf(exam))
        val snapshot = realSnapshot.copy(courses = listOf(sample))
        val diagnostics = mutableListOf<SyncDiagnostic>()
        val results = listOf(ExamAverageLookup.NoTrigger(), ExamAverageLookup.ParseMiss(), ExamAverageLookup.Unpublished).iterator()
        val remote = object : ObsAcademicSource {
            override suspend fun fetch(account: StudyAccount.Real, profile: com.obes.app.domain.profile.UniversityProfile) = snapshot
            override suspend fun fetchExamAverage(
                account: StudyAccount.Real, profile: com.obes.app.domain.profile.UniversityProfile, course: CourseId, examId: String,
                savePostBack: suspend (List<String>, ExamPostBack) -> Unit,
            ) = results.next()
        }
        val repository = AcademicSyncRepository(cache, remote, DemoAcademicSource { snapshot }, diagnostics::add) { time }
        repository.refresh(secondary, profile)
        assertEquals(ExamAverageResult.NotFound,
            repository.fetchExamAverage(secondary, profile, sample.id, exam.id, force = false))
        assertEquals(ExamAverageResult.Unavailable(SyncErrorCode.EXAM_AVG_PARSE_MISS),
            repository.fetchExamAverage(secondary, profile, sample.id, exam.id, force = false))
        assertEquals(ExamAverageResult.Unpublished,
            repository.fetchExamAverage(secondary, profile, sample.id, exam.id, force = false))
        assertEquals(listOf("GRADES_TRIGGER_SUMMARY slot=SECONDARY courses=1 coursesWithTrigger=0 exams=1",
            "code=EXAM_AVG_NO_TRIGGER slot=SECONDARY courseHasTrigger=false",
            "code=EXAM_AVG_PARSE_MISS slot=SECONDARY requestedType=final availableTypesCount=0"),
            diagnostics.map(SyncDiagnostic::line))
    }

    @Test
    fun `refresh commits successful data and preserves it across expiry and I O failures`() = runTest {
        var calls = 0
        val repository = repository {
            when (++calls) {
                1 -> realSnapshot
                2 -> throw IOException("Offline")
                3 -> throw SessionExpiredException()
                else -> realSnapshot
            }
        }
        val changes = (repository.refresh(real, profile) as SyncResult.Updated).gradeChanges
        assertEquals(GradeChangeKind.PUBLISHED, changes.single().kind)
        val original = repository.observe(real).first()
        assertEquals(realSnapshot, original.data)
        assertEquals(10_000L, original.sync.lastSuccessAt)
        time += 30_000
        assertEquals(SyncResult.Unavailable(SyncErrorCode.NETWORK_IO), repository.refresh(real, profile))
        time += 30_000
        assertEquals(SyncResult.SessionExpired, repository.refresh(real, profile))
        assertEquals(SyncResult.SessionExpired, repository.refresh(real, profile, SyncTrigger.BACKGROUND))
        val expired = repository.observe(real).first()
        assertEquals(realSnapshot, expired.data)
        assertEquals(original.sync.lastSuccessAt, expired.sync.lastSuccessAt)
        assertEquals(SessionStatus.EXPIRED, expired.sync.session)
        assertEquals(3, calls)
        repository.markSignedIn(real)
        assertEquals(SessionStatus.ACTIVE, repository.observe(real).first().sync.session)
        assertEquals(SyncResult.Updated(emptyList()), repository.refresh(real, profile, SyncTrigger.BACKGROUND))
    }

    @Test
    fun `background check with missing cookies records the reason without a network request`() = runTest {
        val cookies = mockk<ObsCookieStore>()
        coEvery { cookies.hasSession(profile, real.localId) } returns false
        val source = ProlizObsAcademicSource(ObsClientFactory(cookies, mockk()))
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot })
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("other"))
        cache.commit(real, realSnapshot, time, profile.grading)
        cache.commit(secondary, realSnapshot, time, profile.grading)
        assertEquals(SyncResult.Unavailable(SyncErrorCode.COOKIE_MISSING), repo.refresh(real, profile, SyncTrigger.GRADE_CHECK))
        assertEquals(SessionStatus.COOKIE_MISSING, cache.status(real).session)
        assertEquals(SessionStatus.ACTIVE, cache.status(secondary).session)
        assertEquals(SyncResult.SessionExpired, repo.refresh(real, profile, SyncTrigger.GRADE_CHECK))
        assertFalse(repo.canResumeSession(real, profile))
        coVerify(exactly = 2) { cookies.hasSession(profile, real.localId) }
        assertEquals(realSnapshot, repo.observe(real).first().data)
    }

    @Test
    fun `server rejection pauses a stale session and a network error does not imply authentication failure`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        cache.setSession(real, SessionStatus.EXPIRED)
        val source = mockk<ObsAcademicSource>()
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot })
        coEvery { source.hasProtectedAccess(real, profile) } throws SessionExpiredException()
        assertFalse(repo.canResumeSession(real, profile))
        coEvery { source.hasProtectedAccess(real, profile) } throws java.net.UnknownHostException()
        assertInstanceOf(java.net.UnknownHostException::class.java,
            runCatching { repo.canResumeSession(real, profile) }.exceptionOrNull())
        assertEquals(SessionStatus.EXPIRED, cache.status(real).session)
        assertEquals(realSnapshot, repo.observe(real).first().data)
    }

    @Test
    fun `parallel checks share one read while cancellation and a second account stay independent`() = runTest {
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("two"))
        for (account in listOf(real, secondary)) {
            cache.commit(account, realSnapshot, time, profile.grading)
            cache.setSession(account, SessionStatus.EXPIRED)
        }
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val source = mockk<ObsAcademicSource>()
        coEvery { source.hasProtectedAccess(real, profile) } coAnswers {
            started.complete(Unit)
            finish.await()
            true
        }
        coEvery { source.hasProtectedAccess(secondary, profile) } returns false
        coEvery { source.fetchGrades(real, profile) } returns realSnapshot
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot })
        val first = async { repo.canResumeSession(real, profile) }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { repo.canResumeSession(real, profile) }
        val pendingRead = async(start = CoroutineStart.UNDISPATCHED) {
            repo.refresh(real, profile, SyncTrigger.GRADE_CHECK)
        }
        first.cancelAndJoin()
        assertFalse(repo.canResumeSession(secondary, profile))
        assertFalse(second.isCompleted)
        assertFalse(pendingRead.isCompleted)
        finish.complete(Unit)
        assertTrue(second.await())
        assertTrue(pendingRead.await() is SyncResult.Updated)
        assertEquals(SessionStatus.ACTIVE, cache.status(real).session)
        assertEquals(SessionStatus.EXPIRED, cache.status(secondary).session)
        coVerify(exactly = 1) { source.hasProtectedAccess(real, profile) }
        coVerify(exactly = 1) { source.fetchGrades(real, profile) }
    }

    @Test
    fun `an invalidated check cannot reactivate an account even if a late response succeeds`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        cache.setSession(real, SessionStatus.EXPIRED)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val source = mockk<ObsAcademicSource>()
        coEvery { source.hasProtectedAccess(real, profile) } coAnswers {
            started.complete(Unit)
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { release.await() }
            true
        }
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot })
        val first = async { repo.canResumeSession(real, profile) }
        started.await()
        val ending = async(start = CoroutineStart.UNDISPATCHED) { repo.endSession(real) }
        release.complete(Unit)
        ending.await()
        first.join()
        assertTrue(first.isCancelled)
        assertFalse(repo.canResumeSession(real, profile))
        assertEquals(SessionStatus.UNKNOWN, cache.status(real).session)
        assertEquals(realSnapshot, repo.observe(real).first().data)
        coVerify(exactly = 1) { source.hasProtectedAccess(real, profile) }
    }

    @Test
    fun `recovery failure reaches all waiters and a later attempt can succeed`() = runTest {
        cache.setSession(real, SessionStatus.EXPIRED)
        val source = mockk<ObsAcademicSource>()
        coEvery { source.hasProtectedAccess(real, profile) } throws java.net.UnknownHostException() andThen true
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot })
        val calls = List(4) { async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { repo.canResumeSession(real, profile) }.exceptionOrNull()
        } }
        for (call in calls) assertTrue(call.await() is java.net.UnknownHostException)
        assertEquals(SessionStatus.EXPIRED, cache.status(real).session)
        coVerify(exactly = 1) { source.hasProtectedAccess(real, profile) }
        assertTrue(repo.canResumeSession(real, profile))
        coVerify(exactly = 2) { source.hasProtectedAccess(real, profile) }
    }

    private fun pageExpiry(page: String) = SessionExpiredException(
        ObsRequestTrace(checkNotNull(profile.pageUrl(page)).toHttpUrl(), status = 302),
    )

    @Test
    fun `a secondary page rejection retries a fresh read once after verified access and keeps cooldown`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        val source = mockk<ObsAcademicSource>()
        coEvery { source.fetch(real, profile) } throws pageExpiry("schedule") andThen realSnapshot
        coEvery { source.hasProtectedAccess(real, profile) } returns true
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot }) { time }
        assertTrue(repo.refresh(real, profile) is SyncResult.Updated)
        assertEquals(SyncResult.Cooldown(30000), repo.refresh(real, profile))
        assertEquals(SessionStatus.ACTIVE, cache.status(real).session)
        coVerify(exactly = 2) { source.fetch(real, profile) }
        coVerify(exactly = 1) { source.hasProtectedAccess(real, profile) }
    }

    @Test
    fun `server rejection after a successful probe stops and does not loop`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        val source = mockk<ObsAcademicSource>()
        coEvery { source.fetch(real, profile) } throws pageExpiry("schedule")
        coEvery { source.hasProtectedAccess(real, profile) } returns true
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot })
        repeat(2) { assertEquals(SyncResult.SessionExpired, repo.refresh(real, profile, SyncTrigger.BACKGROUND)) }
        coVerify(exactly = 2) { source.fetch(real, profile) }
        coVerify(exactly = 1) { source.hasProtectedAccess(real, profile) }
        assertEquals(SessionStatus.EXPIRED, cache.status(real).session)
        assertEquals(realSnapshot, repo.observe(real).first().data)
    }

    @Test
    fun `definitive rejection on the protected grades page does not prompt a second request`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        val source = mockk<ObsAcademicSource>()
        coEvery { source.fetchGrades(real, profile) } throws pageExpiry("grades")
        val repo = AcademicSyncRepository(cache, source, DemoAcademicSource { realSnapshot })
        assertEquals(SyncResult.SessionExpired, repo.refresh(real, profile, SyncTrigger.GRADE_CHECK))
        coVerify(exactly = 0) { source.hasProtectedAccess(any(), any()) }
        assertEquals(SessionStatus.EXPIRED, cache.status(real).session)
    }

    @Test
    fun `a temporary network failure never requests a login`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        val repo = repository { throw java.net.UnknownHostException() }
        assertEquals(SyncResult.Unavailable(SyncErrorCode.DNS_OR_OFFLINE), repo.refresh(real, profile))
        assertEquals(SessionStatus.ACTIVE, cache.status(real).session)
        assertEquals(realSnapshot, repo.observe(real).first().data)
    }

    @Test
    fun `missing cookies preserve the snapshot and allow reauthentication`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        val repository = repository { throw ObsAccessException(SyncErrorCode.COOKIE_MISSING) }
        assertEquals(SyncResult.Unavailable(SyncErrorCode.COOKIE_MISSING), repository.refresh(real, profile))
        val cached = repository.observe(real).first()
        assertEquals(realSnapshot, cached.data)
        assertEquals(SessionStatus.COOKIE_MISSING, cached.sync.session)
        assertEquals(time, cached.sync.lastSuccessAt)
        assertEquals(SyncResult.SessionExpired, repository.refresh(real, profile))
        repository.markSignedIn(real)
        assertEquals(SessionStatus.ACTIVE, cache.status(real).session)
    }

    @Test
    fun `reauthentication resumes a full sync while preserving the original manual cooldown`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        val updated = realSnapshot.copy(courses = listOf(course.copy(grade = PublishedGrade(letter = "AA"))))
        var requests = 0
        val repository = repository {
            if (++requests == 1) throw SessionExpiredException()
            updated
        }
        assertEquals(SyncResult.SessionExpired, repository.refresh(real, profile))
        assertEquals(realSnapshot, repository.observe(real).first().data)
        assertEquals(30_000L, repository.observe(real).first().sync.remainingCooldown(time))
        assertTrue(repository.resumeAfterSignIn(real, profile) is SyncResult.Updated)
        val state = repository.observe(real).first()
        assertEquals(SessionStatus.ACTIVE, state.sync.session)
        assertEquals(updated, state.data)
        assertEquals(SyncResult.Cooldown(30_000), repository.refresh(real, profile))
        assertEquals(2, requests)
    }

    @Test
    fun `manual cooldown reports remaining time and survives repository recreation`() = runTest {
        var requests = 0
        val remote = ObsAcademicSource { _, _ -> requests++; realSnapshot }
        fun rebuild() = AcademicSyncRepository(cache, remote, DemoAcademicSource { realSnapshot }) { time }
        rebuild().refresh(real, profile)
        assertEquals(SyncResult.Cooldown(30_000), rebuild().refresh(real, profile))
        time += 29_999
        assertEquals(SyncResult.Cooldown(1), rebuild().refresh(real, profile))
        assertEquals(1L, rebuild().observe(real).first().sync.remainingCooldown(time))
        assertEquals(1, requests)
        time++
        assertEquals(SyncResult.Updated(emptyList()), rebuild().refresh(real, profile))
        assertEquals(2, requests)
    }

    @Test
    fun `simultaneous manual and background requests share a single active sync`() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val repository = repository { started.complete(Unit); finish.await(); realSnapshot }
        val first = async { repository.refresh(real, profile) }
        started.await()
        assertEquals(SyncResult.InProgress, repository.refresh(real, profile, SyncTrigger.BACKGROUND))
        finish.complete(Unit)
        assertTrue(first.await() is SyncResult.Updated)
    }

    @Test
    fun `bundled demo populates an independent account without contacting OBS`() = runTest {
        val bundled = readDemoSnapshot(profile) { name ->
            checkNotNull(javaClass.getResourceAsStream("/demo/$name.html")).bufferedReader().use { it.readText() }
        }
        assertEquals(24, bundled.schedule.size)
        val finalized = GpaCalculator(profile.grading).finalized(bundled.courses, bundled.termLabels)
        assertEquals(setOf("20241", "20251", "20252", "20261"), bundled.termLabels.keys)
        assertEquals(setOf("2024-2025", "2025-2026", "2026-2027"), finalized.calculate(CreditBasis.LOCAL).years.keys)
        assertNull(finalized.calculate(CreditBasis.LOCAL).terms.getValue("20261").value)
        assertNotEquals(finalized.calculate(CreditBasis.LOCAL).overall.value, finalized.calculate(CreditBasis.ECTS).overall.value)
        assertTrue(bundled.schedule.all { it.instructor.isNullOrBlank() || it.instructor.startsWith("Öğretim Elemanı ") })
        assertTrue(bundled.courses.any { it.grade?.letter != null })
        assertTrue(bundled.attendance.any { it.totalHours != null && it.failed })
        cache.commit(real, realSnapshot, time, profile.grading)
        val repository = AcademicSyncRepository(cache, ObsAcademicSource { _, _ -> error("Unexpected network access") },
            DemoAcademicSource { bundled }) { time }
        val demo = repository.enableDemo(profile)
        val selection = StudyMode(real).enterDemo(demo)
        assertEquals(demo, selection.activeAccount)
        assertEquals(bundled, repository.observe(demo).first().data)
        assertEquals(real, selection.exitDemo().activeAccount)
        assertEquals(realSnapshot, repository.observe(real).first().data)
    }

    private fun repository(load: suspend () -> AcademicSnapshot) =
        AcademicSyncRepository(cache, ObsAcademicSource { _, _ -> load() }, DemoAcademicSource { realSnapshot }) { time }

    private class MemoryAcademicCache : AcademicCache {
        private val state = mutableMapOf<StudyAccount, MutableStateFlow<CachedAcademics>>()
        private fun row(account: StudyAccount) = state.getOrPut(account) { MutableStateFlow(CachedAcademics()) }
        override fun observe(account: StudyAccount) = row(account)
        override suspend fun status(account: StudyAccount) = row(account).value.sync
        override suspend fun writePublicPage(account: StudyAccount, source: AnnouncementSourceType, departmentId: String?,
            page: Int, data: PublicPage, syncedAt: Long) {
            val cell = row(account)
            val feed = PublicFeed(departmentId, data.items, syncedAt, page, data.nextUrl)
            cell.value = cell.value.copy(webAnnouncements = cell.value.webAnnouncements + (source to feed))
        }
        override suspend fun writeCalendar(account: StudyAccount, calendar: ExamCalendar) {
            val cell = row(account)
            cell.value = cell.value.copy(examCalendar = calendar)
        }
        override suspend fun writeAnnouncements(account: StudyAccount, items: List<Announcement>, syncedAt: Long, emptyNotice: Regex?): Set<String> {
            val cell = row(account)
            cell.value = cell.value.copy(announcements = AnnouncementFeed(items, syncedAt))
            return items.mapTo(hashSetOf(), Announcement::externalKey)
        }
        override suspend fun readExam(account: StudyAccount.Real, course: CourseId, examId: String): PublishedExam? =
            row(account).value.data.courses.find { it.id == course }?.exams?.find { it.id == examId }

        override suspend fun writeExamAverage(
            account: StudyAccount.Real, course: CourseId, examId: String, average: Double,
        ): Boolean {
            if (readExam(account, course, examId) == null) return false
            val cell = row(account)
            val data = cell.value.data
            cell.value = cell.value.copy(data = data.copy(courses = data.courses.map {
                if (it.id == course) it.copy(exams = it.exams.map { exam ->
                    if (exam.id == examId) exam.copy(classAverage = average) else exam
                }) else it
            }))
            return true
        }
        override suspend fun clear(account: StudyAccount) {
            row(account).value = CachedAcademics()
        }
        override suspend fun setSession(account: StudyAccount.Real, session: SessionStatus) {
            val cell = row(account)
            cell.value = cell.value.copy(sync = cell.value.sync.copy(session = session))
        }
        override suspend fun reserveManual(account: StudyAccount.Real, now: Long, retryAt: Long): Long {
            val cell = row(account)
            val remaining = cell.value.sync.remainingCooldown(now)
            if (remaining == 0L) cell.value = cell.value.copy(sync = cell.value.sync.copy(manualRetryAt = retryAt))
            return remaining
        }
        override suspend fun commit(account: StudyAccount, snapshot: AcademicSnapshot, now: Long, policy: GradingPolicy): List<GradeChange> {
            val cell = row(account)
            val changes = GradeDiff.compare(cell.value.data.courses, snapshot.courses)
            val status = if (account is StudyAccount.Real) SessionStatus.ACTIVE else cell.value.sync.session
            cell.value = cell.value.copy(data = snapshot, sync = cell.value.sync.copy(lastSuccessAt = now, session = status))
            return changes
        }
    }
}
