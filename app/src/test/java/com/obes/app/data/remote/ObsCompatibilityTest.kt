package com.obes.app.data.remote

import com.obes.app.data.OfflineHttp
import com.obes.app.data.fixture
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import com.obes.app.data.session.CookiePersistence
import com.obes.app.data.session.PersistentCookieJar
import com.obes.app.data.session.StoredObsSession
import com.obes.app.data.session.cookieProbeUrls
import com.obes.app.domain.academic.SyncErrorCode
import java.io.IOException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Protocol
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ObsCompatibilityTest {
    private val profile = samsunProfile()
    private val origin = profile.baseUrl.toHttpUrl()
    private val shell = profile.resolvePath(checkNotNull(profile.sessionRefererPath)).toHttpUrl()

    @Test
    fun `statistics derives HTTP one one and keeps each slot jar and WebView headers`() = runTest {
        val grades = profile.pageUrl("grades")!!.toHttpUrl()
        val inherited = obsHttpClient()
        for (slot in listOf("primary", "secondary")) {
            val jar = PersistentCookieJar(origin, MemoryCookies())
            assertTrue(jar.importWebViewHeaders(listOf(grades to "ASP.NET_SessionId=$slot"),
                "WebView-$slot", profile.requiredSessionCookies, grades))
            val authenticated = inherited.newBuilder().cookieJar(jar)
                .addInterceptor(ObsBrowserHeaders(profile, jar) { error("Stored UA expected") }).build()
            val stats = examStatisticsTransport(authenticated)
            assertSame(jar, stats.cookieJar)
            assertEquals(slot, stats.cookieJar.loadForRequest(grades).single().value)
            assertEquals(listOf(Protocol.HTTP_1_1), stats.protocols)
            val requests = mutableListOf<Request>()
            val intercepted = stats.newBuilder().addInterceptor { chain ->
                requests += chain.request()
                chain.request().response()
            }.build()
            val referer = grades.newBuilder().addQueryParameter("gkm", "synthetic").build()
            val form = FormBody.Builder().add("__VIEWSTATE", "synthetic-state").build()
            intercepted.newCall(Request.Builder().url(grades).header("Referer", referer.toString()).post(form).build())
                .execute().close()
            intercepted.newCall(Request.Builder().url(grades).get().build()).execute().close()
            val (post, get) = requests
            assertEquals(origin.toString().removeSuffix("/"), post.header("Origin"))
            assertEquals(referer.toString(), post.header("Referer"))
            assertEquals("application/x-www-form-urlencoded; charset=UTF-8", post.header("Content-Type"))
            assertTrue(post.body!!.isOneShot())
            assertEquals("close", post.header("Connection"))
            assertEquals("close", get.header("Connection"))
            assertEquals("tr-TR,tr;q=0.9", post.header("Accept-Language"))
            assertEquals("WebView-$slot", post.header("User-Agent"))
            assertNull(get.header("Origin"))
            assertNull(get.header("X-MicrosoftAjax"))
            assertNull(get.header("X-Requested-With"))
        }
    }

    @Test
    fun `browser probes combine origin directory and active page cookies and replay WebView headers`() = runTest {
        val probes = profile.cookieProbeUrls(shell)
        val directory = shell.resolve("./")!!
        assertTrue(probes.containsAll(listOf(origin, directory, shell)))
        val jar = PersistentCookieJar(origin, MemoryCookies())
        val ua = "Mozilla/5.0 (Android) OBES-WebView-Test/1.0"
        val required = profile.requiredSessionCookies
        assertTrue(jar.importWebViewHeaders(listOf(
            origin to "root=R",
            directory to "ASP.NET_SessionId=S; root=R",
            shell to "page=P; ASP.NET_SessionId=S; root=R",
        ), ua, required, shell))
        assertEquals(listOf("page", "ASP.NET_SessionId", "root"), jar.loadForRequest(shell).map { it.name })
        assertEquals(listOf("ASP.NET_SessionId", "root"), jar.loadForRequest(directory).map { it.name })
        assertEquals(listOf("root"), jar.loadForRequest(origin).map { it.name })

        OfflineHttp(ObsBrowserHeaders(profile, jar) { error("Stored WebView agent expected") }) { request ->
            assertEquals(ua, request.header("User-Agent"))
            assertEquals(shell.toString(), request.header("Referer"))
            assertEquals("tr-TR,tr;q=0.9", request.header("Accept-Language"))
            assertTrue(request.header("Accept").orEmpty().startsWith("text/html"))
            request.response()
        }.use { fake ->
            fake.client.newCall(Request.Builder().url(shell).build()).execute().close()
        }
    }

    @Test
    fun `an unrelated cookie cannot complete the bridge or start a protected request`() = runTest {
        val jar = PersistentCookieJar(origin, MemoryCookies())
        assertFalse(jar.importWebViewHeaders(listOf(origin to "unrelated=abc"), null, profile.requiredSessionCookies, shell))
        OfflineHttp(ObsBrowserHeaders(profile, jar) { "test" }) { error("No HTTP request expected") }.use { fake ->
            val failure = assertThrows(ObsAccessException::class.java) {
                fake.client.newCall(Request.Builder().url(shell).build()).execute()
            }
            assertEquals(SyncErrorCode.COOKIE_MISSING, failure.code)
        }
    }

    @Test
    fun `failed direct route opens the configured shell and follows the selected menu iframe`() = runTest {
        val visited = mutableListOf<String>()
        val gradePath = profile.pageUrl("grades")!!.toHttpUrl().encodedPath
        OfflineHttp { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                gradePath -> request.response(code = 403)
                shell.encodedPath -> {
                    assertEquals("0", request.url.queryParameter("curOp"))
                    request.response("""<a href="#" onclick="openPage('/oibs/start.aspx?gkm=synthetic')">Not Listesi</a>""")
                }
                "/oibs/start.aspx" -> {
                    assertEquals("synthetic", request.url.queryParameter("gkm"))
                    request.response("""<iframe src="/oibs/std/academic.aspx"></iframe>""")
                }
                else -> request.response(fixture("not_listesi"))
            }
        }.use { fake ->
            assertEquals(fixture("not_listesi"), WebFormsPostBackClient(profile, fake.client).open("grades").html)
        }
        assertEquals(listOf(gradePath, shell.encodedPath, "/oibs/start.aspx", "/oibs/std/academic.aspx"), visited)
    }

    @Test
    fun `a menu WebForms action uses shell state and can return an academic page directly`() = runTest {
        OfflineHttp { request ->
            when {
                request.method == "POST" -> {
                    val body = request.body as FormBody
                    val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
                    assertEquals("menu-grade", fields["__EVENTTARGET"])
                    assertEquals("shell-state", fields["__VIEWSTATE"])
                    request.response(fixture("not_listesi"))
                }
                request.url == shell -> request.response("""
                    <form method="post">
                        <input type="hidden" name="__VIEWSTATE" value="shell-state">
                        <a href="javascript:__doPostBack('menu-grade','')">Not Listesi</a>
                    </form>
                """.trimIndent())
                else -> request.response("<html><body>Ara ekran</body></html>")
            }
        }.use { fake ->
            assertEquals(fixture("not_listesi"), WebFormsPostBackClient(profile, fake.client).open("grades").html)
        }
    }

    @Test
    fun `the shell must resolve a menu entry and must never follow a cleartext redirect`() = runTest {
        OfflineHttp { request ->
            if (request.url == shell) request.response("<html><body>Ara ekran</body></html>")
            else request.response(code = 404)
        }.use { fake ->
            val failure = runCatching { WebFormsPostBackClient(profile, fake.client).open("grades") }.exceptionOrNull()
            assertEquals(SyncErrorCode.MENU_RESOLVE_FAILED, (failure as ObsAccessException).code)
        }
        var requests = 0
        OfflineHttp { request ->
            requests++
            request.response(code = 302, location = shell.toString().replace("https:", "http:"))
        }.use { fake ->
            val failure = runCatching { WebFormsPostBackClient(profile, fake.client).open("grades") }.exceptionOrNull()
            assertEquals(SyncErrorCode.CLEARTEXT_BLOCKED, (failure as ObsAccessException).code)
        }
        assertEquals(1, requests)
    }

    @Test
    fun `diagnostic codes and paths never include query values raw errors or unexpected user paths`() {
        assertEquals(SyncErrorCode.DNS_OR_OFFLINE, classifySyncError(UnknownHostException("secret.example")))
        assertEquals(SyncErrorCode.TLS_HANDSHAKE, classifySyncError(SSLHandshakeException("secret-secret")))
        assertEquals(SyncErrorCode.CLEARTEXT_BLOCKED, classifySyncError(UnknownServiceException("CLEARTEXT denied")))
        assertEquals(SyncErrorCode.NETWORK_IO, classifySyncError(IOException("secret")))
        val status = ObsAccessException(SyncErrorCode.http(403), ObsRequestTrace(
            shell.newBuilder().addQueryParameter("token", "secret").build(),
            origin.resolve("/students/private-name?id=secret"), 403,
        ), IOException("cookie=secret"))
        assertEquals(
            "code=HTTP_STATUS_403 exception=IOException http=403 path=/oibs/std/index.aspx redirectPath=/[redacted]",
            diagnoseSync(profile, status).line(),
        )
        val expiry = SessionExpiredException(ObsRequestTrace(shell, profile.loginUrl.toHttpUrl(), 302))
        assertEquals(SyncErrorCode.SESSION_EXPIRED, diagnoseSync(profile, expiry).code)
    }

    private class MemoryCookies : CookiePersistence {
        private var value = StoredObsSession()
        override suspend fun read() = value
        override suspend fun update(transform: (StoredObsSession) -> StoredObsSession) {
            value = transform(value)
        }
    }
}
