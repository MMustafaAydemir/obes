package com.obes.app.data.background

import android.content.Context
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.data.samsunProfile
import com.obes.app.data.session.ObsCookieStore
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
    private val cookies = mockk<ObsCookieStore>()
    private val notifications = mockk<GradeNotifications>(relaxed = true)
    private val worker: GradeSyncWorker

    init {
        every { store.data } returns preferences
        coEvery { store.update(any()) } coAnswers {
            preferences.value = firstArg<(LocalPreferences) -> LocalPreferences>()(preferences.value)
        }
        every { academics.observe(any()) } returns session
        coEvery { profiles.load() } returns listOf(profile)
        coEvery { cookies.hasSession(profile, any()) } returns true
        every { notifications.canNotifyGrades() } returns true
        every { notifications.canNotifyExpiry() } returns true
        worker = GradeSyncWorker(mockk<Context>(relaxed = true), mockk<WorkerParameters>(relaxed = true),
            GradeSyncCheck(store, profiles, academics, cookies, notifications))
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
        verify { notifications.sessionExpired(AccountSlot.PRIMARY); notifications.gradesUpdated(AccountSlot.SECONDARY) }
        assertEquals(account.localId, preferences.value.expiryNotice(AccountSlot.PRIMARY))
        assertNull(preferences.value.expiryNotice(AccountSlot.SECONDARY))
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
        verify(exactly = 1) { notifications.gradesUpdated(AccountSlot.PRIMARY) }
        verify(exactly = 0) { notifications.sessionExpired(AccountSlot.PRIMARY) }
    }

    @Test
    fun `no grade changes means no notification`() = runTest {
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } returns SyncResult.Updated(emptyList())
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY) }
        verify(exactly = 0) { notifications.sessionExpired(AccountSlot.PRIMARY) }
    }

    @Test
    fun `expired session alerts once until a new login`() = runTest {
        coEvery { academics.refresh(any(), profile, SyncTrigger.GRADE_CHECK) } coAnswers {
            session.value = session.value.copy(sync = SyncStatus(session = SessionStatus.EXPIRED))
            SyncResult.SessionExpired
        }
        assertEquals(Result.success(), worker.doWork())
        assertEquals(account.localId, preferences.value.expiryNoticeAccountId)
        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 1) { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) }
        // A stale active snapshot must not send another alert for the same login.
        session.value = session.value.copy(sync = SyncStatus(session = SessionStatus.ACTIVE))
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 1) { notifications.sessionExpired(AccountSlot.PRIMARY) }

        preferences.value = preferences.value.copy(accountId = "new-login", expiryNoticeAccountId = null)
        session.value = session.value.copy(sync = SyncStatus(session = SessionStatus.ACTIVE))
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 2) { notifications.sessionExpired(AccountSlot.PRIMARY) }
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
        session.value = session.value.copy(sync = SyncStatus(session = SessionStatus.ACTIVE))
        coEvery { cookies.hasSession(profile, account.localId) } returns false
        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 0) { academics.refresh(any(), any(), any()) }
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY) }
        verify(exactly = 0) { notifications.sessionExpired(AccountSlot.PRIMARY) }
    }

    @Test
    fun `permission blocked or preference changed during sync avoids delivery`() = runTest {
        every { notifications.canNotifyGrades() } returns false
        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 0) { academics.refresh(any(), any(), any()) }
        every { notifications.canNotifyGrades() } returns true
        val grade = GradeChange(CourseId("20261", "TEST101", "1"), null, PublishedGrade(letter = "AA"), GradeChangeKind.PUBLISHED)
        coEvery { academics.refresh(account, profile, SyncTrigger.GRADE_CHECK) } coAnswers {
            preferences.value = preferences.value.copy(demoProfile = profile.id)
            SyncResult.Updated(listOf(grade))
        }
        assertEquals(Result.success(), worker.doWork())
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY) }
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
        verify(exactly = 0) { notifications.gradesUpdated(AccountSlot.PRIMARY) }
    }
}
