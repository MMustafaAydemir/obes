package com.obes.app.data.academic

import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.diagnoseSync
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.domain.academic.AcademicRepository
import com.obes.app.domain.academic.AcademicSnapshot
import com.obes.app.domain.academic.CachedAcademics
import com.obes.app.domain.academic.GradeChange
import com.obes.app.domain.academic.GradingPolicy
import com.obes.app.domain.academic.MANUAL_COOLDOWN_MS
import com.obes.app.domain.academic.SessionStatus
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.academic.SyncResult
import com.obes.app.domain.academic.SyncStatus
import com.obes.app.domain.academic.SyncTrigger
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface AcademicCache {
    fun observe(account: StudyAccount): Flow<CachedAcademics>
    suspend fun status(account: StudyAccount): SyncStatus
    suspend fun setSession(account: StudyAccount.Real, session: SessionStatus)
    suspend fun reserveManual(account: StudyAccount.Real, now: Long, retryAt: Long): Long
    suspend fun commit(account: StudyAccount, snapshot: AcademicSnapshot, now: Long, policy: GradingPolicy): List<GradeChange>
    suspend fun clear(account: StudyAccount)
}

internal fun interface ObsAcademicSource {
    suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot
    suspend fun fetchGrades(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot = fetch(account, profile)
}

internal fun interface DemoAcademicSource {
    suspend fun load(profile: UniversityProfile): AcademicSnapshot
}

internal class AcademicSyncRepository(
    private val cache: AcademicCache,
    private val remote: ObsAcademicSource,
    private val demo: DemoAcademicSource,
    private val report: (SyncDiagnostic) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) : AcademicRepository {
    private val active = ConcurrentHashMap<StudyAccount, Mutex>()

    override fun observe(account: StudyAccount): Flow<CachedAcademics> = cache.observe(account)

    override suspend fun enableDemo(profile: UniversityProfile): StudyAccount.Demo {
        val account = StudyAccount.Demo(profile.id)
        active.computeIfAbsent(account) { Mutex() }.withLock {
            cache.commit(account, demo.load(profile), now(), profile.grading)
        }
        return account
    }

    override suspend fun markSignedIn(account: StudyAccount.Real) {
        active.computeIfAbsent(account) { Mutex() }.withLock { cache.setSession(account, SessionStatus.ACTIVE) }
    }

    override suspend fun resumeAfterSignIn(account: StudyAccount.Real, profile: UniversityProfile): SyncResult {
        require(account.profileId == profile.id)
        return active.computeIfAbsent(account) { Mutex() }.withLock {
            cache.setSession(account, SessionStatus.ACTIVE)
            refreshLocked(account, profile, SyncTrigger.BACKGROUND)
        }
    }

    override suspend fun clearCache(account: StudyAccount) {
        active.computeIfAbsent(account) { Mutex() }.withLock { cache.clear(account) }
    }

    override suspend fun refresh(
        account: StudyAccount.Real,
        profile: UniversityProfile,
        trigger: SyncTrigger,
    ): SyncResult {
        require(account.profileId == profile.id)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return SyncResult.InProgress
        return try {
            refreshLocked(account, profile, trigger)
        } finally {
            lock.unlock()
        }
    }

    private suspend fun refreshLocked(
        account: StudyAccount.Real,
        profile: UniversityProfile,
        trigger: SyncTrigger,
    ): SyncResult {
        if (cache.status(account).session == SessionStatus.EXPIRED) return SyncResult.SessionExpired
        if (trigger == SyncTrigger.MANUAL) {
            val started = now()
            val remaining = cache.reserveManual(account, started, started + MANUAL_COOLDOWN_MS)
            if (remaining > 0) return SyncResult.Cooldown(remaining)
        }
        val snapshot = try {
            if (trigger == SyncTrigger.GRADE_CHECK) remote.fetchGrades(account, profile)
            else remote.fetch(account, profile)
        } catch (failure: SessionExpiredException) {
            report(diagnoseSync(profile, failure).copy(slot = account.slot))
            cache.setSession(account, SessionStatus.EXPIRED)
            return SyncResult.SessionExpired
        } catch (failure: IOException) {
            val diagnostic = diagnoseSync(profile, failure).copy(slot = account.slot)
            report(diagnostic)
            if (diagnostic.code == SyncErrorCode.COOKIE_MISSING) {
                cache.setSession(account, SessionStatus.EXPIRED)
            }
            return SyncResult.Unavailable(diagnostic.code)
        }
        return SyncResult.Updated(cache.commit(account, snapshot, now(), profile.grading))
    }
}
