package com.obes.app.domain.profile

import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.AccountSlot
import kotlinx.serialization.Serializable

@Serializable
enum class ExamReminder(val minutes: Int) { OFF(0), HALF_HOUR(30), ONE_HOUR(60), ONE_DAY(1440) }

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

@Serializable
enum class GradeCheckInterval(val minutes: Long) {
    OFF(0), EVERY_FIFTEEN_MINUTES(15), EVERY_THIRTY_MINUTES(30), HOURLY(60),
    EVERY_THREE_HOURS(180), EVERY_SIX_HOURS(360), EVERY_TWELVE_HOURS(720);

    val enabled: Boolean get() = this != OFF
}

@Serializable
data class SecondaryWorkspace(
    val selectedProfile: String? = null,
    val accountProfile: String? = null,
    val accountId: String? = null,
    val expiryNoticeAccountId: String? = null,
    val examReminder: ExamReminder = ExamReminder.OFF,
)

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
    val examReminder: ExamReminder = ExamReminder.OFF,
    val activeSlot: AccountSlot = AccountSlot.PRIMARY,
    val secondary: SecondaryWorkspace = SecondaryWorkspace(),
    val fullBackgroundSync: Boolean = false,
) {
    fun account(slot: AccountSlot): StudyAccount.Real? {
        val profile = if (slot == AccountSlot.PRIMARY) accountProfile else secondary.accountProfile
        val id = if (slot == AccountSlot.PRIMARY) accountId else secondary.accountId
        return if (profile != null && id != null) StudyAccount.Real(profile, id) else null
    }

    fun reminder(slot: AccountSlot) = if (slot == AccountSlot.PRIMARY) examReminder else secondary.examReminder

    fun withReminder(account: StudyAccount.Real, value: ExamReminder): LocalPreferences = when {
        active != account -> this
        account.slot == AccountSlot.PRIMARY -> copy(examReminder = value)
        else -> copy(secondary = secondary.copy(examReminder = value))
    }

    val real get() = account(activeSlot)
    val loginProfile get() = if (activeSlot == AccountSlot.PRIMARY) selectedProfile else secondary.selectedProfile

    fun selectProfile(profile: String) = if (activeSlot == AccountSlot.PRIMARY) copy(selectedProfile = profile)
        else copy(secondary = secondary.copy(selectedProfile = profile))

    fun withAccount(slot: AccountSlot, account: StudyAccount.Real?) = if (slot == AccountSlot.PRIMARY) {
        copy(accountProfile = account?.profileId, accountId = account?.localId, expiryNoticeAccountId = null, examReminder = ExamReminder.OFF)
    } else {
        copy(secondary = secondary.copy(accountProfile = account?.profileId, accountId = account?.localId, expiryNoticeAccountId = null, examReminder = ExamReminder.OFF))
    }

    fun expiryNotice(slot: AccountSlot) =
        if (slot == AccountSlot.PRIMARY) expiryNoticeAccountId else secondary.expiryNoticeAccountId

    fun withExpiryNotice(slot: AccountSlot, id: String?) = if (slot == AccountSlot.PRIMARY) copy(expiryNoticeAccountId = id)
        else copy(secondary = secondary.copy(expiryNoticeAccountId = id))

    val active: StudyAccount?
        get() = demoProfile?.let(StudyAccount::Demo) ?: real
}
