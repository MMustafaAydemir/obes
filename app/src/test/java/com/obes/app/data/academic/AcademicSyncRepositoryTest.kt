package com.obes.app.data.academic

import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.*
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AcademicSyncRepositoryTest {
    private val profile = samsunProfile()
    private val real = StudyAccount.Real(profile.id, "private-account")
    private val course = Course(CourseId("20261", "DEMO101", "1"), "Course", 3.0, grade = PublishedGrade(letter = "BB"))
    private val realSnapshot = AcademicSnapshot(courses = listOf(course))
    private var time = 10_000L
    private val cache = MemoryAcademicCache()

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
    fun `missing cookies preserve the snapshot and allow reauthentication`() = runTest {
        cache.commit(real, realSnapshot, time, profile.grading)
        val repository = repository { throw ObsAccessException(SyncErrorCode.COOKIE_MISSING) }
        assertEquals(SyncResult.Unavailable(SyncErrorCode.COOKIE_MISSING), repository.refresh(real, profile))
        val cached = repository.observe(real).first()
        assertEquals(realSnapshot, cached.data)
        assertEquals(SessionStatus.EXPIRED, cached.sync.session)
        assertEquals(time, cached.sync.lastSuccessAt)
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
            cell.value = CachedAcademics(snapshot, cell.value.sync.copy(lastSuccessAt = now, session = status))
            return changes
        }
    }
}
