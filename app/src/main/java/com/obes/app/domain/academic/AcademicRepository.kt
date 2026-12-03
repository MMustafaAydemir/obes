package com.obes.app.domain.academic

import com.obes.app.domain.profile.UniversityProfile
import kotlinx.coroutines.flow.Flow

sealed interface StudyAccount {
    val profileId: String

    data class Real(override val profileId: String, val localId: String) : StudyAccount {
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
)

enum class SyncTrigger { MANUAL, BACKGROUND, GRADE_CHECK }

sealed interface SyncResult {
    data class Updated(val gradeChanges: List<GradeChange>) : SyncResult
    data class Cooldown(val remainingMillis: Long) : SyncResult
    data object InProgress : SyncResult
    data object SessionExpired : SyncResult
    data class Unavailable(val code: SyncErrorCode) : SyncResult
}

interface AcademicRepository {
    fun observe(account: StudyAccount): Flow<CachedAcademics>
    suspend fun enableDemo(profile: UniversityProfile): StudyAccount.Demo
    suspend fun markSignedIn(account: StudyAccount.Real)
    suspend fun resumeAfterSignIn(account: StudyAccount.Real, profile: UniversityProfile): SyncResult
    suspend fun clearCache(account: StudyAccount)
    suspend fun refresh(
        account: StudyAccount.Real,
        profile: UniversityProfile,
        trigger: SyncTrigger = SyncTrigger.MANUAL,
    ): SyncResult
}
