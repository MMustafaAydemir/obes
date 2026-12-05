package com.obes.app.data.session

import androidx.datastore.core.DataStoreFactory
import com.google.crypto.tink.subtle.AesGcmJce
import com.obes.app.core.crypto.EncryptedJsonSerializer
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.AccountSlot
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class EncryptedCredentialStoreTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun `default is off and opting out writes no credentials`() = runBlocking {
        withStore { store, file ->
            assertFalse(store.hasCredentialsFor(account).first())
            store.rememberIfAllowed(account, username, password, optedIn = false)
            assertFalse(store.hasCredentialsFor(account).first())
            assertFalse(file.exists())
        }
    }

    @Test
    fun `opted in credentials survive reopening in encrypted form and can be removed`() = runBlocking {
        withStore { store, file ->
            store.rememberIfAllowed(account, username, password, optedIn = true)
            assertTrue(store.hasCredentialsFor(account).first())
            val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(bytes.contains(username))
            assertFalse(bytes.contains(password))
        }
        withStore { store, _ ->
            assertTrue(store.hasCredentialsFor(account).first())
            assertTrue(store.canRenew(account))
            assertFalse(store.canRenew(StudyAccount.Real("another-profile", account.localId)))
            assertNull(store.useForRenewal(StudyAccount.Real(account.profileId, "other-account")) { _, _ ->
                error("Credentials from a different account must stay sealed")
            })
            assertTrue(store.useForRenewal(account) { user, secret -> user == username && secret == password } == true)
            store.clearFor(StudyAccount.Real(account.profileId, "other-account"))
            assertTrue(store.hasCredentialsFor(account).first())
            store.clearFor(account)
            assertFalse(store.hasCredentialsFor(account).first())
        }
        withStore { store, _ -> assertFalse(store.hasCredentialsFor(account).first()) }
    }

    @Test
    fun `credentials saved before quick renewal remain usable and deletable`() = runBlocking {
        val legacy = EncryptedJsonSerializer(
            CredentialVault(), CredentialVault.serializer(), "OBES/credential-vault/v1", { AesGcmJce(ByteArray(32)) },
        )
        File(directory, "credentials.enc").outputStream().use {
            legacy.writeTo(CredentialVault(credentials = SavedCredentials(
                account.profileId, account.localId, username, password, allowRenewal = true,
            )), it)
        }
        withStore { store, _ ->
            assertTrue(store.canRenew(account))
            assertTrue(store.useForRenewal(account) { user, secret -> user == username && secret == password } == true)
            store.clearFor(account)
            assertFalse(store.canRenew(account))
        }
    }

    @Test
    fun `deleting secondary credentials preserves the primary vault record`() = runBlocking {
        val secondary = account.copy(localId = AccountSlot.SECONDARY.accountId("fixture"))
        withStore { store, _ ->
            store.rememberIfAllowed(account, username, password, true)
            store.rememberIfAllowed(secondary, "other-fixture-user", "other-fixture-secret", true)
        }
        withStore { store, _ ->
            assertTrue(store.hasCredentialsFor(account).first())
            assertTrue(store.hasCredentialsFor(secondary).first())
            store.clearFor(secondary)
            assertTrue(store.canRenew(account))
            assertFalse(store.canRenew(secondary))
        }
    }

    private suspend fun withStore(block: suspend (EncryptedCredentialStore, File) -> Unit) {
        val job = SupervisorJob()
        val file = File(directory, "credentials.enc")
        val serializer = EncryptedCredentialSerializer { AesGcmJce(ByteArray(32)) }
        val data = DataStoreFactory.create(
            serializer = serializer,
            scope = CoroutineScope(Dispatchers.IO + job),
            produceFile = { file },
        )
        try {
            block(EncryptedCredentialStore(data, serializer), file)
        } finally {
            job.cancelAndJoin()
        }
    }

    companion object {
        private val account = StudyAccount.Real("fixture-profile", "fixture-account")
        private const val username = "synthetic-username-instance"
        private const val password = "synthetic-password-instance"
    }
}
