package com.obes.app.domain.academic

import com.obes.app.domain.profile.UniversityProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
enum class AccountSlot {
    PRIMARY, SECONDARY;

    fun accountId(uuid: String): String = if (this == SECONDARY) "secondary:$uuid" else uuid

    companion object {
        internal fun forAccountId(id: String): AccountSlot = if (id.startsWith("secondary:")) SECONDARY else PRIMARY
    }
}

sealed interface StudyAccount {
    val profileId: String

    data class Real(override val profileId: String, val localId: String) : StudyAccount {
        val slot get() = AccountSlot.forAccountId(localId)
        init {
            require(localId.isNotBlank() && !localId.startsWith("demo:"))
        }
    }

    data class Demo(override val profileId: String) : StudyAccount
}

data class StudyMode(val realAccount: StudyAccount.Real?, val demoAccount: StudyAccount.Demo? = null) {
    val activeAccount: StudyAccount? get() = demoAccount ?: realAccount
    fun enterDemo(account: StudyAccount.Demo): StudyMode = copy(demoAccount = account)
    fun exitDemo(): StudyMode = copy(demoAccount = null)
}

enum class SessionStatus { UNKNOWN, ACTIVE, EXPIRED }

data class SyncStatus(
    val lastSuccessAt: Long? = null,
    val session: SessionStatus = SessionStatus.UNKNOWN,
    val manualRetryAt: Long? = null,
) {
    fun remainingCooldown(now: Long): Long = ((manualRetryAt ?: now) - now).coerceIn(0, MANUAL_COOLDOWN_MS)
}

internal const val MANUAL_COOLDOWN_MS = 30_000L

data class CachedAcademics(
    val data: AcademicSnapshot = AcademicSnapshot(),
    val sync: SyncStatus = SyncStatus(),
    val averages: LocalAverages = LocalAverages(),
    val announcements: AnnouncementFeed = AnnouncementFeed(),
    val officialAgnoSyncedAt: Long? = null,
)

enum class SyncTrigger { MANUAL, BACKGROUND, GRADE_CHECK }

sealed interface SyncResult {
    data class Updated(val gradeChanges: List<GradeChange>, val announcementKeys: Set<String> = emptySet()) : SyncResult
    data class Cooldown(val remainingMillis: Long) : SyncResult
    data object InProgress : SyncResult
    data object SessionExpired : SyncResult
    data class Unavailable(val code: SyncErrorCode) : SyncResult
}

sealed interface ExamAverageResult {
    data object Cached : ExamAverageResult
    data object Updated : ExamAverageResult
    data object NotFound : ExamAverageResult
    data object InProgress : ExamAverageResult
    data object SessionExpired : ExamAverageResult
    data class Cooldown(val remainingMillis: Long) : ExamAverageResult
    data class Unavailable(val code: SyncErrorCode) : ExamAverageResult
}

interface AcademicRepository {
    fun observe(account: StudyAccount): Flow<CachedAcademics>
    suspend fun enableDemo(profile: UniversityProfile): StudyAccount.Demo
    suspend fun markSignedIn(account: StudyAccount.Real)
    suspend fun resumeAfterSignIn(account: StudyAccount.Real, profile: UniversityProfile): SyncResult
    suspend fun clearCache(account: StudyAccount)
    suspend fun refreshAnnouncements(account: StudyAccount.Real, profile: UniversityProfile, manual: Boolean): SyncResult
    suspend fun markAnnouncementRead(account: StudyAccount, externalKey: String)
    suspend fun loadAnnouncementDetail(account: StudyAccount.Real, profile: UniversityProfile, externalKey: String): SyncResult
    suspend fun fetchExamAverage(
        account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examId: String, force: Boolean,
    ): ExamAverageResult
    suspend fun refresh(
        account: StudyAccount.Real,
        profile: UniversityProfile,
        trigger: SyncTrigger = SyncTrigger.MANUAL,
    ): SyncResult
}
