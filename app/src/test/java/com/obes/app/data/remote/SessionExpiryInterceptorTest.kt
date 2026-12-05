package com.obes.app.data.remote

import com.obes.app.data.OfflineHttp
import com.obes.app.data.fixture
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SessionExpiryInterceptorTest {
    private val profile = samsunProfile()
    private val interceptor = SessionExpiryInterceptor(profile)
    private val request = Request.Builder().url(checkNotNull(profile.pageUrl("grades"))).build()

    @Test
    fun `a relative redirect to login expires the session`() {
        OfflineHttp(interceptor, respond = { it.response(code = 302, location = "./login.aspx?return=grades") }).use {
            assertThrows(SessionExpiredException::class.java) { it.client.newCall(request).execute() }
        }
    }

    @Test
    fun `a 200 response containing the fixture login DOM expires the session`() {
        OfflineHttp(interceptor, respond = { it.response(fixture("login")) }).use {
            assertThrows(SessionExpiredException::class.java) { it.client.newCall(request).execute() }
        }
    }

    @Test
    fun `a configured expiry message on a grade request expires the session`() {
        OfflineHttp(interceptor, respond = { it.response("""<div role="alert">Oturumunuzun süresi dolmuştur.</div>""") }).use {
            assertThrows(SessionExpiredException::class.java) { it.client.newCall(request).execute() }
        }
    }

    @Test
    fun `an ordinary page keeps its body available to the parser`() {
        val html = fixture("not_listesi")
        OfflineHttp(interceptor, respond = { it.response(html) }).use {
            it.client.newCall(request).execute().use { response ->
                assertEquals(html, response.body?.string())
            }
        }
    }
}
