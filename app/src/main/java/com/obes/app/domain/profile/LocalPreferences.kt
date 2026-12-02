package com.obes.app.domain.profile

import com.obes.app.domain.academic.StudyAccount
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

@Serializable
enum class GradeCheckInterval(val hours: Long) {
    OFF(0), HOURLY(1), EVERY_THREE_HOURS(3), EVERY_SIX_HOURS(6), EVERY_TWELVE_HOURS(12);

    val enabled: Boolean get() = this != OFF
}

@Serializable
data class LocalPreferences(
    val selectedProfile: String? = null,
    val accountProfile: String? = null,
    val accountId: String? = null,
    val demoProfile: String? = null,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val gradeCheckInterval: GradeCheckInterval = GradeCheckInterval.OFF,
    val expiryNoticeAccountId: String? = null,
) {
    val real: StudyAccount.Real?
        get() = if (accountProfile != null && accountId != null) StudyAccount.Real(accountProfile, accountId) else null

    val active: StudyAccount?
        get() = demoProfile?.let(StudyAccount::Demo) ?: real
}
