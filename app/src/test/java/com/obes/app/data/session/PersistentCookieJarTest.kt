package com.obes.app.data.session

import androidx.datastore.core.DataStoreFactory
import com.google.crypto.tink.subtle.AesGcmJce
import com.obes.app.data.samsunProfile
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PersistentCookieJarTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `cookies survive a restart in encrypted storage and stay isolated by account`() = runBlocking {
        val profile = samsunProfile()
        val origin = profile.baseUrl.toHttpUrl()
        val grades = checkNotNull(profile.pageUrl("grades")).toHttpUrl()
        val token = "synthetic-session-value"
        val agent = "synthetic-webview-agent"
        val file = directory.resolve("sessions.dat").toFile()

        suspend fun withStore(action: suspend (ObsCookieStore) -> Unit) {
            val job = SupervisorJob()
            val dataStore = DataStoreFactory.create(
                serializer = EncryptedSessionSerializer { AesGcmJce(ByteArray(32)) },
                scope = CoroutineScope(Dispatchers.IO + job),
                produceFile = { file },
            )
            try {
                action(ObsCookieStore(dataStore))
            } finally {
                job.cancelAndJoin()
            }
        }

        withStore { store ->
            val account = store.open(profile, "account-a")
            assertTrue(account.importWebViewHeaders(listOf(
                origin to "ASP.NET_SessionId=$token",
                grades to "ASP.NET_SessionId=$token; page=visible",
            ), agent))
            assertTrue(store.open(profile, "account-b").importWebViewHeaders(listOf(origin to "session=b")))
        }

        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains(token))
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains(agent))

        withStore { store ->
            val account = store.open(profile, "account-a")
            assertEquals(agent, account.userAgent())
            val cookies = account.loadForRequest(grades)
            assertEquals(listOf("page", "ASP.NET_SessionId"), cookies.map { it.name })
            assertTrue(cookies.all { it.hostOnly && it.secure && it.httpOnly })
            assertEquals(token, cookies.last().value)
            assertEquals(listOf("ASP.NET_SessionId"), account.loadForRequest(origin).map { it.name })
            assertTrue(account.loadForRequest("https://other.example.test/".toHttpUrl()).isEmpty())
            assertTrue(account.loadForRequest("http://obs.samsun.edu.tr/".toHttpUrl()).isEmpty())
            account.clearSession()
            assertTrue(account.loadForRequest(grades).isEmpty())
            assertEquals("b", store.open(profile, "account-b").loadForRequest(origin).single().value)
        }
    }

    @Test
    fun `server updates preserve cookie scope and expiration while deletion removes matching identity`() {
        val origin = "https://obs.example.test/".toHttpUrl()
        val grades = origin.resolve("/std/grades")!!
        var now = 1_000L
        val store = MemoryCookiePersistence()
        val jar = PersistentCookieJar(origin, store) { now }
        fun cookie(value: String, path: String, expiresAt: Long) = Cookie.Builder()
            .name("session").value(value).path(path).hostOnlyDomain(origin.host).secure()
            .expiresAt(expiresAt).build()

        jar.saveFromResponse(grades, listOf(cookie("root", "/", 5_000), cookie("scoped", "/std", 2_000)))
        assertEquals(listOf("scoped", "root"), jar.loadForRequest(grades).map { it.value })
        assertEquals(listOf("root"), jar.loadForRequest(origin).map { it.value })
        now = 2_000
        assertEquals(listOf("root"), jar.loadForRequest(grades).map { it.value })
        jar.saveFromResponse(grades, listOf(cookie("deleted", "/", 1_000)))
        assertTrue(jar.loadForRequest(grades).isEmpty())
    }

    private class MemoryCookiePersistence : CookiePersistence {
        private var records = StoredObsSession()

        override suspend fun read(): StoredObsSession = records

        override suspend fun update(transform: (StoredObsSession) -> StoredObsSession) {
            records = transform(records)
        }
    }
}
