package com.obes.app.data.proliz

import com.obes.app.domain.profile.ObsPage
import java.util.Locale
import org.jsoup.Jsoup

data class ProlizGrade(
    val section: String,
    val courseCode: String,
    val courseName: String,
    val result: String?,
    val midterm: Double?,
    val finalExam: Double?,
    val makeup: Double?,
    val average: Double?,
    val letterGrade: String?,
    val status: String?,
    val credits: Double? = null,
    val ects: Double? = null,
)

class GradeParser(page: ObsPage) {
    private val markup = ProlizDocument(page)
    private val selectors = page.selectors

    fun parse(html: String): ProlizTermPage<ProlizGrade> {
        val document = Jsoup.parse(html)
        val table = markup.required(document, "table")
        val credits = selectors["creditsHeader"]?.let(table::selectFirst)?.elementSiblingIndex()
        val ects = selectors["ectsHeader"]?.let(table::selectFirst)?.elementSiblingIndex()
        val rows = table.select(markup.selector("rows"))
        return ProlizTermPage(markup.term(document), rows.map { row ->
            val scores = row.select(markup.selector("exams")).mapNotNull { entry ->
                val text = entry.text().replace('\u00a0', ' ')
                val value = text.substringAfter(':', "").obsNumber() ?: return@mapNotNull null
                val label = text.substringBefore(':').trim().lowercase(Locale.forLanguageTag("tr"))
                label to value
            }.toMap()

            ProlizGrade(
                section = markup.requiredText(row, "section"),
                courseCode = markup.text(row, "code").orEmpty(),
                courseName = markup.requiredText(row, "course"),
                result = markup.text(row, "result"),
                midterm = scores["vize"] ?: scores["ara sınav"],
                finalExam = scores["final"] ?: scores["yarıyıl sonu"],
                makeup = scores["büt"] ?: scores["büt."] ?: scores["bütünleme"],
                average = markup.text(row, "average")?.obsNumber(),
                letterGrade = markup.text(row, "letter")
                    ?.takeUnless { selectors["pendingResult"]?.let(row::selectFirst) != null },
                status = markup.text(row, "status"),
                credits = markup.optionalNumber(row, "credits") ?: credits?.let { row.children().getOrNull(it)?.text()?.obsNumber() },
                ects = markup.optionalNumber(row, "ects") ?: ects?.let { row.children().getOrNull(it)?.text()?.obsNumber() },
            )
        })
    }
}
