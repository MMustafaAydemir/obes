package com.obes.app.data.session

import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import com.google.crypto.tink.Aead
import com.obes.app.core.crypto.EncryptedJsonSerializer
import com.obes.app.core.crypto.credentialsAead
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.AccountSlot
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

class EncryptedCredentialStore internal constructor(
    private val store: DataStore<CredentialVault>,
    private val serializer: EncryptedCredentialSerializer,
) {
    internal fun hasCredentialsFor(account: StudyAccount.Real) =
        store.data.map { it.forAccount(account)?.canRenew(account) == true }

    internal suspend fun canRenew(account: StudyAccount.Real): Boolean =
        store.data.first().forAccount(account)?.canRenew(account) == true

    internal suspend fun <T : Any> useForRenewal(
        account: StudyAccount.Real,
        authenticate: suspend (String, String) -> T,
    ): T? {
        val record = store.data.first().forAccount(account)?.takeIf { it.canRenew(account) } ?: return null
        val credentials = serializer.open(record.ciphertext)
        return authenticate(credentials.username, credentials.password)
    }

    internal suspend fun rememberIfAllowed(
        account: StudyAccount.Real,
        username: String,
        password: String,
        optedIn: Boolean,
    ) {
        if (!optedIn) return
        require(username.isNotBlank() && password.isNotEmpty())
        val ciphertext = withContext(Dispatchers.IO) { serializer.seal(username, password) }
        val record = CredentialRecord(account.profileId, account.localId, true, ciphertext)
        store.updateData { it.withRecord(account.slot, record) }
    }

    internal suspend fun clearFor(account: StudyAccount.Real) {
        store.updateData { state ->
            if (state.forAccount(account)?.belongsTo(account) == true) state.withRecord(account.slot, null) else state
        }
    }
}

@Serializable
internal data class CredentialVault(
    val record: CredentialRecord? = null,
    // Read credentials saved by the first v1.1 build. New writes use the sealed record.
    val credentials: SavedCredentials? = null,
    val secondary: CredentialRecord? = null,
) {
    fun forAccount(account: StudyAccount.Real) = if (account.slot == AccountSlot.PRIMARY) record else secondary
    fun withRecord(slot: AccountSlot, value: CredentialRecord?) =
        if (slot == AccountSlot.PRIMARY) copy(record = value, credentials = null) else copy(secondary = value)
    override fun toString(): String = "CredentialVault(redacted)"
}

@Serializable
internal class CredentialRecord(
    val profileId: String,
    val accountId: String,
    val allowRenewal: Boolean,
    val ciphertext: ByteArray,
) {
    fun belongsTo(account: StudyAccount.Real): Boolean = profileId == account.profileId && accountId == account.localId
    fun canRenew(account: StudyAccount.Real): Boolean = allowRenewal && belongsTo(account)
}

@Serializable
internal class CredentialPair(val username: String = "", val password: String = "")

@Serializable
internal class SavedCredentials(
    val profileId: String,
    val accountId: String,
    val username: String,
    val password: String,
    val allowRenewal: Boolean,
) {
    override fun toString(): String = "SavedCredentials(redacted)"
}

internal class EncryptedCredentialSerializer(
    key: () -> Aead = ::credentialsAead,
) : Serializer<CredentialVault> {
    private val aead by lazy(key)
    private val vault = EncryptedJsonSerializer(
        CredentialVault(), CredentialVault.serializer(), "OBES/credential-vault/v1", { aead },
    )
    private val payload = EncryptedJsonSerializer(
        CredentialPair(), CredentialPair.serializer(), "OBES/credential-vault/payload/v1", { aead },
    )

    override val defaultValue = vault.defaultValue

    override suspend fun readFrom(input: InputStream): CredentialVault {
        val stored = vault.readFrom(input)
        val legacy = stored.credentials ?: return stored
        return stored.copy(record = stored.record ?: CredentialRecord(
            legacy.profileId, legacy.accountId, legacy.allowRenewal, seal(legacy.username, legacy.password),
        ), credentials = null)
    }

    override suspend fun writeTo(t: CredentialVault, output: OutputStream) = vault.writeTo(t, output)

    suspend fun seal(username: String, password: String): ByteArray = ByteArrayOutputStream().use { output ->
        payload.writeTo(CredentialPair(username, password), output)
        output.toByteArray()
    }

    suspend fun open(ciphertext: ByteArray): CredentialPair = ciphertext.inputStream().use { payload.readFrom(it) }
}
