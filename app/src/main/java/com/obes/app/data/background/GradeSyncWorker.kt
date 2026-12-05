package com.obes.app.data.background

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.data.session.ObsCookieStore
import com.obes.app.domain.academic.AcademicRepository
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.SessionStatus
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.academic.SyncResult
import com.obes.app.domain.academic.SyncTrigger
import com.obes.app.domain.profile.LocalPreferences
import com.obes.app.domain.profile.UniversityProfiles
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.first

@HiltWorker
internal class GradeSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val check: GradeSyncCheck,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = check.run()
}

internal class GradeSyncCheck @Inject constructor(
    private val preferences: LocalPreferencesStore,
    private val profiles: UniversityProfiles,
    private val academics: AcademicRepository,
    private val cookies: ObsCookieStore,
    private val notifications: GradeNotifications,
) {
    suspend fun run(): Result = try {
        checkGrades()
    } catch (_: IOException) {
        Result.retry()
    }

    private suspend fun checkGrades(): Result {
        val settings = preferences.data.first()
        if (settings.demoProfile != null || !settings.gradeCheckInterval.enabled || !notifications.canNotifyGrades()) {
            return Result.success()
        }
        val profilesById = profiles.load().associateBy { it.id }
        var retry = false
        for (slot in AccountSlot.entries) {
            val account = settings.account(slot) ?: continue
            val profile = profilesById[account.profileId] ?: continue
            val result = try {
                checkAccount(account, profile)
            } catch (_: IOException) {
                Result.retry()
            }
            if (result == Result.retry()) retry = true
        }
        return if (retry) Result.retry() else Result.success()
    }

    private suspend fun checkAccount(account: StudyAccount.Real, profile: com.obes.app.domain.profile.UniversityProfile): Result {
        if (!preferences.data.first().allows(account)) return Result.success()
        val previous = academics.observe(account).first()
        if (previous.sync.session != SessionStatus.ACTIVE) return Result.success()
        if (!cookies.hasSession(profile, account.localId)) return Result.success()
        if (!preferences.data.first().allows(account)) return Result.success()

        return when (val result = academics.refresh(account, profile, SyncTrigger.GRADE_CHECK)) {
            is SyncResult.Updated -> {
                if (result.gradeChanges.isNotEmpty() &&
                    preferences.data.first().allows(account)) {
                    notifications.gradesUpdated(account.slot)
                }
                Result.success()
            }
            SyncResult.SessionExpired -> {
                if (notifications.canNotifyExpiry() && claimExpiryNotice(account)) notifications.sessionExpired(account.slot)
                Result.success()
            }
            is SyncResult.Unavailable -> if (result.code.isTransient()) Result.retry() else Result.success()
            is SyncResult.Cooldown, SyncResult.InProgress -> Result.success()
        }
    }

    private suspend fun claimExpiryNotice(account: StudyAccount.Real): Boolean {
        var claimed = false
        preferences.update { current ->
            if (current.allows(account) && current.expiryNotice(account.slot) != account.localId) {
                claimed = true
                current.withExpiryNotice(account.slot, account.localId)
            } else {
                current
            }
        }
        return claimed
    }

    private fun LocalPreferences.allows(account: StudyAccount.Real): Boolean =
        gradeCheckInterval.enabled && demoProfile == null && account(account.slot) == account

    private fun SyncErrorCode.isTransient(): Boolean {
        val status = value.removePrefix("HTTP_STATUS_").toIntOrNull()
        return this == SyncErrorCode.NETWORK_IO || this == SyncErrorCode.DNS_OR_OFFLINE ||
            status in setOf(408, 425, 429, 500, 502, 503, 504)
    }
}
