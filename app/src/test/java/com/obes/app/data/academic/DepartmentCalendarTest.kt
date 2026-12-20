package com.obes.app.data.academic

import com.obes.app.data.samsunProfile
import com.obes.app.data.proliz.TranscriptText
import com.obes.app.domain.academic.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DepartmentCalendarTest {
    private val config = samsunProfile().calendar!!
    private val course = Course(CourseId("20261", "YZM101", "1"), "Örnek Ders")
    private val period = AcademicPeriod.parse("20261", "")
    private val calendar = ExamCalendar("20261", period.fallbackLabel, config.zoneId, emptyList(), 0, "yazilimmuhendisligi")
    private val header = listOf("Dersin Kodu", "Dersin Adı", "Şube", "Sınav Tarihi", "Saati", "Derslik")
    private val row = listOf("YZM 101", "Örnek Ders", "01", "4.1.2027", "09:30-10:45", "A5")

    @Test fun matchesOnlyEnrolledSectionAndKeepsLab() {
        val parser = CalendarTable(period, listOf(course))
        val rows = listOf(header, row, row + "extra",
            row.toMutableList().apply { set(1, "Örnek Ders Lab.") },
            row.toMutableList().apply { set(2, "2") },
            row.toMutableList().apply { set(3, "01.04.2027") },
            row.toMutableList().apply { set(0, "ABC100") })
        val exams = parser.parse(rows, "Final").distinct()
        assertEquals(listOf("Final", "Final · Lab"), exams.map { it.exam })
        assertEquals(75, exams.first().duration)
        assertEquals(570, exams.first().startMinute)
        assertEquals("A5", exams.first().room)
    }

    @Test fun nameRequiresUniqueMatchAndCodeHasPriority() {
        val rows = listOf(header, listOf("", "ORNEK DERS", "", "02/01/2027", "10:45"))
        val other = course.copy(id = course.id.copy(code = "TEST102"))
        assertEquals(1, CalendarTable(period, listOf(course)).parse(rows, "Vize").size)
        assertTrue(CalendarTable(period, listOf(course, other)).parse(rows, "Vize").isEmpty())
        assertTrue(CalendarTable(period, listOf(other)).parse(listOf(header, row), "Vize").isEmpty())
    }

    @Test fun filtersTermBeforeSuggestingAndDoesNotChooseTies() {
        val other = course.copy(id = course.id.copy(code = "MKM101"))
        val data = AcademicSnapshot(listOf(course, other.copy(id = other.id.copy(term = "20252"))), scheduleTerm = "20261")
        assertEquals(calendar.departmentId, config.suggest(data.enrolled())?.id)
        assertNull(config.suggest(listOf(course, other)))
        assertEquals("makinemuhendisligi", config.suggest(listOf(other))?.id)
        assertEquals(config.departments.size, config.departments.distinctBy { it.id }.size)
    }

    @Test fun readsSparseXlsxWithMixedStringCellsAndExcelSerials() {
        val stream = ByteArrayOutputStream()
        ZipOutputStream(stream).use { zip ->
            fun add(name: String, data: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.toByteArray())
                zip.closeEntry()
            }
            add("xl/sharedStrings.xml", "<sst><si><t>YZM101</t></si></sst>")
            add("xl/worksheets/sheet1.xml", """<worksheet><sheetData>
                <row><c r="A1" t="inlineStr"><is><t>Ders Kodu</t></is></c>
                <c r="C1" t="inlineStr"><is><t>Tarih</t></is></c>
                <c r="D1" t="inlineStr"><is><t>Saat</t></is></c></row>
                <row><c r="A2" t="s"><v>0</v></c><c r="C2"><v>46384</v></c>
                <c r="D2"><v>0.55208333333333337</v></c></row>
                </sheetData></worksheet>""")
        }
        val exam = CalendarTable(period, listOf(course)).parse(workbook(stream.toByteArray()).single(), "Final").single()
        assertEquals(LocalDate.of(1899, 12, 30).plusDays(46384), exam.date)
        assertEquals(795, exam.startMinute)
    }

    private fun word(value: String, x: Int, y: Int) =
        TranscriptText(value, x.toFloat(), y.toFloat(), x + 12f, y + 6f)

    @Test fun blankSectionRequiresUniqueCourseAndDatesAreNotTimes() {
        val page = listOf(word("Şube", 30, 0), word("YZM101", 5, 15), word("29.12.2026", 55, 15),
            word("11.00", 80, 15))
        val parser = CalendarTable(period, listOf(course))
        assertEquals(660, parser.parse(pdfRows(page), "Final").single().startMinute)
        assertTrue(parser.parse(pdfRows(page + word("2", 30, 15)), "Final").isEmpty())
        val duplicate = course.copy(id = course.id.copy(section = "2"))
        val ambiguous = CalendarTable(period, listOf(course, duplicate))
        assertTrue(ambiguous.parse(pdfRows(page), "Final").isEmpty())
        assertTrue(ambiguous.ambiguous)
    }

    @Test fun mergedDateAppliesToTwoParallelCoursesAndAUniqueName() {
        val page = listOf(word("09:30", 40, 10), word("YZM101", 70, 10), word("ITP253", 120, 10),
            word("09.11.2026", 5, 20), word("10:45", 40, 30), word("Arazi Yönetimi", 70, 30),
            word("10.11.2026", 5, 50), word("09:00", 40, 50), word("Ödev", 60, 50), word("YZM101", 95, 50))
        val courses = listOf(course, Course(CourseId("20261","ITP253","1"),"Ölçme"),
            Course(CourseId("20261","ABC201","1"),"Arazi Yönetimi"))
        val exams = CalendarTable(period, courses).parse(pdfRows(page, setOf("Arazi Yönetimi"), true), "Vize")
        assertEquals(listOf(570, 570, 645), exams.map { it.startMinute })
        assertEquals(setOf(LocalDate.of(2026, 11, 9)), exams.map { it.date }.toSet())
    }

    @Test fun gridUsesMatchingDateColumnAndDoesNotReuseDroppedCourses() {
        val grid = listOf(listOf("SAAT", "Pazartesi 04.01.2027", "Salı 05.01.2027"),
            listOf("0.375", "", "YZM101 - Örnek Ders Derslik: D2"))
        val exam = CalendarTable(period, listOf(course)).parse(grid, "Final").single()
        assertEquals(LocalDate.of(2027, 1, 5), exam.date)
        assertEquals(540, exam.startMinute)
        assertEquals("D2", exam.room)
        val roster = AcademicSnapshot(scheduleTerm = "20261")
        val dropped = calendar.copy(exams = listOf(exam)).forSnapshot(roster, fullSync = true)
        assertTrue(dropped.exams.isEmpty())
        assertTrue(dropped.activeCourses(roster.copy(courses = listOf(course))).isEmpty())
    }

    @Test fun publicExportRejectsImpersonators() {
        val path = "/spreadsheets/d/abc/edit?usp=sharing"
        assertNull("https://docs.google.com.example.org$path".toHttpUrl().exportUrl())
        assertNull("http://docs.google.com$path".toHttpUrl().exportUrl())
        assertEquals("https://docs.google.com/spreadsheets/d/abc/export?format=xlsx",
            "https://docs.google.com$path".toHttpUrl().exportUrl().toString())
    }

    @Test fun latestNoticeOnlyWithPublicDocAndCacheRecovery() = runTest {
        val archive = """<a href="/old/">2025-2026 Güz Final</a>
            <a href="/graduate/">2026-2027 Güz Yüksek Lisans Final</a>
            <a href="/new/">2026-2027 Güz Final Güncel</a>
            <a href="/prior/">2026-2027 Güz Final</a>"""
        var clock = "09:45"
        val reader = CalendarReader(config, { url ->
            when (url.encodedPath) {
                config.archive -> archive
                "/new/" -> """<article><nav><a href="/menu.pdf">Menü</a></nav><section class="section">
                    <p>Başvuru sonuçları <a href="/results.xlsx">liste</a></p>
                    <a href="https://example.org/file.xlsx">diğer</a>
                    <a href="https://docs.google.com/document/d/abc/edit">Final</a></section>
                    <aside><a href="/final-sinav-takvimi/">Final</a></aside></article>"""
                "/document/d/abc/export" -> {
                    assertEquals("html", url.queryParameter("format"))
                    if (clock.isEmpty()) throw IOException()
                    """<table><tr><th>Kod</th><th>Tarih</th><th>Saat</th></tr>
                        <tr><td>YZM101</td><td>02.01.2027</td><td>$clock</td></tr></table>"""
                }
                else -> error("Unexpected request")
            }.toByteArray()
        })
        val first = reader.read(calendar, listOf(course))
        assertFalse(first.incomplete)
        assertEquals(585, first.exams.single().startMinute)
        clock = "11:00"
        val revision = reader.read(first, listOf(course))
        assertTrue(revision.exams.single().changed)
        clock = ""
        val cached = reader.read(revision, listOf(course))
        assertTrue(cached.incomplete)
        assertEquals(revision.exams, cached.exams)
        assertTrue(cached.forSnapshot(AcademicSnapshot(listOf(course.copy(id = course.id.copy(term = "20262"))))).exams.isEmpty())
    }
}
