package com.obes.app.data.session

import com.obes.app.data.remote.InvalidCredentialsException
import com.obes.app.data.remote.NativeLoginAttempt
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.ProlizDirectLoginClient
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.profile.UniversityProfile
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class NativeSessionRenewal @Inject constructor(
    private val credentials: EncryptedCredentialStore,
    private val login: ProlizDirectLoginClient,
    private val obs: ObsClientFactory,
) {
    internal suspend fun isAvailable(account: StudyAccount.Real, profile: UniversityProfile): Boolean =
        profile.id == account.profileId && profile.nativeLogin != null && credentials.canRenew(account)

    internal suspend fun prepare(profile: UniversityProfile, slot: AccountSlot = AccountSlot.PRIMARY): NativeLoginAttempt =
        login.prepare(profile, slot)

    internal suspend fun renew(
        account: StudyAccount.Real,
        challenge: NativeLoginAttempt,
        answer: String,
    ): Boolean = withContext(Dispatchers.IO) {
        require(account.profileId == challenge.profile.id && account.slot == challenge.slot)
        try {
            credentials.useForRenewal(account) { username, password ->
                login.authenticate(challenge, username, password, answer)
            } ?: return@withContext false
        } catch (failure: InvalidCredentialsException) {
            credentials.clearFor(account)
            throw failure
        }
        // Verify protected content with the temporary cookies before replacing the account's session.
        obs.authenticated(challenge.profile, challenge.jar).open("grades")
        login.persistSession(challenge, account.localId)
        true
    }
}
