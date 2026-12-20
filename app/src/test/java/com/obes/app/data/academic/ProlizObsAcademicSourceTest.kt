package com.obes.app.data.academic

import com.obes.app.data.OfflineHttp
import com.obes.app.data.fixture
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.SessionExpiryInterceptor
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.CourseId
import com.obes.app.domain.academic.PublishedExam
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.SocketException
import kotlinx.coroutines.runBlocking

class ProlizObsAcademicSourceTest {
    @Test
    fun `one course postback supplies the entire batch including Vize Maz`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val course = CourseId("20261", "SYN01", "2")
        val grades = fixture("samsun_course_statistics_postback").replace("Mazeret: 76", "Vize Maz.: 76")
        val methods = mutableListOf<String>()
        OfflineHttp { request ->
            methods += request.method
            request.response(if (request.method == "POST") fixture("samsun_statistics_midterms") else grades)
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val values = ProlizObsAcademicSource(factory).fetchExamAverages(
                account, profile, course, setOf(PublishedExam.MIDTERM, "vize maz", PublishedExam.FINAL),
            )
            assertEquals(FetchedExamAverage(61.23, false), values[PublishedExam.MIDTERM])
            assertEquals(FetchedExamAverage(72.45, false), values["vize maz"])
            assertEquals(ExamAverageLookup.ParseMiss(2), values[PublishedExam.FINAL])
            assertEquals(listOf("GET", "POST"), methods)
        }
    }

    @Test
    fun `course href is freshly resolved saved for each exam and posted through the selected account`() = runTest {
        val profile = samsunProfile()
        val course = CourseId("20261", "SYN01", "2")
        val target = "grd_not_listesi\$ctl04\$btnIstatistik"
        val examIds = setOf(PublishedExam.MIDTERM, PublishedExam.FINAL, PublishedExam.EXCUSED_MAKEUP, PublishedExam.MAKEUP)
        val factory = mockk<ObsClientFactory>()
        val grades = fixture("samsun_course_statistics_postback")
        for (slot in AccountSlot.entries) {
            val account = StudyAccount.Real(profile.id, slot.accountId("fixture"))
            val paths = mutableListOf<String>()
            var saved = false
            OfflineHttp { request ->
                paths += request.method + " " + request.url.encodedPath
                if (request.method == "POST") {
                    assertTrue(saved)
                    val body = request.body as FormBody
                    val fields = (0 until body.size).map { body.name(it) to body.value(it) }
                    assertEquals(listOf("synthetic-view-state"), fields.filter { it.first == "__VIEWSTATE" }.map { it.second })
                    assertEquals(target, fields.toMap()["__EVENTTARGET"])
                    assertEquals("", fields.toMap()["__EVENTARGUMENT"])
                    assertEquals("synthetic-verification", fields.toMap()["__RequestVerificationToken"])
                    if (slot == AccountSlot.PRIMARY) request.response(fixture("exam_averages_detail"))
                    else request.response("<iframe src='/oibs/start.aspx'></iframe>")
                } else when (request.url.encodedPath) {
                    "/oibs/start.aspx" -> request.response(code = 302, location = "/oibs/acd/new_not_giris_istatistik.aspx")
                    "/oibs/acd/new_not_giris_istatistik.aspx" -> request.response(fixture("exam_averages_detail"))
                    else -> request.response(grades)
                }
            }.use { fake ->
                every { factory.createExamStatistics(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
                assertEquals(FetchedExamAverage(76.5, inline = false),
                    ProlizObsAcademicSource(factory).fetchExamAverage(account, profile, course, PublishedExam.FINAL) { exams, control ->
                        assertEquals(examIds, exams.toSet())
                        assertEquals(target, control.target)
                        assertEquals("", control.argument)
                        saved = true
                    })
            }
            val expected = listOf("GET /oibs/std/not_listesi_op.aspx", "POST /oibs/std/not_listesi_op.aspx")
            assertEquals(if (slot == AccountSlot.PRIMARY) expected
                else expected + listOf("GET /oibs/start.aspx", "GET /oibs/acd/new_not_giris_istatistik.aspx"), paths)
        }
    }

    @Test
    fun `only a recognized trigger sends a detail request and a missing average is a parse miss`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, "fixture")
        val course = CourseId("20261", "SYN01", "2")
        val grades = fixture("exam_averages_inline")
        val paths = mutableListOf<String>()
        OfflineHttp { request ->
            paths += request.url.encodedPath
            if (request.url.encodedPath.endsWith("/exam_statistics.aspx")) request.response("<html><body></body></html>")
            else request.response(grades)
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val source = ProlizObsAcademicSource(factory)
            assertEquals(ExamAverageLookup.NoTrigger(courseHasTrigger = true),
                source.fetchExamAverage(account, profile, course, PublishedExam.MAKEUP))
            assertEquals(ExamAverageLookup.ParseMiss(),
                source.fetchExamAverage(account, profile, course, PublishedExam.FINAL))
        }
        assertEquals(listOf("not_listesi_op.aspx", "not_listesi_op.aspx", "exam_statistics.aspx"),
            paths.map { it.substringAfterLast('/') })
    }

    @Test
    fun `socket reset retries once with a fresh form for the same account`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val course = CourseId("20261", "SYN01", "2")
        val requests = mutableListOf<String>()
        var fallbackState: String? = null
        val form = fixture("exam_statistics_ajax_form")
        OfflineHttp { request ->
            requests += request.method
            when (requests.size) {
                1 -> request.response(form)
                2 -> throw SocketException("Connection reset")
                3 -> request.response(form.replace("synthetic-original", "synthetic-reopened"))
                else -> {
                    val fields = request.body as FormBody
                    fallbackState = (0 until fields.size).firstOrNull { fields.name(it) == "__VIEWSTATE" }?.let(fields::value)
                    request.response(fixture("exam_averages_detail"))
                }
            }
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            assertEquals(FetchedExamAverage(64.25, inline = false),
                ProlizObsAcademicSource(factory).fetchExamAverage(account, profile, course, PublishedExam.MAKEUP))
            io.mockk.verify(exactly = 1) { factory.createExamStatistics(profile, account.localId) }
        }
        assertEquals(listOf("GET", "POST", "GET", "POST"), requests)
        assertEquals("synthetic-reopened", fallbackState)
    }

    @Test
    fun `secondary Vize Maz reads the excused section with the existing id and distinguishes missing values`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val course = CourseId("20261", "SYN01", "2")
        val grades = Jsoup.parse(fixture("exam_averages_inline")).apply {
            val row = select("#grd_not_listesi tr").last()!!
            row.child(4).html("<span>Vize: 65</span><span>Vize Maz.: 79</span>")
            row.child(8).html("""<a class="exam-detail" href="./exam_statistics.aspx">İstatistik</a>""")
        }
        var detail = fixture("samsun_statistics_midterms")
        OfflineHttp { request ->
            request.response(if (request.url.encodedPath.endsWith("/exam_statistics.aspx")) detail else grades.outerHtml())
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val source = ProlizObsAcademicSource(factory)
            suspend fun read(id: String) = source.fetchExamAverage(account, profile, course, id)
            assertEquals(FetchedExamAverage(61.23, inline = false), read(PublishedExam.MIDTERM))
            assertEquals(FetchedExamAverage(72.45, inline = false), read("vize maz"))
            detail = detail.replace("72,45", "—")
            assertEquals(ExamAverageLookup.Unpublished, read("vize maz"))
            detail = detail.replace("—", "bozuk")
            assertEquals(ExamAverageLookup.ParseMiss(1), read("vize maz"))
        }
    }

    @Test
    fun `course statistics opens the same popup for four exams and selects the requested average`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, "fixture")
        val course = CourseId("20261", "SYN01", "2")
        val grades = Jsoup.parse(fixture("exam_averages_inline")).apply {
            val row = select("#grd_not_listesi tr").last()!!
            row.child(4).html("<span data-class-average='80'>Arasınav: 65</span><span>Final: 78</span>" +
                "<span>Mazeret: 72</span><span>Bütünleme: 83</span>")
            row.child(8).html("""<a title="İstatistik" href="#" onclick="window.open('./exam_statistics.aspx?sample=1', '_blank'); return false;">İstatistik</a>""")
        }
        val requested = mutableListOf<String>()
        OfflineHttp { request ->
            requested += request.url.encodedPath
            if (request.url.encodedPath.endsWith("/exam_statistics.aspx")) request.response(fixture("exam_averages_detail"))
            else request.response(grades.outerHtml())
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val source = ProlizObsAcademicSource(factory)
            val averages = mapOf(PublishedExam.MIDTERM to 61.25, PublishedExam.FINAL to 76.5,
                PublishedExam.EXCUSED_MAKEUP to 53.75, PublishedExam.MAKEUP to 64.25)
            for ((exam, average) in averages) {
                assertEquals(FetchedExamAverage(average, inline = false), source.fetchExamAverage(account, profile, course, exam))
            }
        }
        assertEquals(4, requested.count { it.endsWith("/exam_statistics.aspx") })
    }

    @Test
    fun `detail reads fresh state of the matching secondary term for postback and URL`() = runTest {
        val profile = samsunProfile()
        val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))
        val course = CourseId("20252", "SYN01", "2")
        val page = checkNotNull(profile.pageUrl("grades"))
        val expected = fixture("exam_averages_detail")
        val termRequests = mutableListOf<String>()
        OfflineHttp(SessionExpiryInterceptor(profile)) { request ->
            val form = request.body as? FormBody
            val fields = if (form == null) emptyMap() else
                (0 until form.size).associate { form.name(it) to form.value(it) }
            when {
                request.url.encodedPath.endsWith("/exam_statistics.aspx") -> {
                    assertEquals(page, request.header("Referer"))
                    assertEquals("1", request.url.queryParameter("sample"))
                    request.response(expected)
                }
                fields["__EVENTTARGET"] == "grid\$stats" -> {
                    assertEquals(page, request.header("Referer"))
                    assertEquals("midterm", fields["__EVENTARGUMENT"])
                    assertEquals("20252", fields["cmbDonemler"])
                    assertEquals("fresh-state", fields["__VIEWSTATE"])
                    assertEquals("synthetic-generator", fields["__VIEWSTATEGENERATOR"])
                    assertEquals("synthetic-validation", fields["__EVENTVALIDATION"])
                    assertEquals("synthetic-token", fields["__RequestVerificationToken"])
                    request.response(expected)
                }
                fields["__EVENTTARGET"] == "cmbDonemler" -> {
                    val selected = fields.getValue("cmbDonemler")
                    termRequests += selected
                    val html = Jsoup.parse(fixture("exam_averages_inline"))
                    html.select("#cmbDonemler option").forEach {
                        if (it.attr("value") == selected) it.attr("selected", "selected") else it.removeAttr("selected")
                    }
                    html.selectFirst("[name=__VIEWSTATE]")!!.attr("value", "fresh-state")
                    request.response(html.outerHtml())
                }
                else -> request.response(fixture("exam_averages_inline"))
            }
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, secondary.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val source = ProlizObsAcademicSource(factory)
            assertEquals(FetchedExamAverage(61.25, inline = false),
                source.fetchExamAverage(secondary, profile, course, PublishedExam.MIDTERM))
            assertEquals(FetchedExamAverage(76.5, inline = false),
                source.fetchExamAverage(secondary, profile, course, PublishedExam.FINAL))
        }
        assertEquals(listOf("20252", "20252"), termRequests)
    }

    @Test
    fun `detail rejects foreign destinations and detects both forms of session expiry`() {
        val profile = samsunProfile()
        val real = StudyAccount.Real(profile.id, "fixture")
        val course = CourseId("20261", "SYN01", "2")
        val html = fixture("exam_averages_inline")
        OfflineHttp(SessionExpiryInterceptor(profile)) { request ->
            when {
                request.url.encodedPath.endsWith("/exam_statistics.aspx") ->
                    request.response(code = 302, location = profile.loginUrl)
                request.method == "POST" -> request.response(fixture("login"))
                else -> request.response(html)
            }
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, real.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val source = ProlizObsAcademicSource(factory)
            for (examId in listOf(PublishedExam.MIDTERM, PublishedExam.FINAL)) {
                assertThrows(SessionExpiredException::class.java) {
                    runBlocking { source.fetchExamAverage(real, profile, course, examId) }
                }
            }
        }
        OfflineHttp { request ->
            assertEquals(profile.pageUrl("grades"), request.url.toString())
            request.response(html.replace("./exam_statistics.aspx", "https://foreign.example/exam_statistics.aspx"))
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            every { factory.createExamStatistics(profile, real.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val source = ProlizObsAcademicSource(factory)
            val failure = runBlocking {
                runCatching { source.fetchExamAverage(real, profile, course, PublishedExam.FINAL) }.exceptionOrNull()
            }
            assertInstanceOf(IOException::class.java, failure)
        }
    }

    @Test
    fun `session recovery verifies a protected grade document without a login post`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, "local")
        val factory = mockk<ObsClientFactory>()
        var calls = 0
        OfflineHttp { request ->
            calls++
            assertEquals("GET", request.method)
            assertEquals(profile.pageUrl("grades"), request.url.toString())
            request.response(fixture("not_listesi"))
        }.use { fake ->
            io.mockk.coEvery { factory.createWithSession(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            assertTrue(ProlizObsAcademicSource(factory).hasProtectedAccess(account, profile))
        }
        assertEquals(1, calls)
    }

    @Test
    fun `periodic grade checks only request the grade page`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, "local")
        val html = Jsoup.parse(fixture("not_listesi")).apply {
            select("#cmbDonemler option:not([selected])").remove()
        }.outerHtml()
        val requested = mutableListOf<String>()

        OfflineHttp { request ->
            requested += request.url.toString()
            request.response(html)
        }.use { fake ->
            val factory = mockk<ObsClientFactory>()
            io.mockk.coEvery { factory.createWithSession(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val grades = ProlizObsAcademicSource(factory).fetchGrades(account, profile)
            assertTrue(grades.gradesOnly)
            assertEquals(8, grades.courses.size)
            assertTrue(grades.schedule.isEmpty() && grades.attendance.isEmpty())
        }
        assertEquals(listOf(profile.pageUrl("grades")), requested)
    }

    @Test
    fun `full sync reads grades schedule attendance and official AGNO through the student menu`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, "local")
        val grades = "/oibs/std/not_listesi_op.aspx"
        val attendance = "/oibs/std/ders_yoklama_durum.aspx"
        val schedule = "/oibs/std/std_time_table.aspx"
        val shell = "/oibs/std/index.aspx"
        val wrapper = "/oibs/start.aspx"
        val average = "/oibs/std/ogrenci_donem_ortalamalari.aspx"
        val posted = mutableListOf<Pair<String, String>>()
        val requested = mutableListOf<String>()
        val names = mapOf(grades to "not_listesi", attendance to "devamsizlik", schedule to "ders_programi")

        OfflineHttp { request ->
            val path = request.url.encodedPath
            requested += path
            when (path) {
                shell -> return@OfflineHttp request.response("""<a href="#" onclick="menu_close('/oibs/start.aspx?gkm=synthetic')">Dönem Ortalamaları</a>""")
                wrapper -> {
                    assertEquals("synthetic", request.url.queryParameter("gkm"))
                    return@OfflineHttp request.response("""<iframe src="$average"></iframe>""")
                }
                average -> return@OfflineHttp request.response("""
                    <table id="grdOrtalamasi"><tr><th>Dönem</th><th>Dönem Ortalaması</th><th>Genel Ortalama</th></tr>
                    <tr><td>2025-2026 Bahar</td><td>3,70</td><td>3,42</td></tr>
                    <tr><td>2025-2026 Güz</td><td>3,10</td><td>3,10</td></tr></table>
                """.trimIndent())
            }
            check(path in names) { "Unexpected academic request: $path" }
            val form = request.body as? FormBody
            val fields = if (form == null) emptyMap() else
                (0 until form.size).associate { form.name(it) to form.value(it) }
            val term = fields["cmbDonemler"] ?: "20261"
            val pager = "grdGenel\$ctl11\$cmb_PageSelector"
            val page = fields[pager] ?: "1"
            fields["__EVENTTARGET"]?.let { posted += it to fields.getValue(it) }

            val html = Jsoup.parse(fixture(names.getValue(path)))
            val terms = html.select("#cmbDonemler option")
            terms.filter { it.attr("value") !in setOf("20261", "20252") }.forEach { it.remove() }
            terms.forEach {
                it.removeAttr("selected")
                if (it.attr("value") == term) it.attr("selected", "selected")
            }
            if (path == attendance) {
                val row = html.select("#grdGenel tr:has(> td:eq(8))").last()!!
                if (page == "1") row.remove()
                else html.select("#grdGenel tr:has(> td:eq(8))").filterNot { it == row }.forEach { it.remove() }
                val select = html.selectFirst("#grdGenel_cmb_PageSelector")!!
                select.empty()
                listOf("1", "2").forEach { value ->
                    select.appendElement("option").attr("value", value).text(value).also {
                        if (page == value) it.attr("selected", "selected")
                    }
                }
            }
            request.response(html.outerHtml())
        }.use { fake ->
            val http = WebFormsPostBackClient(profile, fake.client)
            val factory = mockk<ObsClientFactory>()
            io.mockk.coEvery { factory.createWithSession(profile, account.localId) } returns http
            io.mockk.mockkStatic("com.obes.app.data.remote.SyncDiagnosticLogKt")
            val result = try {
                every { com.obes.app.data.remote.reportSyncDiagnostic(any()) } returns Unit
                ProlizObsAcademicSource(factory).fetch(account, profile)
            } finally {
                io.mockk.unmockkStatic("com.obes.app.data.remote.SyncDiagnosticLogKt")
            }
            assertEquals(3.42, result.officialAgno)
            assertEquals(setOf("20261", "20252"), result.termLabels.keys)
            assertEquals(24, result.schedule.size)
            assertEquals(8, result.courses.count { it.id.term == "20252" })
            assertEquals(32, result.attendance.size)
            assertTrue(result.courses.all { it.localCredits != null })
        }
        assertEquals(setOf(grades, attendance, schedule, shell, wrapper, average), requested.toSet())
        assertEquals(2, posted.count { it == ("cmbDonemler" to "20252") })
        assertEquals(2, posted.count { it.second == "2" })
    }
}
