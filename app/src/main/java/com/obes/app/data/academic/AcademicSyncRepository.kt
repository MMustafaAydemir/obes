package com.obes.app.data.academic

import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.session.SessionChecks
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrl
import com.obes.app.data.remote.diagnoseSync
import com.obes.app.data.remote.ExamStatisticsCounts
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.data.remote.diagnoseExamStatistics
import com.obes.app.domain.academic.AnnouncementSourceType
import com.obes.app.domain.academic.ExamCalendar
import com.obes.app.domain.academic.AcademicRepository
import com.obes.app.domain.academic.AcademicSnapshot
import com.obes.app.domain.academic.Announcement
import com.obes.app.data.proliz.AnnouncementText
import com.obes.app.domain.academic.CachedAcademics
import com.obes.app.domain.academic.GradeChange
import com.obes.app.domain.academic.Course
import com.obes.app.domain.academic.calendarTerm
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
import kotlinx.coroutines.flow.first
import com.obes.app.domain.academic.activeCourses
import com.obes.app.domain.academic.forSnapshot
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
    suspend fun writePublicPage(account: StudyAccount, source: AnnouncementSourceType, departmentId: String?,
        page: Int, data: PublicPage, syncedAt: Long)
    suspend fun writeCalendar(account: StudyAccount, calendar: ExamCalendar)
    suspend fun writeAnnouncements(account: StudyAccount, items: List<Announcement>, syncedAt: Long, emptyNotice: Regex? = null): Set<String> = emptySet()
    suspend fun readAnnouncement(account: StudyAccount, externalKey: String): Announcement? = null
    suspend fun markAnnouncementRead(account: StudyAccount, externalKey: String) = Unit
    suspend fun writeAnnouncementDetail(account: StudyAccount, externalKey: String, detail: AnnouncementText): Boolean = false
}

internal sealed interface ExamAverageLookup {
    data object Unpublished : ExamAverageLookup
    data class NoTrigger(val courseHasTrigger: Boolean = false) : ExamAverageLookup
    data class ParseMiss(val availableTypesCount: Int = 0) : ExamAverageLookup
}

internal data class FetchedExamAverage(val value: Double, val inline: Boolean, val computed: Boolean = false) : ExamAverageLookup

