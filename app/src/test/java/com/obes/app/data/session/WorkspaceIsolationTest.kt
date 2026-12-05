package com.obes.app.data.session

import androidx.datastore.core.DataStore
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.profile.LocalPreferences
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WorkspaceIsolationTest {
    @Test
    fun `same host uses independent session cookies and secondary logout leaves primary intact`() = runTest {
        val profile = samsunProfile()
        val url = profile.loginUrl.toHttpUrl()
        val data = MutableStateFlow(SessionState())
        val store = mockk<DataStore<SessionState>>()
        every { store.data } returns data
        coEvery { store.updateData(any()) } coAnswers {
            firstArg<suspend (SessionState) -> SessionState>().invoke(data.value).also { data.value = it }
        }
        val cookies = ObsCookieStore(store)
        val primary = cookies.open(profile, AccountSlot.PRIMARY.accountId("one"))
        val secondary = cookies.open(profile, AccountSlot.SECONDARY.accountId("two"))
        primary.saveFromResponse(url, listOf(checkNotNull(Cookie.parse(url, "ASP.NET_SessionId=one; Path=/; Secure"))))
        secondary.saveFromResponse(url, listOf(checkNotNull(Cookie.parse(url, "ASP.NET_SessionId=two; Path=/; Secure"))))
        assertEquals("one", primary.currentCookies(url).single().value)
        assertEquals("two", secondary.currentCookies(url).single().value)
        secondary.clearSession()
        assertTrue(secondary.currentCookies(url).isEmpty())
        assertEquals("one", primary.currentCookies(url).single().value)
    }

    @Test
    fun `legacy single account preferences open as primary and retain independent choices`() {
        val old = Json.decodeFromString<LocalPreferences>(
            """{"selectedProfile":"fixture","accountProfile":"fixture","accountId":"legacy","expiryNoticeAccountId":"legacy"}""",
        )
        assertEquals(AccountSlot.PRIMARY, old.activeSlot)
        assertEquals("legacy", (old.active as StudyAccount.Real).localId)
        assertNull(old.account(AccountSlot.SECONDARY))
        val added = old.copy(activeSlot = AccountSlot.SECONDARY).selectProfile("secondary-fixture")
            .withAccount(AccountSlot.SECONDARY, StudyAccount.Real("secondary-fixture", "secondary:new"))
        val restored = Json.decodeFromString<LocalPreferences>(Json.encodeToString(added))
        assertEquals("secondary:new", restored.real!!.localId)
        assertEquals("secondary-fixture", restored.loginProfile)
        val loggedOut = restored.withAccount(AccountSlot.SECONDARY, null).copy(activeSlot = AccountSlot.PRIMARY)
        assertEquals(old.real, loggedOut.real)
        assertEquals("legacy", loggedOut.expiryNotice(AccountSlot.PRIMARY))
        assertEquals("fixture", loggedOut.loginProfile)
    }
}
