package com.obes.app.data.background

import android.content.Context
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.GradeCheckInterval
import com.obes.app.domain.profile.LocalPreferences
import com.obes.app.domain.profile.UniversityProfiles
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GradeSyncWorkerTest {
    private val profile = samsunProfile()
    private val account = StudyAccount.Real(profile.id, "local-account")
    private val session = MutableStateFlow(CachedAcademics(sync = SyncStatus(session = SessionStatus.ACTIVE)))
    private val preferences = MutableStateFlow(LocalPreferences(
        accountProfile = profile.id,
        accountId = account.localId,
        gradeCheckInterval = GradeCheckInterval.HOURLY,
    ))
    private val store = mockk<LocalPreferencesStore>()
    private val profiles = mockk<UniversityProfiles>()
    private val academics = mockk<AcademicRepository>()
    private val notifications = mockk<GradeNotifications>(relaxed = true)
    private val worker: GradeSyncWorker

    init {
        every { store.data } returns preferences
        coEvery { store.update(any()) } coAnswers {
            preferences.value = firstArg<(LocalPreferences) -> LocalPreferences>()(preferences.value)
        }
        every { academics.observe(any()) } returns session
        coEvery { profiles.load() } returns listOf(profile)
        every { notifications.canNotifyGrades() } returns true
        worker = GradeSyncWorker(mockk<Context>(relaxed = true), mockk<WorkerParameters>(relaxed = true),
            GradeSyncCheck(store, profiles, academics, notifications))
    }

    @Test
    fun `same university slots sync sequentially when the primary session expires`() = runTest {
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("other"))
        preferences.value = preferences.value.withAccount(AccountSlot.SECONDARY, secondary)
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } returns SyncResult.SessionExpired
        val change = GradeChange(CourseId("term", "SAMPLE", "1"), null, PublishedGrade(letter = "AA"), GradeChangeKind.PUBLISHED)
        coEvery { academics.refresh(secondary, profile, SyncTrigger.GRADE_CHECK) } returns SyncResult.Updated(listOf(change))
        assertEquals(Result.success(), worker.doWork())
        coVerifyOrder {
            academics.refresh(account, profile, SyncTrigger.GRADE_CHECK)
            academics.refresh(secondary, profile, SyncTrigger.GRADE_CHECK)
        }
        verify { notifications.gradesUpdated(AccountSlot.SECONDARY, any()) }
    }

    @Test
    fun `one notification covers new and updated grades from the Room diff`() = runTest {
        val course = CourseId("20261", "TEST101", "1")
        val previous = PublishedGrade(midterm = 60.0)
        val changes = listOf(
            GradeChange(course, null, previous, GradeChangeKind.PUBLISHED),
            GradeChange(course.copy(code = "TEST102"), previous, previous.copy(finalExam = 90.0), GradeChangeKind.UPDATED),
        )
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } returns SyncResult.Updated(changes)
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 1) { notifications.gradesUpdated(AccountSlot.PRIMARY, any()) }
    }

    @Test
    fun `published final reads its own average after sync and omits the unchanged midterm`() = runTest {
        val id = CourseId("20261", "TEST101", "1")
        val old = PublishedGrade(midterm = 80.0)
        val grade = old.copy(finalExam = 92.0)
        val course = Course(id, "Sentetik ders", grade = grade, exams = listOf(
            PublishedExam("midterm", "Vize", 80.0, classAverage = 55.0),
            PublishedExam("final", "Final", 92.0, classAverage = 68.75),
        ))
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } coAnswers {
            session.value = session.value.copy(data = AcademicSnapshot(courses = listOf(course)))
            SyncResult.Updated(listOf(GradeChange(id, old, grade, GradeChangeKind.UPDATED)))
        }
        val notices = slot<List<GradeNotice>>()
        assertEquals(Result.success(), worker.doWork())
        verify { notifications.gradesUpdated(AccountSlot.PRIMARY, capture(notices)) }
        assertEquals("Sentetik ders · Final açıklandı", notices.captured.single().title)
        assertEquals("Notun 92 · Sınıf ortalaması 68,75", notices.captured.single().message)
    }

    @Test
    fun `multiple exams preserve zero and omit absent averages without alerting on statistics alone`() {
        val id = CourseId("20261", "TEST101", "1")
        val course = Course(id, "Ders", grade = PublishedGrade(midterm = 80.0), exams = listOf(
            PublishedExam("midterm", "Vize", 80.0), PublishedExam("vize maz", "Vize Maz.", 0.0, classAverage = 0.0)))
        val after = AcademicSnapshot(courses = listOf(course))
        val notices = gradeNotices(AcademicSnapshot(), after, GradeDiff.compare(emptyList(), after.courses))
        assertEquals(listOf("Ders · Vize açıklandı · Notun 80",
            "Ders · Vize Maz. açıklandı · Notun 0 · Sınıf ortalaması 0"), notices.map { it.line })
        val updated = after.copy(courses = listOf(course.copy(exams = course.exams.map { it.copy(classAverage = 70.0) })))
        assertTrue(gradeNotices(after, updated, emptyList()).isEmpty())
        val corrected = after.copy(courses = listOf(course.copy(exams = listOf(course.exams.last().copy(score = 72.5)))))
        assertEquals("Ders · Vize Maz. güncellendi", gradeNotices(after, corrected, emptyList()).single().title)
    }

    @Test
    fun `no grade changes means no notification`() = runTest {
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } returns SyncResult.Updated(emptyList())
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY, any()) }
    }

    @Test
    fun `expiry stops silently until the account is active again`() = runTest {
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } coAnswers {
            session.value = session.value.copy(sync = SyncStatus(session = SessionStatus.EXPIRED))
            SyncResult.SessionExpired
        }
        assertEquals(Result.success(), worker.doWork())
        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 1) { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) }
        verify(exactly = 0) { notifications.gradesUpdated(any(), any()) }
        coVerify(exactly = 0) { store.update(any()) }
    }

    @Test
    fun `off demo absent expired and missing-cookie accounts never start a request`() = runTest {
        val configured = preferences.value
        for (settings in listOf(configured.copy(gradeCheckInterval = GradeCheckInterval.OFF),
            configured.copy(demoProfile = profile.id), configured.copy(accountId = null))) {
            preferences.value = settings
            assertEquals(Result.success(), worker.doWork())
        }
        preferences.value = configured
        session.value = session.value.copy(sync = SyncStatus(session = SessionStatus.EXPIRED))
        assertEquals(Result.success(), worker.doWork())
        session.value = session.value.copy(sync = SyncStatus(session = SessionStatus.COOKIE_MISSING))
        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 0) { academics.refresh(any(), any(), any()) }
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY, any()) }
    }

    @Test
    fun `permission blocked or preference changed during sync avoids delivery`() = runTest {
        val grade = GradeChange(CourseId("20261", "TEST101", "1"), null, PublishedGrade(letter = "AA"), GradeChangeKind.PUBLISHED)
        every { notifications.canNotifyGrades() } returns false
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } returns SyncResult.Updated(listOf(grade))
        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 1) { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) }
        every { notifications.canNotifyGrades() } returns true
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } coAnswers {
            preferences.value = preferences.value.copy(demoProfile = profile.id)
            SyncResult.Updated(listOf(grade))
        }
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY, any()) }
    }

    @Test
    fun `full background refresh follows the saved scope and never uses manual cooldown`() = runTest {
        preferences.value = preferences.value.copy(gradeCheckInterval = GradeCheckInterval.EVERY_FIFTEEN_MINUTES,
            fullBackgroundSync = true)
        coEvery { academics.refresh(account, profile, SyncTrigger.BACKGROUND) } returns SyncResult.Updated(emptyList())
        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 1) { academics.refresh(account, profile, SyncTrigger.BACKGROUND) }
        coVerify(exactly = 0) { academics.refresh(account, profile, SyncTrigger.MANUAL) }
    }

    @Test
    fun `old intervals retain their meaning and do not opt users into full refresh`() {
        val old = kotlinx.serialization.json.Json.decodeFromString<LocalPreferences>("""{"gradeCheckInterval":"HOURLY"}""")
        assertFalse(old.fullBackgroundSync)
        assertEquals(60L, old.gradeCheckInterval.minutes)
        assertEquals(listOf(15L, 30L, 60L, 180L, 360L, 720L), GradeCheckInterval.entries.filter { it.enabled }.map { it.minutes })
    }

    @Test
    fun `transient outages retry while permanent failures wait for the next period`() = runTest {
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } returnsMany listOf(
            SyncResult.Unavailable(SyncErrorCode.DNS_OR_OFFLINE),
            SyncResult.Unavailable(SyncErrorCode.http(503)),
            SyncResult.Unavailable(SyncErrorCode.http(403)),
            SyncResult.Unavailable(SyncErrorCode.PARSE_FAILED),
        )
        assertEquals(Result.retry(), worker.doWork())
        assertEquals(Result.retry(), worker.doWork())
        assertEquals(Result.success(), worker.doWork())
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY, any()) }
    }
}