internal fun interface ObsAcademicSource {
    suspend fun hasProtectedAccess(account: StudyAccount.Real, profile: UniversityProfile): Boolean = false
    suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot
    suspend fun fetchGrades(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot = fetch(account, profile)
    suspend fun fetchExamAverage(
        account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examId: String,
        savePostBack: suspend (List<String>, ExamPostBack) -> Unit = { _, _ -> },
    ): ExamAverageLookup = fetchExamAverages(account, profile, course, setOf(examId), savePostBack)[examId]
        ?: ExamAverageLookup.NoTrigger()

    suspend fun fetchExamAverages(
        account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examIds: Set<String>,
        savePostBack: suspend (List<String>, ExamPostBack) -> Unit = { _, _ -> },
    ): Map<String, ExamAverageLookup> = emptyMap()
}

internal fun interface DemoAcademicSource {
    suspend fun load(profile: UniversityProfile): AcademicSnapshot
    suspend fun loadCalendar(profile: UniversityProfile): ExamCalendar? = null
    suspend fun loadAnnouncements(profile: UniversityProfile): List<Announcement> = emptyList()
}

internal class AcademicSyncRepository(
    private val cache: AcademicCache,
    private val remote: ObsAcademicSource,
    private val demo: DemoAcademicSource,
    private val report: (SyncDiagnostic) -> Unit = {},
    private val announcements: AnnouncementSource? = null,
    private val reportAnnouncements: (AnnouncementDiagnostic) -> Unit = {},
    private val publicAnnouncements: PublicAnnouncementSource = UniversityAnnouncementSource(),
    private val calendars: DepartmentCalendar? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : AcademicRepository {
    private val active = ConcurrentHashMap<StudyAccount, Mutex>()
    private val sessionChecks = SessionChecks()

    override fun observe(account: StudyAccount): Flow<CachedAcademics> = cache.observe(account)

    override suspend fun enableDemo(profile: UniversityProfile): StudyAccount.Demo {
        val account = StudyAccount.Demo(profile.id)
        active.computeIfAbsent(account) { Mutex() }.withLock {
            cache.commit(account, demo.load(profile), now(), profile.grading)
            demo.loadCalendar(profile)?.let { cache.writeCalendar(account, it.copy(syncedAt = now())) }
            val items = demo.loadAnnouncements(profile)
            if (items.isNotEmpty()) cache.writeAnnouncements(account, items, now())
        }
        return account
    }

    override suspend fun endSession(account: StudyAccount.Real) {
        sessionChecks.invalidate(account)
        // Drain any previous OBS read before the caller removes the old cookie jar.
        active.computeIfAbsent(account) { Mutex() }.withLock {
            cache.setSession(account, SessionStatus.UNKNOWN)
        }
    }

    override suspend fun canResumeSession(account: StudyAccount.Real, profile: UniversityProfile): Boolean {
        require(account.profileId == profile.id)
        return sessionChecks.verify(account) {
            active.computeIfAbsent(account) { Mutex() }.withLock {
                when (cache.status(account).session) {
                    SessionStatus.ACTIVE -> true
                    SessionStatus.UNKNOWN -> false
                    SessionStatus.COOKIE_MISSING, SessionStatus.EXPIRED -> try {
                        val valid = remote.hasProtectedAccess(account, profile)
                        currentCoroutineContext().ensureActive()
                        if (valid) cache.setSession(account, SessionStatus.ACTIVE)
                        valid
                    } catch (failure: IOException) {
                        currentCoroutineContext().ensureActive()
                        val code = diagnoseSync(profile, failure).code
                        if (!recordLoginFailure(account, code)) throw failure
                        false
                    }
                }
            }
        }
    }

    override suspend fun markSignedIn(account: StudyAccount.Real) {
        sessionChecks.invalidate(account)
        active.computeIfAbsent(account) { Mutex() }.withLock { cache.setSession(account, SessionStatus.ACTIVE) }
    }

    override suspend fun resumeAfterSignIn(account: StudyAccount.Real, profile: UniversityProfile): SyncResult {
        require(account.profileId == profile.id)
        sessionChecks.invalidate(account)
        return active.computeIfAbsent(account) { Mutex() }.withLock {
            cache.setSession(account, SessionStatus.ACTIVE)
            refreshLocked(account, profile, SyncTrigger.BACKGROUND)
        }
    }

    override suspend fun clearCache(account: StudyAccount) {
        if (account is StudyAccount.Real) sessionChecks.invalidate(account)
        active.computeIfAbsent(account) { Mutex() }.withLock { cache.clear(account) }
    }

    override suspend fun refreshPublicAnnouncements(
        account: StudyAccount, profile: UniversityProfile, source: AnnouncementSourceType,
        departmentId: String?, manual: Boolean, append: Boolean,
    ): SyncResult {
        require(account.profileId == profile.id && source != AnnouncementSourceType.OBS)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return SyncResult.InProgress
        try {
            val cached = cache.observe(account).first()
            val scope = departmentId.takeIf { source == AnnouncementSourceType.DEPARTMENT }
            if (account is StudyAccount.Real && source == AnnouncementSourceType.DEPARTMENT &&
                (scope == null || scope != cached.examCalendar?.departmentId))
                return SyncResult.Unavailable(SyncErrorCode.PARSE_FAILED)
            val old = cached.webAnnouncements[source]?.takeIf { it.departmentId == scope }
            if (append && old?.nextUrl == null) return SyncResult.Updated(emptyList())
            if (manual && !append && account is StudyAccount.Real) {
                val remaining = reserveManual(account)
                if (remaining > 0) return SyncResult.Cooldown(remaining)
            }
            val page = if (append) checkNotNull(old).page + 1 else 1
            val data = try {
                if (account is StudyAccount.Demo) demoPublicPage(source)
                else publicAnnouncements.fetch(profile, source, scope, page, old?.nextUrl?.takeIf { append })
            } catch (_: IOException) {
                return SyncResult.Unavailable(SyncErrorCode.NETWORK_IO)
            }
            cache.writePublicPage(account, source, scope, page, data, now())
            return SyncResult.Updated(emptyList())
        } finally {
            lock.unlock()
        }
    }

    override suspend fun selectDepartment(account: StudyAccount.Real, profile: UniversityProfile, id: String) {
        require(account.profileId == profile.id)
        val directory = requireNotNull(profile.calendar)
        require(directory.departments.any { it.id == id })
        active.computeIfAbsent(account) { Mutex() }.withLock {
            val current = cache.observe(account).first()
            if (current.examCalendar?.departmentId != id) {
                val calendar = ExamCalendar("", "", directory.zoneId, emptyList(), 0, id).forSnapshot(current.data)
                cache.writeCalendar(account, calendar.copy(enrollment = current.examCalendar?.enrollment))
            }
        }
    }

    override suspend fun refreshCalendar(
        account: StudyAccount.Real, profile: UniversityProfile, manual: Boolean,
    ): SyncResult {
        require(account.profileId == profile.id)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return SyncResult.InProgress
        try {
            if (cache.observe(account).first().examCalendar?.departmentId == null)
                return SyncResult.Unavailable(SyncErrorCode.PARSE_FAILED)
            if (manual) {
                val remaining = reserveManual(account)
                if (remaining > 0) return SyncResult.Cooldown(remaining)
            }
            return refreshCalendarLocked(account, profile)
        } finally {
            lock.unlock()
        }
    }

    private suspend fun refreshCalendarLocked(account: StudyAccount.Real, profile: UniversityProfile): SyncResult {
        val current = cache.observe(account).first()
        val config = profile.calendar ?: return SyncResult.Unavailable(SyncErrorCode.PARSE_FAILED)
        val previous = current.examCalendar?.forSnapshot(current.data)
        val courses = previous?.activeCourses(current.data).orEmpty()
        if (previous == null || config.departments.none { it.id == previous.departmentId } ||
            courses.isEmpty() || calendars == null) return SyncResult.Unavailable(SyncErrorCode.PARSE_FAILED)
        val calendar = try {
            calendars.fetch(config, previous, courses)
        } catch (_: IOException) {
            return SyncResult.Unavailable(SyncErrorCode.NETWORK_IO)
        }
        if (calendar.incomplete) {
            cache.writeCalendar(account, calendar.copy(syncedAt = previous.syncedAt, checkedAt = now()))
            return SyncResult.Unavailable(SyncErrorCode.PARSE_FAILED)
        }
        cache.writeCalendar(account, calendar.copy(syncedAt = now(), checkedAt = 0))
        return SyncResult.Updated(emptyList())
    }

    override suspend fun refreshAnnouncements(
        account: StudyAccount.Real, profile: UniversityProfile, manual: Boolean,
    ): SyncResult {
        require(account.profileId == profile.id)
        sessionChecks.awaitPending(account)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return SyncResult.InProgress
        try {
            if (cache.status(account).session.requiresLogin) return SyncResult.SessionExpired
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
        sessionChecks.awaitPending(account)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return SyncResult.InProgress
        try {
            val cached = cache.readAnnouncement(account, externalKey)
                ?: return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
            if (cached.content != null) return SyncResult.Updated(emptyList())
            if (cache.status(account).session.requiresLogin) return SyncResult.SessionExpired
            val source = announcements ?: return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
            val detail = ProtectedRead(account, profile).run { source.detail(account, profile, cached) }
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

    private suspend fun refreshAnnouncementsLocked(
        account: StudyAccount.Real, profile: UniversityProfile, read: ProtectedRead = ProtectedRead(account, profile),
    ): SyncResult {
        val source = announcements ?: return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
        if (profile.announcements == null) return SyncResult.Unavailable(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
        reportAnnouncements(AnnouncementDiagnostic.Start(account.slot))
        return try {
            val items = read.run { source.fetch(account, profile) }
            val keys = cache.writeAnnouncements(account, items, now(), profile.announcements.emptyNoticePattern?.let(::Regex))
            SyncResult.Updated(emptyList(), keys)
        } catch (failure: IOException) {
            announcementFailure(account, failure)
        }
    }

    // Invoked under the account lock. Reopen a read from scratch, never replay a WebForms POST.
    // A sync involving several pages and exam statistics has just one recovery attempt.
    private inner class ProtectedRead(
        val account: StudyAccount.Real, val profile: UniversityProfile,
    ) {
        private var checked = false

        suspend fun <T> run(read: suspend () -> T): T = try {
            read()
        } catch (failure: SessionExpiredException) {
            val path = failure.trace?.request?.encodedPath ?: throw failure
            val grades = profile.pageUrl("grades")?.toHttpUrl()?.encodedPath
            val shell = profile.sessionRefererPath?.let(profile::resolvePath)?.toHttpUrl()?.encodedPath
            if (checked || path.equals(grades, true) || path.equals(shell, true) ||
                path.equals(profile.loginUrl.toHttpUrl().encodedPath, true)) throw failure
            checked = true
            if (!remote.hasProtectedAccess(account, profile)) throw failure
            currentCoroutineContext().ensureActive()
            read()
        }
    }

    private suspend fun recordLoginFailure(account: StudyAccount.Real, code: SyncErrorCode): Boolean {
        val status = when (code) {
            SyncErrorCode.COOKIE_MISSING -> SessionStatus.COOKIE_MISSING
            SyncErrorCode.SESSION_EXPIRED -> SessionStatus.EXPIRED
            else -> return false
        }
        cache.setSession(account, status)
        return true
    }

    private suspend fun announcementFailure(account: StudyAccount.Real, failure: IOException): SyncResult {
        val code = diagnoseExamStatistics(failure, account.slot).code
        reportAnnouncements(AnnouncementDiagnostic.Failed(account.slot, code))
        return if (recordLoginFailure(account, code)) {
            SyncResult.SessionExpired
        } else SyncResult.Unavailable(code)
    }

    override suspend fun fetchExamAverage(
        account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examId: String, force: Boolean,
    ): ExamAverageResult {
        require(account.profileId == profile.id)
        sessionChecks.awaitPending(account)
        val lock = active.computeIfAbsent(account) { Mutex() }
        if (!lock.tryLock()) return ExamAverageResult.InProgress
        return try {
            val exam = cache.readExam(account, course, examId) ?: return ExamAverageResult.NotFound
            if (!force && exam.classAverage != null) return ExamAverageResult.Cached
            if (cache.status(account).session.requiresLogin) return ExamAverageResult.SessionExpired
            if (profile.pages["grades"]?.examStatistics == null) return ExamAverageResult.NotFound
            if (force) {
                val remaining = reserveManual(account)
                if (remaining > 0) return ExamAverageResult.Cooldown(remaining)
            }
            val fetched = ProtectedRead(account, profile).run {
                remote.fetchExamAverage(account, profile, course, examId) { exams, postBack ->
                    cache.writeExamPostBack(account, course, exams, postBack)
                }
            }
            when (fetched) {
                ExamAverageLookup.Unpublished -> ExamAverageResult.Unpublished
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
            if (recordLoginFailure(account, code)) {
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
        sessionChecks.awaitPending(account)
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
        if (cache.status(account).session.requiresLogin) return SyncResult.SessionExpired
        if (trigger == SyncTrigger.MANUAL) {
            val remaining = reserveManual(account)
            if (remaining > 0) return SyncResult.Cooldown(remaining)
        }
        val read = ProtectedRead(account, profile)
        val snapshot = try {
            read.run {
                if (trigger == SyncTrigger.GRADE_CHECK) remote.fetchGrades(account, profile)
                else remote.fetch(account, profile)
            }
        } catch (failure: IOException) {
            val diagnostic = diagnoseSync(profile, failure).copy(slot = account.slot)
            report(diagnostic)
            recordLoginFailure(account, diagnostic.code)
            return if (diagnostic.code == SyncErrorCode.SESSION_EXPIRED) SyncResult.SessionExpired
            else SyncResult.Unavailable(diagnostic.code)
        }
        val statistics = profile.pages["grades"]?.examStatistics
        val previous = if (statistics != null && snapshot.courses.any { it.exams.any(PublishedExam::hasDetail) }) {
            cache.observe(account).first().data.courses.associateBy(Course::id)
        } else emptyMap()
        val changes = cache.commit(account, snapshot, now(), profile.grading)
        if (statistics != null) {
            val graded = snapshot.courses.filter { it.grade != null }
            examDiagnostic(account, SyncErrorCode.GRADES_TRIGGER_SUMMARY,
                ExamStatisticsCounts(graded.size, graded.count { course -> course.exams.any(PublishedExam::hasDetail) },
                    graded.sumOf { it.exams.size }))
            syncExamAverages(account, profile, snapshot, previous, trigger, read)?.let { return it }
        }
        if (trigger != SyncTrigger.GRADE_CHECK && calendars != null && profile.calendar != null)
            refreshCalendarLocked(account, profile)
        if (trigger != SyncTrigger.GRADE_CHECK && announcements != null && profile.announcements != null &&
            refreshAnnouncementsLocked(account, profile, read) == SyncResult.SessionExpired) return SyncResult.SessionExpired
        return SyncResult.Updated(changes)
    }

    // The caller holds the account lock. Commit each result before moving on to the next course.
    private suspend fun syncExamAverages(
        account: StudyAccount.Real, profile: UniversityProfile, snapshot: AcademicSnapshot,
        previous: Map<CourseId, Course>, trigger: SyncTrigger, read: ProtectedRead,
    ): SyncResult.SessionExpired? {
        val current = snapshot.calendarTerm()
        for (course in snapshot.courses.filter { it.grade != null }.sortedByDescending { it.id.term == current }) {
            val old = previous[course.id]?.exams.orEmpty().associateBy(PublishedExam::id)
            val refreshCurrent = trigger == SyncTrigger.MANUAL && course.id.term == current
            val requested = course.exams.filter { exam ->
                val prior = old[exam.id]
                exam.hasDetail && exam.classAverage == null &&
                    (refreshCurrent || prior?.classAverage == null || prior.score != exam.score)
            }.mapTo(linkedSetOf(), PublishedExam::id)
            if (requested.isEmpty()) continue
            val results = try {
                read.run { remote.fetchExamAverages(account, profile, course.id, requested) }
            } catch (failure: IOException) {
                val diagnostic = diagnoseExamStatistics(failure, account.slot)
                report(diagnostic)
                if (recordLoginFailure(account, diagnostic.code)) return SyncResult.SessionExpired
                if (diagnostic.code.isConnectionFailure || (failure as? ObsAccessException)?.trace?.status == 429) break
                continue
            }
            for ((id, result) in results) {
                if (id !in requested) continue
                if (result is ExamAverageLookup.ParseMiss) {
                    examDiagnostic(account, SyncErrorCode.EXAM_AVG_PARSE_MISS, requestedType = id,
                        availableTypesCount = result.availableTypesCount)
                }
                if (result !is FetchedExamAverage) continue
                if (cache.writeExamAverage(account, course.id, id, result.value)) {
                    examDiagnostic(account, SyncErrorCode.EXAM_AVG_AUTO_SAVED, computed = result.computed)
                } else examDiagnostic(account, SyncErrorCode.EXAM_AVG_CACHE_MISS)
            }
        }
        return null
    }
}
