package com.obes.app.data.remote

import com.obes.app.data.OfflineHttp
import com.obes.app.data.fixture
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import com.obes.app.domain.profile.ObsMenuRoute
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.academic.PublishedExam
import com.obes.app.data.proliz.GradeParser
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.Protocol
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class WebFormsPostBackClientTest {
    @Test
    fun `statistics deduplicates identical state and rejects conflicting or empty state`() = runTest {
        val profile = samsunProfile()
        val source = fixture("exam_statistics_ajax_form")
        val state = """<input type="hidden" name="__VIEWSTATE" value="synthetic-original">"""
        for (replacement in listOf("$state$state", "$state<input type='hidden' name='__VIEWSTATE' value=''>",
            "$state<input type='hidden' name='__VIEWSTATE' value='conflict'>", state.replace("synthetic-original", ""))) {
            var submitted: FormBody? = null
            OfflineHttp { request ->
                if (request.method == "GET") request.response(source.replace(state, replacement))
                else {
                    submitted = request.body as FormBody
                    request.response(fixture("exam_averages_detail"))
                }
            }.use { fake ->
                val client = WebFormsPostBackClient(profile, fake.client)
                val page = client.open("grades")
                val result = runCatching { client.openDetail(page, WebFormsAction.PostBack("ctl00\$Stats", "")) }
                val expected = replacement.contains("synthetic-original") && !replacement.contains("conflict")
                assertEquals(expected, result.isSuccess)
                assertEquals(expected, submitted != null)
                submitted?.let { body ->
                    assertEquals(listOf("synthetic-original"), (0 until body.size)
                        .filter { body.name(it) == "__VIEWSTATE" }.map(body::value))
                }
            }
        }
    }

    @Test
    fun `statistics posts AJAX with current fields and opens the popup redirect from the delta`() = runTest {
        val profile = samsunProfile()
        val gradePath = "/oibs/std/not_listesi_op.aspx"
        val startPath = "/oibs/start.aspx"
        val statsPath = "/oibs/acd/new_not_giris_istatistik.aspx"
        val form = fixture("exam_statistics_ajax_form")
        val requests = mutableListOf<Request>()
        var posts = 0
        fun segment(type: String, id: String, content: String) = "${content.length}|$type|$id|$content|"
        val version = segment("#", "", "4")
        val panel = form.substringAfter("""<div id="ctl00_Grades">""").substringBefore("</div>")
            .replace("20261\" selected", "20261\"").replace("20252\">", "20252\" selected>")
        val updated = version + segment("updatePanel", "ctl00_Grades", "$panel<!-- Türkçe | 😃 -->") +
            segment("hiddenField", "__VIEWSTATE", "synthetic-fresh") +
            segment("hiddenField", "__EVENTVALIDATION", "synthetic-validation-new")
        val popup = version + segment("scriptStartupBlock", "ScriptContentNoTags",
            """new ModalPopupWindow("/oibs/start.aspx?gkm=synthetic-key", "İstatistik");""")
        OfflineHttp(SessionExpiryInterceptor(profile)) { request ->
            requests += request
            when (request.url.encodedPath) {
                gradePath -> if (request.method == "GET") request.response(form)
                    else request.response(if (posts++ == 0) updated else popup)
                startPath -> request.response(code = 302, location = "$statsPath?gkm=synthetic-key")
                statsPath -> request.response(fixture("exam_averages_detail"))
                else -> error("Unexpected synthetic route.")
            }
        }.use { fake ->
            val client = WebFormsPostBackClient(profile, fake.client)
            val fresh = client.postBack(client.open("grades"), "cmbDonemler", fieldOverrides = mapOf("cmbDonemler" to "20252"))
            val parser = GradeParser(profile.pages.getValue("grades"))
            assertEquals("20252", parser.parse(fresh.html).term.key)
            val exam = parser.parse(fresh.html).items.single().parsedExams.single { it.exam.id == PublishedExam.MAKEUP }
            val stats = client.openDetail(fresh, checkNotNull(exam.action))
            assertEquals(64.25, parser.detail(stats.html, exam.exam.id, exam.examScoped))
        }
        assertEquals(listOf(gradePath, gradePath, gradePath, startPath, statsPath), requests.map { it.url.encodedPath })
        assertEquals(listOf("GET", "POST", "POST", "GET", "GET"), requests.map { it.method })
        val post = requests[2]
        val body = post.body as FormBody
        val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
        assertEquals("synthetic-fresh", fields["__VIEWSTATE"])
        assertFalse("__VIEWSTATE1" in fields || "__VIEWSTATEFIELDCOUNT" in fields)
        assertEquals("synthetic-generator", fields["__VIEWSTATEGENERATOR"])
        assertEquals("synthetic-validation-new", fields["__EVENTVALIDATION"])
        assertEquals("synthetic-token", fields["__RequestVerificationToken"])
        assertEquals("ctl00\$Grades|ctl00\$Stats", fields["ctl00\$Manager"])
        assertEquals("true", fields["__ASYNCPOST"])
        assertEquals("Delta=true", post.header("X-MicrosoftAjax"))
        assertEquals("XMLHttpRequest", post.header("X-Requested-With"))
        assertEquals(profile.pageUrl("grades"), post.header("Referer"))
        assertEquals(profile.pageUrl("grades"), requests[3].header("Referer"))
        assertEquals(requests[3].url.toString(), requests[4].header("Referer"))
        assertEquals("synthetic-key", requests[3].url.queryParameter("gkm"))
        assertEquals(null, requests[4].header("X-MicrosoftAjax"))
    }

    @Test
    fun `malformed delta fails safely and transport overrides stay scoped`() {
        assertThrows(java.net.ProtocolException::class.java) {
            parseWebFormsDelta("99999999|updatePanel|p|short|")
        }
        val normal = obsHttpClient()
        val stats = examStatisticsTransport(normal)
        assertEquals(30_000, stats.connectTimeoutMillis)
        assertEquals(30_000, stats.readTimeoutMillis)
        assertEquals(30_000, stats.writeTimeoutMillis)
        assertEquals(listOf(Protocol.HTTP_1_1), stats.protocols)
        assertTrue(stats.retryOnConnectionFailure)
        assertFalse(stats.connectionPool === normal.connectionPool)
        assertEquals(normal.dispatcher, stats.dispatcher)
        assertEquals(normal.networkInterceptors, stats.networkInterceptors)
    }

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
