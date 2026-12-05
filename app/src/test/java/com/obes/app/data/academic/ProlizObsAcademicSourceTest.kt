package com.obes.app.data.academic

import com.obes.app.data.OfflineHttp
import com.obes.app.data.fixture
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.StudyAccount
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProlizObsAcademicSourceTest {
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
            every { factory.create(profile, account.localId) } returns WebFormsPostBackClient(profile, fake.client)
            val grades = ProlizObsAcademicSource(factory).fetchGrades(account, profile)
            assertTrue(grades.gradesOnly)
            assertEquals(8, grades.courses.size)
            assertTrue(grades.schedule.isEmpty() && grades.attendance.isEmpty())
        }
        assertEquals(listOf(profile.pageUrl("grades")), requested)
    }

    @Test
    fun `full sync requests only grades schedule and attendance including postbacks`() = runTest {
        val profile = samsunProfile()
        val account = StudyAccount.Real(profile.id, "local")
        val grades = "/oibs/std/not_listesi_op.aspx"
        val attendance = "/oibs/std/ders_yoklama_durum.aspx"
        val schedule = "/oibs/std/std_time_table.aspx"
        val posted = mutableListOf<Pair<String, String>>()
        val requested = mutableListOf<String>()
        val names = mapOf(grades to "not_listesi", attendance to "devamsizlik", schedule to "ders_programi")

        OfflineHttp { request ->
            val path = request.url.encodedPath
            requested += path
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
            every { factory.create(profile, account.localId) } returns http
            val result = ProlizObsAcademicSource(factory).fetch(account, profile)
            assertEquals(setOf("20261", "20252"), result.termLabels.keys)
            assertEquals(24, result.schedule.size)
            assertEquals(8, result.courses.count { it.id.term == "20252" })
            assertEquals(32, result.attendance.size)
            assertTrue(result.courses.all { it.localCredits != null })
        }
        assertEquals(setOf(grades, attendance, schedule), requested.toSet())
        assertTrue(requested.none { it.endsWith("/ogrenci_donem_ortalamalari.aspx") })
        assertEquals(2, posted.count { it == ("cmbDonemler" to "20252") })
        assertEquals(2, posted.count { it.second == "2" })
    }
}
