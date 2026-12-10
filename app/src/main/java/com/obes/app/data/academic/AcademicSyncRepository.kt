package com.obes.app.data.academic

import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.diagnoseSync
import com.obes.app.data.remote.ExamStatisticsCounts
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.data.remote.diagnoseExamStatistics
import com.obes.app.domain.academic.AcademicRepository
import com.obes.app.domain.academic.AcademicSnapshot
import com.obes.app.domain.academic.Announcement
import com.obes.app.data.proliz.AnnouncementText
import com.obes.app.domain.academic.CachedAcademics
import com.obes.app.domain.academic.GradeChange
import com.obes.app.domain.academic.CourseId
import com.obes.app.domain.academic.ExamAverageResult
import com.obes.app.domain.academic.PublishedExam
import com.obes.app.domain.academic.ExamPostBack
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
    suspend fun readExam(account: StudyAccount.Real, course: CourseId, examId: String): PublishedExam?
    suspend fun writeExamAverage(account: StudyAccount.Real, course: CourseId, examId: String, average: Double): Boolean
    suspend fun writeExamPostBack(account: StudyAccount.Real, course: CourseId, exams: List<String>, postBack: ExamPostBack) = Unit
    suspend fun writeAnnouncements(account: StudyAccount, items: List<Announcement>, syncedAt: Long, emptyNotice: Regex? = null): Set<String> = emptySet()
    suspend fun readAnnouncement(account: StudyAccount, externalKey: String): Announcement? = null
    suspend fun markAnnouncementRead(account: StudyAccount, externalKey: String) = Unit
    suspend fun writeAnnouncementDetail(account: StudyAccount, externalKey: String, detail: AnnouncementText): Boolean = false
}

internal sealed interface ExamAverageLookup {
    data class NoTrigger(val courseHasTrigger: Boolean = false) : ExamAverageLookup
    data class ParseMiss(val availableTypesCount: Int = 0) : ExamAverageLookup
}

internal data class FetchedExamAverage(val value: Double, val inline: Boolean, val computed: Boolean = false) : ExamAverageLookup

