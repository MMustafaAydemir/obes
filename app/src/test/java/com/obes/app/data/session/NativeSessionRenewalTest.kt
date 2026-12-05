package com.obes.app.data.session

import androidx.datastore.core.DataStoreFactory
import com.google.crypto.tink.Aead
import com.google.crypto.tink.subtle.AesGcmJce
import com.obes.app.data.remote.InvalidCredentialsException
import com.obes.app.data.remote.NativeLoginAttempt
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.ProlizDirectLoginClient
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.WebFormsPage
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.StudyAccount
import io.mockk.*
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class NativeSessionRenewalTest {
    @TempDir
    lateinit var directory: File

    private val profile = samsunProfile()
    private val account = StudyAccount.Real(profile.id, "example-account")
    private val jar = mockk<PersistentCookieJar>()
    private val challenge = mockk<NativeLoginAttempt> {
        every { profile } returns this@NativeSessionRenewalTest.profile
        every { jar } returns this@NativeSessionRenewalTest.jar
        every { slot } returns account.slot
    }
    private val login = mockk<ProlizDirectLoginClient>()
    private val obs = mockk<ObsClientFactory>()

    @Test
    fun `availability and challenge fetch leave the credentials sealed until submit`() = runBlocking {
        withVault { _, renewal, decryptions ->
            coEvery { login.prepare(profile) } returns challenge
            coEvery { login.authenticate(challenge, username, password, "1234") } just Runs
            val protected = mockk<WebFormsPostBackClient>()
            every { obs.authenticated(profile, jar) } returns protected
            coEvery { protected.open("grades") } returns mockk<WebFormsPage>()
            coEvery { login.persistSession(challenge, account.localId) } just Runs
            assertTrue(renewal.isAvailable(account, profile))
            assertSame(challenge, renewal.prepare(profile))
            assertEquals(0, decryptions.count { it.endsWith("/payload/v1") })
            assertTrue(renewal.renew(account, challenge, "1234"))
            assertEquals(1, decryptions.count { it.endsWith("/payload/v1") })
            coVerifyOrder {
                login.authenticate(challenge, username, password, "1234")
                protected.open("grades")
                login.persistSession(challenge, account.localId)
            }
        }
    }

    @Test
    fun `invalid credentials are erased before the caller redirects to login`() = runBlocking {
        withVault { vault, renewal, _ ->
            coEvery { login.authenticate(challenge, username, password, "1234") } throws InvalidCredentialsException()
            assertTrue(runCatching { renewal.renew(account, challenge, "1234") }.exceptionOrNull() is InvalidCredentialsException)
            assertFalse(vault.canRenew(account))
            assertFalse(renewal.renew(account, challenge, "1234"))
            coVerify(exactly = 1) { login.authenticate(challenge, any(), any(), "1234") }
            coVerify(exactly = 0) { login.persistSession(any(), any()) }
        }
    }

    @Test
    fun `unverified access cannot overwrite the account session`() = runBlocking {
        withVault { vault, renewal, _ ->
            coEvery { login.authenticate(challenge, username, password, "1234") } just Runs
            val protected = mockk<WebFormsPostBackClient>()
            every { obs.authenticated(profile, jar) } returns protected
            coEvery { protected.open("grades") } throws SessionExpiredException()
            assertTrue(runCatching { renewal.renew(account, challenge, "1234") }.exceptionOrNull() is SessionExpiredException)
            assertTrue(vault.canRenew(account))
            coVerify(exactly = 0) { login.persistSession(any(), any()) }
        }
    }

    private suspend fun withVault(block: suspend (EncryptedCredentialStore, NativeSessionRenewal, List<String>) -> Unit) {
        val job = SupervisorJob()
        val decryptions = mutableListOf<String>()
        val key = AesGcmJce(ByteArray(32))
        val serializer = EncryptedCredentialSerializer {
            object : Aead by key {
                override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
                    decryptions += associatedData.decodeToString()
                    return key.decrypt(ciphertext, associatedData)
                }
            }
        }
        val data = DataStoreFactory.create(serializer, scope = CoroutineScope(Dispatchers.IO + job)) {
            File(directory, "credentials.enc")
        }
        val vault = EncryptedCredentialStore(data, serializer)
        try {
            vault.rememberIfAllowed(account, username, password, optedIn = true)
            block(vault, NativeSessionRenewal(vault, login, obs), decryptions)
        } finally {
            job.cancelAndJoin()
        }
    }

    companion object {
        private const val username = "synthetic-renewal-user"
        private const val password = "synthetic-renewal-secret"
    }
}
