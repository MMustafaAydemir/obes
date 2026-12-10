package com.obes.app.data.proliz

import com.obes.app.data.fixture
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.PublishedExam
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ExamStatisticsParserTest {
    @Test
    fun `Samsun section rows bind each published average to its own exam heading`() {
        val parser = GradeParser(samsunProfile().pages.getValue("grades"))
        val html = fixture("samsun_statistics_key_value")
        assertEquals(63.45, parser.detail(html, PublishedExam.MIDTERM, false))
        assertEquals(76.5, parser.detail(html, PublishedExam.FINAL, false))
        assertEquals(71.25, parser.detail(html, PublishedExam.MAKEUP, false))
        assertNull(parser.detail(html, PublishedExam.EXCUSED_MAKEUP, false))
        assertEquals(3, parser.inspectDetail(html, PublishedExam.MIDTERM, false).availableTypes)
    }

    @Test
    fun `score distribution weights exact scores by their counts without treating counts as marks`() {
        val parser = GradeParser(samsunProfile().pages.getValue("grades"))
        val html = """
            <table data-exam-participants><tr><th>Vize</th><th>Frekans</th></tr>
            <tr><td>40</td><td>3</td></tr><tr><td>80</td><td>1</td></tr></table>
        """.trimIndent()
        val result = parser.inspectDetail(html, PublishedExam.MIDTERM, false)
        assertEquals(50.0, result.average?.value)
        assertTrue(result.average?.computed == true)
        assertNull(parser.detail(html, PublishedExam.FINAL, false))
    }

    private val parser = GradeParser(samsunProfile().pages.getValue("grades"))

    @Test
    fun `inline class averages bind to each exam and never read a course average or score`() {
        val (inline, lazy) = parser.parse(fixture("exam_averages_inline")).items
        val exams = inline.parsedExams.associate { it.exam.id to it.exam }
        assertEquals(71.0, inline.average)
        assertEquals(63.45, exams.getValue(PublishedExam.MIDTERM).classAverage)
        assertEquals(40.0, exams.getValue(PublishedExam.MIDTERM).weightPercent)
        assertEquals(70.7, inline.midterm)
        assertEquals(58.5, exams.getValue(PublishedExam.FINAL).classAverage)
        assertEquals(67.9, exams.getValue(PublishedExam.MAKEUP).classAverage)
        assertEquals(62.4, exams.getValue("quiz").classAverage)
        assertEquals(0.0, exams.getValue("proje").classAverage)
        for (id in listOf("assignment-a", "assignment-b", "laboratuvar", "alıştırma")) {
            assertNull(exams.getValue(id).classAverage)
        }
        assertTrue(lazy.parsedExams.all { it.exam.hasDetail && it.exam.classAverage == null && it.examScoped })
    }

    @Test
    fun `detail response matches the selected exam and refuses an unscoped course value`() {
        val html = fixture("exam_averages_detail")
        assertEquals(61.25, parser.detail(html, PublishedExam.MIDTERM, examScoped = false))
        assertEquals(76.5, parser.detail(html, PublishedExam.FINAL, examScoped = false))
        assertEquals(53.75, parser.detail(html, PublishedExam.EXCUSED_MAKEUP, examScoped = false))
        assertEquals(64.25, parser.detail(html, PublishedExam.MAKEUP, examScoped = false))
        assertNull(parser.detail(html, "ödev", examScoped = false))
        assertNull(parser.detail(html, "kısa sınav", examScoped = true))
        assertNull(parser.detail("<b>Sınıf Ort.: 68,4</b>", PublishedExam.FINAL, examScoped = false))
        assertEquals(68.4, parser.detail("<b>Sınıf Ort.: 68,4</b>", PublishedExam.FINAL, examScoped = true))
        val grades = fixture("exam_averages_inline")
        assertNull(parser.detail(grades, PublishedExam.FINAL, examScoped = true))
        val withDialog = grades.replace("</form>", "<section id='exam-statistics'>$html</section></form>")
        assertEquals(76.5, parser.detail(withDialog, PublishedExam.FINAL, examScoped = false))
    }

    @Test
    fun `compact arasınav and vize have one identity while makeup exams stay separate`() {
        val html = fixture("exam_averages_inline").replace("Vize: 70,7", "Arasınav: 70,7")
            .replace("Bütünleme: 80", "Büt.: 80</span><span>Mazeret Sınavı: 56")
        val result = parser.parse(html).items.first()
        assertEquals(70.7, result.midterm)
        assertEquals(80.0, result.makeup)
        val exams = result.parsedExams.associate { it.exam.id to it.exam }
        assertEquals("Vize", exams.getValue(PublishedExam.MIDTERM).label)
        assertEquals("Bütünleme", exams.getValue(PublishedExam.MAKEUP).label)
        assertEquals(56.0, exams.getValue(PublishedExam.EXCUSED_MAKEUP).score)
        assertEquals(53.0, parser.detail("<table><tr><td>Mazeret Ortalaması:</td><td>53</td></tr></table>",
            PublishedExam.EXCUSED_MAKEUP, examScoped = false))
    }

    @Test
    fun `participant fallback counts zero and valid rows only for the selected exam`() {
        val html = """
            <section data-exam-id="Arasınav">
              <table data-exam-participants>
                <thead><tr><th>Sıra</th><th>Sınav Puanı</th></tr></thead>
                <tbody>
                  <tr><td>1</td><td>0</td></tr>
                  <tr><td>2</td><td>61,5&nbsp;</td></tr>
                  <tr><td>3</td><td>100</td></tr>
                  <tr><td>4</td><td>Sınava Girmedi</td></tr>
                  <tr><td>5</td><td>101</td></tr>
                  <tr><td>6</td><td></td></tr>
                  <tr><td>Ortalama</td><td>90</td></tr>
                </tbody>
                <tfoot><tr><td>Toplam</td><td>95</td></tr></tfoot>
              </table>
            </section>
        """.trimIndent()
        assertEquals(161.5 / 3, parser.detail(html, PublishedExam.MIDTERM, examScoped = false))
        assertNull(parser.detail(html, PublishedExam.FINAL, examScoped = true))
        assertEquals(61.25, parser.detail(fixture("exam_averages_detail").replace("</html>", "$html</html>"),
            PublishedExam.MIDTERM, examScoped = false))
        assertNull(parser.detail(html.replace("data-exam-id=\"Arasınav\"", ""),
            PublishedExam.MIDTERM, examScoped = false))
    }
}