internal fun interface ObsAcademicSource {
    suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot
    suspend fun fetchGrades(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot = fetch(account, profile)
    suspend fun fetchExamAverage(
        account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examId: String,
        savePostBack: suspend (List<String>, ExamPostBack) -> Unit = { _, _ -> },
    ): ExamAverageLookup = ExamAverageLookup.NoTrigger()
}

internal fun interface DemoAcademicSource {
    suspend fun load(profile: UniversityProfile): AcademicSnapshot
    suspend fun loadAnnouncements(profile: UniversityProfile): List<Announcement> = emptyList()
}

internal class AcademicSyncRepository(
    private val cache: AcademicCache,
    private val remote: ObsAcademicSource,
    private val demo: DemoAcademicSource,
    private val report: (SyncDiagnostic) -> Unit = {},
    private val announcements: AnnouncementSource? = null,
    private val reportAnnouncements: (AnnouncementDiagnostic) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) : AcademicRepository {
    private val active = ConcurrentHashMap<StudyAccount, Mutex>()

    override fun observe(account: StudyAccount): Flow<CachedAcademics> = cache.observe(account)

    override suspend fun enableDemo(profile: UniversityProfile): StudyAccount.Demo {
        val account = StudyAccount.Demo(profile.id)
        active.computeIfAbsent(account) { Mutex() }.withLock {
            cache.commit(account, demo.load(profile), now(), profile.grading)
            val items = demo.loadAnnouncements(profile)
            if (items.isNotEmpty()) cache.writeAnnouncements(account, items, now())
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

    override suspend fun refreshAnnouncements(
        account: StudyAccount.Real, profile: UniversityProfile, manual: Boolean,
    ): SyncResult {
        require(account.profileId == profile.id)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return SyncResult.InProgress
        try {
            if (cache.status(account).session == SessionStatus.EXPIRED) return SyncResult.SessionExpired
            if (manual) {
                val remaining = reserveManual(account)
                if (remaining > 0) return SyncResult.Cooldown(remaining)
            }
            return refreshAnnouncementsLocked(account, profile)
        } finally {
            lock.unlock()
        }
    }

    override suspend fun markAnnouncementRead(account: StudyAccount, externalKey: String) =
        cache.markAnnouncementRead(account, externalKey)

    override suspend fun loadAnnouncementDetail(
        account: StudyAccount.Real, profile: UniversityProfile, externalKey: String,
    ): SyncResult {
        require(account.profileId == profile.id)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return SyncResult.InProgress
        try {
            val cached = cache.readAnnouncement(account, externalKey)
                ?: return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
            if (cached.content != null) return SyncResult.Updated(emptyList())
            if (cache.status(account).session == SessionStatus.EXPIRED) return SyncResult.SessionExpired
            val source = announcements ?: return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
            val detail = source.detail(account, profile, cached)
            if (!cache.writeAnnouncementDetail(account, externalKey, detail)) {
                return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
            }
            reportAnnouncements(AnnouncementDiagnostic.DetailFetched(account.slot))
            return SyncResult.Updated(emptyList())
        } catch (failure: IOException) {
            return announcementFailure(account, failure)
        } finally {
            lock.unlock()
        }
    }

    private suspend fun refreshAnnouncementsLocked(account: StudyAccount.Real, profile: UniversityProfile): SyncResult {
        val source = announcements ?: return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
        if (profile.announcements == null) return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
        reportAnnouncements(AnnouncementDiagnostic.Start(account.slot))
        return try {
            val keys = cache.writeAnnouncements(account, source.fetch(account, profile), now(), profile.announcements.emptyNoticePattern?.let(::Regex))
            SyncResult.Updated(emptyList(), keys)
        } catch (failure: IOException) {
            announcementFailure(account, failure)
        }
    }

    private suspend fun announcementFailure(account: StudyAccount.Real, failure: IOException): SyncResult {
        val code = diagnoseExamStatistics(failure, account.slot).code
        reportAnnouncements(AnnouncementDiagnostic.Failed(account.slot, code))
        return if (code == SyncErrorCode.SESSION_EXPIRED || code == SyncErrorCode.COOKIE_MISSING) {
            cache.setSession(account, SessionStatus.EXPIRED)
            SyncResult.SessionExpired
        } else SyncResult.Unavailable(code)
    }

    override suspend fun fetchExamAverage(
        account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examId: String, force: Boolean,
    ): ExamAverageResult {
        require(account.profileId == profile.id)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return ExamAverageResult.InProgress
        return try {
            val exam = cache.readExam(account, course, examId) ?: return ExamAverageResult.NotFound
            if (!force && exam.classAverage != null) return ExamAverageResult.Cached
            if (cache.status(account).session == SessionStatus.EXPIRED) return ExamAverageResult.SessionExpired
            if (profile.pages["grades"]?.examStatistics == null) return ExamAverageResult.NotFound
            if (force) {
                val remaining = reserveManual(account)
                if (remaining > 0) return ExamAverageResult.Cooldown(remaining)
            }
            val fetched = remote.fetchExamAverage(account, profile, course, examId) { exams, postBack ->
                cache.writeExamPostBack(account, course, exams, postBack)
            }
            when (fetched) {
                is ExamAverageLookup.NoTrigger -> {
                    examDiagnostic(account, SyncErrorCode.EXAM_AVG_NO_TRIGGER, courseHasTrigger = fetched.courseHasTrigger)
                    ExamAverageResult.NotFound
                }
                is ExamAverageLookup.ParseMiss -> {
                    examDiagnostic(account, SyncErrorCode.EXAM_AVG_PARSE_MISS, requestedType = examId,
                        availableTypesCount = fetched.availableTypesCount)
                    ExamAverageResult.Unavailable(SyncErrorCode.EXAM_AVG_PARSE_MISS)
                }
                is FetchedExamAverage -> {
                    val code = if (fetched.inline) SyncErrorCode.EXAM_AVG_INLINE_PARSED
                        else SyncErrorCode.EXAM_AVG_DETAIL_FETCHED
                    examDiagnostic(account, code, computed = fetched.computed.takeUnless { fetched.inline })
                    if (cache.writeExamAverage(account, course, examId, fetched.value)) ExamAverageResult.Updated
                    else {
                        examDiagnostic(account, SyncErrorCode.EXAM_AVG_CACHE_MISS)
                        ExamAverageResult.NotFound
                    }
                }
            }
        } catch (failure: IOException) {
            val diagnostic = diagnoseExamStatistics(failure, account.slot)
            report(diagnostic)
            val code = diagnostic.code
            if (code == SyncErrorCode.SESSION_EXPIRED || code == SyncErrorCode.COOKIE_MISSING) {
                cache.setSession(account, SessionStatus.EXPIRED)
                ExamAverageResult.SessionExpired
            } else ExamAverageResult.Unavailable(code)
        } finally {
            lock.unlock()
        }
    }

    private fun examDiagnostic(
        account: StudyAccount.Real, code: SyncErrorCode, counts: ExamStatisticsCounts? = null,
        courseHasTrigger: Boolean? = null, requestedType: String? = null, availableTypesCount: Int? = null, computed: Boolean? = null,
    ) {
        report(SyncDiagnostic(code, "-", null, null, null, account.slot, examCounts = counts,
            courseHasTrigger = courseHasTrigger, requestedExamType = requestedType,
            availableExamTypes = availableTypesCount, computedExamAverage = computed))
    }

    private suspend fun reserveManual(account: StudyAccount.Real): Long {
        val started = now()
        return cache.reserveManual(account, started, started + MANUAL_COOLDOWN_MS)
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
            val remaining = reserveManual(account)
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
        val changes = cache.commit(account, snapshot, now(), profile.grading)
        if (profile.pages["grades"]?.examStatistics != null) {
            val graded = snapshot.courses.filter { it.grade != null }
            examDiagnostic(account, SyncErrorCode.GRADES_TRIGGER_SUMMARY,
                ExamStatisticsCounts(graded.size, graded.count { course -> course.exams.any(PublishedExam::hasDetail) },
                    graded.sumOf { it.exams.size }))
        }
        if (trigger != SyncTrigger.GRADE_CHECK && announcements != null && profile.announcements != null &&
            refreshAnnouncementsLocked(account, profile) == SyncResult.SessionExpired) return SyncResult.SessionExpired
        return SyncResult.Updated(changes)
    }
}
