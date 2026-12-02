package com.obes.app.data.remote

import com.obes.app.data.OfflineHttp
import com.obes.app.data.fixture
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import com.obes.app.domain.profile.ObsMenuRoute
import com.obes.app.domain.academic.SyncErrorCode
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebFormsPostBackClientTest {
    @Test
    fun `the real grade form submits its selected term and existing viewstate`() = runTest {
        var submitted: FormBody? = null
        OfflineHttp { request ->
            if (request.method == "POST") submitted = request.body as FormBody
            request.response(fixture("not_listesi"))
        }.use { fake ->
            val client = WebFormsPostBackClient(samsunProfile(), fake.client)
            client.postBack(
                client.open("grades"),
                "cmbDonemler",
                fieldOverrides = mapOf("cmbDonemler" to "20252"),
            )
        }
        val body = checkNotNull(submitted)
        val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
        assertEquals("20252", fields["cmbDonemler"])
        assertEquals("cmbDonemler", fields["__EVENTTARGET"])
        assertTrue(fields["__VIEWSTATE"]?.isNotEmpty() == true)
        assertTrue(fields["__VIEWSTATEGENERATOR"]?.isNotEmpty() == true)
        assertFalse("__EVENTVALIDATION" in fields)
    }

    @Test
    fun `each postback uses the latest hidden fields and updates the selected term`() = runTest {
        val profile = samsunProfile()
        val submitted = mutableListOf<Map<String, String>>()
        val destination = checkNotNull(profile.pageUrl("grades"))
        OfflineHttp { request ->
            if (request.method == "GET") {
                assertEquals(destination, request.url.toString())
                request.response(form("first"))
            } else {
                assertEquals("/oibs/std/post-target.aspx", request.url.encodedPath)
                val body = request.body as FormBody
                submitted.add((0 until body.size).associate { body.name(it) to body.value(it) })
                request.response(form("next"))
            }
        }.use { fake ->
            val client = WebFormsPostBackClient(profile, fake.client)
            val page = client.open("grades")
            val next = client.postBack(page, "term", fieldOverrides = mapOf("term" to "2"))
            client.postBack(next, "term", "refresh")
        }
        assertEquals(2, submitted.size)
        assertEquals(
            mapOf(
                "__VIEWSTATE" to "first",
                "__VIEWSTATE1" to "first-split",
                "__VIEWSTATEGENERATOR" to "generator",
                "__EVENTVALIDATION" to "first-validation",
                "__EVENTTARGET" to "term",
                "__EVENTARGUMENT" to "",
                "term" to "2",
            ),
            submitted[0],
        )
        assertEquals("next", submitted[1]["__VIEWSTATE"])
        assertEquals("next-validation", submitted[1]["__EVENTVALIDATION"])
        assertEquals("refresh", submitted[1]["__EVENTARGUMENT"])
        assertEquals("1", submitted[1]["term"])
        assertFalse("password" in submitted[1])
    }

    @Test
    fun `a menu wrapper resolves a session specific iframe URL`() = runTest {
        val original = samsunProfile()
        val page = original.pages.getValue("grades").copy(
            path = null,
            menu = ObsMenuRoute("/shell.aspx", "#menu", "data-url", "#content"),
        )
        val profile = original.copy(pages = mapOf("grades" to page))
        val visited = mutableListOf<String>()
        OfflineHttp { request ->
            visited += request.url.encodedPath
            when (request.url.encodedPath) {
                "/shell.aspx" -> request.response("""<a id="menu" data-url="wrapper.aspx">Grades</a>""")
                "/wrapper.aspx" -> request.response("""<iframe id="content" src="start.aspx?gkm=session-value"></iframe>""")
                else -> {
                    assertEquals("session-value", request.url.queryParameter("gkm"))
                    request.response(fixture("not_listesi"))
                }
            }
        }.use { fake ->
            val client = WebFormsPostBackClient(profile, fake.client)
            assertEquals(fixture("not_listesi"), client.open("grades").html)
        }
        assertEquals(listOf("/shell.aspx", "/wrapper.aspx", "/start.aspx"), visited)
    }

    @Test
    fun `an external redirect is rejected before a follow-up request`() = runTest {
        val requests = mutableListOf<String>()
        OfflineHttp { request ->
            requests += request.url.host
            request.response(code = 302, location = "https://other.example.test/page")
        }.use { fake ->
            val client = WebFormsPostBackClient(samsunProfile(), fake.client)
            val failure = runCatching { client.open("grades") }.exceptionOrNull()
            assertEquals(SyncErrorCode.http(302), (failure as ObsAccessException).code)
        }
        assertEquals(listOf("obs.samsun.edu.tr"), requests)
    }

    private fun form(state: String) = """
        <form id="form1" method="post" action="./post-target.aspx">
          <input type="hidden" name="__VIEWSTATE" value="$state">
          <input type="hidden" name="__VIEWSTATE1" value="$state-split">
          <input type="hidden" name="__VIEWSTATEGENERATOR" value="generator">
          <input type="hidden" name="__EVENTVALIDATION" value="$state-validation">
          <input type="hidden" name="__EVENTTARGET" value="">
          <input type="password" name="password" value="not-a-postback-field">
          <select id="cmbDonemler" name="term"><option value="1" selected>First</option><option value="2">Second</option></select>
        </form>
    """.trimIndent()
}
