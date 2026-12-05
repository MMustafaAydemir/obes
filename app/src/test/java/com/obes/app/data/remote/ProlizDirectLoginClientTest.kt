package com.obes.app.data.remote

import androidx.datastore.core.DataStore
import com.obes.app.data.OfflineHttp
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import com.obes.app.data.session.ObsCookieStore
import com.obes.app.data.session.PersistentCookieJar
import com.obes.app.data.session.SessionState
import io.mockk.every
import io.mockk.mockk
import java.net.URLDecoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ProlizDirectLoginClientTest {
    @Test
    fun `a secondary CAPTCHA cannot be posted or saved into a primary session`() = runBlocking {
        Harness { _, _ -> error("A different slot must be rejected before login is posted") }.use { harness ->
            val secondary = com.obes.app.domain.academic.AccountSlot.SECONDARY
            val attempt = harness.client.prepare(harness.profile, secondary)
            assertEquals(secondary, attempt.slot)
            val wrongSlot = runCatching {
                harness.client.signIn(attempt, "primary-account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull()
            assertEquals(NativeLoginFailure.CHALLENGE_USED, (wrongSlot as NativeLoginException).reason)
            assertFalse(harness.cookies.hasSession(harness.profile, "primary-account"))
            assertFalse(attempt.submitted.get())
            assertTrue(harness.requests.all { it.first == "GET" })
        }
    }

    @Test
    fun `standard form beside e-Devlet posts configured fields from the CAPTCHA session`() = runBlocking {
        val sampleUser = "sample öğ+"
        val samplePassword = "sample ş&+ %~*🤖"
        Harness { request, jar ->
            if (request.method == "POST") {
                assertEquals(profile.loginUrl, request.header("Referer"))
                assertEquals(profile.baseUrl, request.header("Origin"))
                val body = checkNotNull(request.body)
                assertTrue(body.isOneShot())
                val buffer = Buffer().also(body::writeTo)
                val encoded = buffer.readUtf8()
                val fields = encoded.split("&").map { entry ->
                    URLDecoder.decode(entry.substringBefore("="), "UTF-8") to
                        URLDecoder.decode(entry.substringAfter("="), "UTF-8")
                }
                assertEquals(
                    listOf(
                        "__LASTFOCUS" to "", "__EVENTTARGET" to config.eventTarget, "__EVENTARGUMENT" to "",
                        "__VIEWSTATE" to "synthetic+view",
                        "__VIEWSTATEGENERATOR" to "synthetic-generator", "__EVENTVALIDATION" to "synthetic-event",
                        "__SCROLLPOSITIONX" to "0", "__SCROLLPOSITIONY" to "0",
                        config.usernameField to sampleUser, config.passwordField to samplePassword,
                        config.challengeField to "sample-answer", config.passwordCopyField to samplePassword,
                        "txt_scrWidth" to "", "txt_scrHeight" to "",
                        "__RequestVerificationToken" to "synthetic+verification",
                    ),
                    fields,
                )
                val browserEncodedPassword = "sample+%C5%9F%26%2B+%25%7E*%F0%9F%A4%96"
                assertTrue(encoded.contains("${config.passwordField}=$browserEncodedPassword&"))
                assertTrue(encoded.contains("${config.passwordCopyField}=$browserEncodedPassword&"))
                assertTrue(encoded.contains("__RequestVerificationToken=synthetic%2Bverification"))
                val incoming = jar.loadForRequest(request.url).associate { it.name to it.value }
                assertEquals("synthetic-prelogin", incoming["ASP.NET_SessionId"])
                assertEquals("synthetic-cookie-token", incoming["__RequestVerificationToken_example"])
                jar.saveFromResponse(request.url, listOf(sessionCookie(request, "synthetic-authenticated")))
                request.response(code = 302, location = "index.aspx?curOp=0")
            } else {
                assertEquals(
                    mapOf("ASP.NET_SessionId" to "synthetic-authenticated", "__RequestVerificationToken_example" to "synthetic-cookie-token"),
                    jar.loadForRequest(request.url).associate { it.name to it.value },
                )
                request.response("<html><iframe></iframe></html>")
            }
        }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            assertArrayEquals(byteArrayOf(1, 2, 3), attempt.image)
            assertFalse(harness.cookies.hasSession(harness.profile, "account"))
            harness.client.signIn(attempt, "account", sampleUser, samplePassword, "sample-answer")
            assertTrue(harness.cookies.hasSession(harness.profile, "account"))
            assertEquals(
                "synthetic-agent",
                harness.cookies.open(harness.profile, "account").userAgent(),
            )
            assertEquals(
                listOf("GET" to "/oibs/std/login.aspx", "GET" to harness.config.challengeImagePath,
                    "POST" to "/oibs/std/login.aspx", "GET" to "/oibs/std/index.aspx"),
                harness.requests,
            )
        }
    }

    @Test
    fun `rejects incorrect credentials and leaves persistent cookies untouched`() = runBlocking {
        Harness { request, _ ->
            request.response("<div role='alert'>Şifre hatalı</div>")
        }.use { harness ->
            val previous = sessionCookie(Request.Builder().url(harness.profile.loginUrl).build(), "synthetic-existing")
            harness.cookies.open(harness.profile, "account").saveFromResponse(harness.profile.loginUrl.toHttpUrl(), listOf(previous))
            val attempt = harness.client.prepare(harness.profile)
            assertTrue(runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull() is InvalidCredentialsException)
            assertEquals(
                listOf(previous), harness.cookies.open(harness.profile, "account").currentCookies(harness.profile.loginUrl.toHttpUrl()),
            )
            assertEquals(1, harness.requests.count { it.first == "POST" })
        }
    }

    @Test
    fun `rejects a wrong security answer and never resubmits the same form`() = runBlocking {
        Harness { request, _ -> request.response("<span id='lblSonuclar' class='text-danger'><font>HATA:L03:Güvenlik Kodu Girilmedi</font></span>") }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            assertTrue(runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "incorrect")
            }.exceptionOrNull() is InvalidChallengeException)
            val used = runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "incorrect")
            }.exceptionOrNull() as NativeLoginException
            assertEquals(NativeLoginFailure.CHALLENGE_USED, used.reason)
            assertFalse(harness.cookies.hasSession(harness.profile, "account"))
            assertEquals(1, harness.requests.count { it.first == "POST" })
        }
    }

    @Test
    fun `does not follow an identity provider redirect from native login`() = runBlocking {
        Harness { request, _ -> request.response(code = 302, location = "https://identity.example.test/login") }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            val error = runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull() as InteractiveLoginRequiredException
            assertEquals("INTERACTIVE_EXTERNAL_SSO", error.reason.code.value)
            assertEquals("/[redacted]", diagnoseSync(harness.profile, error).redirectPath)
            assertEquals(3, harness.requests.size)
            assertFalse(harness.cookies.hasSession(harness.profile, "account"))
        }
    }

    @Test
    fun `Samsun follows the start callback with the same jar and imports the rotated session`() = runBlocking {
        Harness { request, jar ->
            assertEquals(profile.loginUrl, request.header("Referer"))
            when (request.url.encodedPath) {
                "/oibs/std/login.aspx" -> request.response(code = 302, location = "/oibs/start.aspx?gkm=synthetic%2Btoken")
                "/oibs/start.aspx" -> {
                    assertEquals("GET", request.method)
                    assertEquals("synthetic+token", request.url.queryParameter("gkm"))
                    assertEquals("synthetic-prelogin", jar.loadForRequest(request.url).first { it.name == "ASP.NET_SessionId" }.value)
                    jar.saveFromResponse(request.url, Cookie.parseAll(request.url, headersOf(
                        "Set-Cookie", "ASP.NET_SessionId=synthetic-rotated; Path=/; HttpOnly",
                        "Set-Cookie", "callback=synthetic-cookie; Path=/oibs; HttpOnly",
                    )))
                    request.response(code = 302, location = "std/index.aspx?curOp=0")
                }
                else -> {
                    assertEquals("GET", request.method)
                    assertEquals("/oibs/std/index.aspx", request.url.encodedPath)
                    assertEquals("curOp=0", request.url.query)
                    assertNull(request.body)
                    val cookies = jar.loadForRequest(request.url).associate { it.name to it.value }
                    assertEquals("synthetic-rotated", cookies["ASP.NET_SessionId"])
                    assertEquals("synthetic-cookie", cookies["callback"])
                    request.response("<html><iframe></iframe></html>")
                }
            }
        }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            val stored = harness.cookies.open(harness.profile, "account")
                .currentCookies(harness.profile.loginUrl.toHttpUrl()).associate { it.name to it.value }
            assertEquals("synthetic-rotated", stored["ASP.NET_SessionId"])
            assertEquals("synthetic-cookie", stored["callback"])
            assertEquals(listOf(
                "GET" to "/oibs/std/login.aspx", "GET" to harness.config.challengeImagePath,
                "POST" to "/oibs/std/login.aspx", "GET" to "/oibs/start.aspx", "GET" to "/oibs/std/index.aspx",
            ), harness.requests)
        }
    }

    @Test
    fun `foreign origins and unlisted same-origin paths are rejected after an intermediate hop`() = runBlocking {
        for ((target, reason) in listOf(
            "https://identity.example.test/login" to NativeLoginFailure.EXTERNAL_SSO,
            "https://obs.samsun.edu.tr:8443/oibs/std/index.aspx" to NativeLoginFailure.EXTERNAL_SSO,
            "/oibs/std/unlisted.aspx" to NativeLoginFailure.UNEXPECTED_POST_RESPONSE,
        )) {
            Harness { request, _ ->
                if (request.method == "POST") request.response(code = 302, location = "/oibs/start.aspx?gkm=synthetic-private")
                else request.response(code = 308, location = "$target?token=synthetic-private")
            }.use { harness ->
                val attempt = harness.client.prepare(harness.profile)
                val issue = runCatching {
                    harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
                }.exceptionOrNull() as NativeLoginException
                assertEquals(reason, issue.reason)
                assertEquals(reason == NativeLoginFailure.EXTERNAL_SSO, issue is InteractiveLoginRequiredException)
                val log = diagnoseSync(harness.profile, issue).line()
                assertTrue(log.contains("path=/oibs/start.aspx"))
                assertFalse(log.contains("gkm") || log.contains("synthetic-private"))
                assertEquals(4, harness.requests.size)
                assertFalse(harness.cookies.hasSession(harness.profile, "account"))
            }
        }
    }

    @Test
    fun `all supported redirects keep the credential post one-shot`() = runBlocking {
        for (status in listOf(301, 302, 303, 307, 308)) {
            Harness { request, _ ->
                if (request.method == "POST") request.response(code = status, location = "/oibs/start.aspx")
                else if (request.url.encodedPath == "/oibs/start.aspx") {
                    assertNull(request.body)
                    request.response(code = status, location = "/oibs/std/index.aspx?curOp=0")
                } else request.response("<html><iframe></iframe></html>")
            }.use { harness ->
                val attempt = harness.client.prepare(harness.profile)
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
                assertEquals(1, harness.requests.count { it.first == "POST" })
            }
        }
    }

    @Test
    fun `looping callbacks stop at the five-hop limit without committing cookies`() = runBlocking {
        Harness { request, _ -> request.response(code = 302, location = "/oibs/start.aspx?gkm=synthetic") }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            val issue = runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull() as NativeLoginException
            assertEquals(NativeLoginFailure.UNEXPECTED_POST_RESPONSE, issue.reason)
            assertEquals(5, harness.requests.count { it == ("GET" to "/oibs/start.aspx") })
            assertFalse(harness.cookies.hasSession(harness.profile, "account"))
        }
    }

    @Test
    fun `returning to login requires interactive sign-in without committing cookies`() = runBlocking {
        Harness { request, _ -> request.response(code = 302, location = "/oibs/std/login.aspx") }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            val issue = runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull() as InteractiveLoginRequiredException
            assertEquals(NativeLoginFailure.RETURNED_TO_LOGIN, issue.reason)
            assertFalse(harness.cookies.hasSession(harness.profile, "account"))
        }
    }

    @Test
    fun `same-origin script location works without executing javascript or repeating the post`() = runBlocking {
        Harness { request, _ ->
            if (request.method == "POST") {
                request.response("<script>window.location.replace('./index.aspx?curOp=0');</script>")
            } else {
                assertEquals("curOp=0", request.url.query)
                request.response("<html><iframe></iframe></html>")
            }
        }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            assertTrue(harness.cookies.hasSession(harness.profile, "account"))
            assertEquals(1, harness.requests.count { it.first == "POST" })
        }
    }

    @Test
    fun `a non-image response has a safe CAPTCHA diagnostic instead of a browser requirement`() = runBlocking {
        Harness(imageAvailable = false) { _, _ -> error("No credentials should be submitted") }.use { harness ->
            val error = runCatching { harness.client.prepare(harness.profile) }.exceptionOrNull() as NativeLoginException
            assertFalse(error is InteractiveLoginRequiredException)
            val diagnostic = diagnoseSync(harness.profile, error)
            assertEquals("INTERACTIVE_CAPTCHA_UNAVAILABLE", diagnostic.code.value)
            assertEquals(harness.config.challengeImagePath, diagnostic.requestPath)
            assertEquals(200, diagnostic.httpStatus)
            assertFalse(diagnostic.line().contains("third-party-html"))
        }
    }

    @Test
    fun `an unrecognized HTTP 200 postback has a protocol diagnostic instead of forcing WebView`() = runBlocking {
        Harness { request, _ -> request.response("<html><div>synthetic-response-body</div></html>") }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            val error = runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull() as NativeLoginException
            assertFalse(error is InteractiveLoginRequiredException)
            assertEquals("INTERACTIVE_UNEXPECTED_POST_RESPONSE", diagnoseSync(harness.profile, error).code.value)
            assertFalse(harness.cookies.hasSession(harness.profile, "account"))
        }
    }

    @Test
    fun `profile selectors control form matching and mismatches stop before the challenge request`() = runBlocking {
        Harness { _, _ -> error("No submit or shell request expected") }.use { harness ->
            val changed = harness.profile.copy(nativeLogin = harness.config.copy(formSelector = "form#different"))
            val error = runCatching { harness.client.prepare(changed) }.exceptionOrNull() as InteractiveLoginRequiredException
            assertEquals("INTERACTIVE_NO_FORM", error.reason.code.value)
            assertEquals(listOf("GET" to "/oibs/std/login.aspx"), harness.requests)
        }
    }

    @Test
    fun `a configured password copy missing from the form stops before requesting a CAPTCHA`() = runBlocking {
        Harness { _, _ -> error("No submit or shell request expected") }.use { harness ->
            val changed = harness.profile.copy(nativeLogin = harness.config.copy(passwordCopyField = "missing-control"))
            val failure = runCatching { harness.client.prepare(changed) }.exceptionOrNull() as NativeLoginException
            assertEquals(NativeLoginFailure.FORM_INCOMPLETE, failure.reason)
            assertEquals(listOf("GET" to "/oibs/std/login.aspx"), harness.requests)
        }
    }

    @Test
    fun `a server policy warning mentioning a password is not invalid credentials and stays out of diagnostics`() = runBlocking {
        Harness { request, _ ->
            request.response("<span id='lblSonuclar'>Şifre yenileme penceresi geçersiz. private-placeholder</span>")
        }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            val failure = runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull() as NativeLoginException
            val diagnostic = diagnoseSync(harness.profile, failure)
            assertEquals("LOGIN_REJECTED_OTHER", diagnostic.code.value)
            assertFalse(diagnostic.line().contains("private-placeholder"))
            assertFalse(harness.cookies.hasSession(harness.profile, "account"))
        }
    }

    @Test
    fun `an HTTP authentication response without an explicit credential warning reports its status`() = runBlocking {
        Harness { request, _ -> request.response("<html>Authentication required</html>", code = 401) }.use { harness ->
            val attempt = harness.client.prepare(harness.profile)
            val failure = runCatching {
                harness.client.signIn(attempt, "account", "sample-student", "sample-password", "sample-answer")
            }.exceptionOrNull() as ObsAccessException
            assertEquals("HTTP_STATUS_401", failure.code.value)
        }
    }

    private class Harness(
        imageAvailable: Boolean = true,
        respond: Harness.(Request, PersistentCookieJar) -> Response,
    ) : AutoCloseable {
        val profile = samsunProfile()
        val config = checkNotNull(profile.nativeLogin)
        val requests = mutableListOf<Pair<String, String>>()
        val cookies = ObsCookieStore(object : DataStore<SessionState> {
            override val data = MutableStateFlow(SessionState())
            override suspend fun updateData(transform: suspend (SessionState) -> SessionState): SessionState =
                transform(data.value).also { data.value = it }
        })
        private lateinit var jar: PersistentCookieJar
        private val http = OfflineHttp { request ->
            requests += request.method to request.url.encodedPath
            assertEquals(profile.loginUrl.toHttpUrl().host, request.url.host)
            when {
                request.method == "GET" && request.url.encodedPath == profile.loginUrl.toHttpUrl().encodedPath -> {
                    jar.saveFromResponse(request.url, Cookie.parseAll(request.url, headersOf(
                        "Set-Cookie", "ASP.NET_SessionId=synthetic-prelogin; Path=/; HttpOnly",
                        "Set-Cookie", "__RequestVerificationToken_example=synthetic-cookie-token; Path=/; HttpOnly",
                    )))
                    request.response(
                        """
                        <form id="form1" method="post" action="./login.aspx">
                        <input name="__LASTFOCUS" type="hidden" value="">
                        <input name="__EVENTTARGET" type="hidden" value="">
                        <input name="__EVENTARGUMENT" type="hidden" value="">
                        <input name="__VIEWSTATE" type="hidden" value="synthetic+view">
                        <input name="__VIEWSTATEGENERATOR" type="hidden" value="synthetic-generator">
                        <input name="__EVENTVALIDATION" type="hidden" value="synthetic-event">
                        <input name="__SCROLLPOSITIONX" type="hidden" value="0">
                        <input name="__SCROLLPOSITIONY" type="hidden" value="0">
                        <input name="${config.usernameField}"><input name="${config.passwordField}" type="password" readonly>
                        <input name="${config.challengeField}">
                        <img id="imgCaptchaImg" src="../captcha/CaptchaImg.aspx">
                        <a id="btnLogin" onclick="btnDoTxtClassOp(this,'tr');" href="javascript:__doPostBack('btnLogin','')">Giriş</a>
                        <a id="eDevlet" href="https://identity.example.test/login">e-Devlet ile Giriş</a>
                        <input name="${config.passwordCopyField}" type="password" style="display:none">
                        <input name="txt_scrWidth" type="text" style="display:none">
                        <input name="txt_scrHeight" type="text" style="display:none">
                        <input name="__RequestVerificationToken" type="hidden" value="synthetic+verification">
                        </form>
                        """.trimIndent(),
                    )
                }
                request.url.encodedPath == config.challengeImagePath -> {
                    assertEquals(
                        mapOf("ASP.NET_SessionId" to "synthetic-prelogin", "__RequestVerificationToken_example" to "synthetic-cookie-token"),
                        jar.loadForRequest(request.url).associate { it.name to it.value },
                    )
                    assertEquals(profile.loginUrl, request.header("Referer"))
                    assertTrue(request.header("Accept").orEmpty().contains("image/jpeg"))
                    if (imageAvailable) request.response().newBuilder()
                        .body(byteArrayOf(1, 2, 3).toResponseBody("image/jpeg; charset=utf-8".toMediaType())).build()
                    else request.response("<div>third-party-html</div>")
                }
                else -> respond(request, jar)
            }
        }
        private val factory = mockk<ObsClientFactory> {
            every { nativeLogin(any(), any()) } answers {
                jar = secondArg()
                NativeLoginTransport(http.client, "synthetic-agent")
            }
        }
        val client = ProlizDirectLoginClient(factory, cookies)

        override fun close() = http.close()
    }

    companion object {
        private fun sessionCookie(request: Request, value: String) =
            Cookie.Builder().name("ASP.NET_SessionId").value(value).path("/")
                .hostOnlyDomain(request.url.host).secure().httpOnly().build()
    }
}
