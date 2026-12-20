package com.obes.app.data.proliz

import com.obes.app.domain.profile.ObsPage
import com.obes.app.domain.academic.PublishedExam
import org.jsoup.Jsoup

internal data class ProlizGrade(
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
    val parsedExams: List<ExamStatisticsParser.ParsedExam> = emptyList(),
)

internal class GradeParser(page: ObsPage) {
    private val markup = ProlizDocument(page)
    private val selectors = page.selectors
    private val statistics = ExamStatisticsParser(page.examStatistics)

    fun detail(html: String, examId: String, examScoped: Boolean): Double? =
        inspectDetail(html, examId, examScoped).average?.value

    fun inspectDetail(html: String, examId: String, examScoped: Boolean): DetailResult {
        val document = Jsoup.parse(html)
        selectors["table"]?.let { document.select(it).remove() }
        statistics.sectionResult(document, examId)?.let {
            return DetailResult(it.average, document.select("table").size, it.availableTypes, it.unpublished)
        }
        val containers = statistics.detailContainers(document).ifEmpty { listOf(document) }
        fun read(type: String, scoped: Boolean): ExamStatisticsParser.DetailAverage? {
            val candidates = containers.mapNotNull { statistics.detail(it, type, scoped) }
            val average = candidates.map { it.value }.distinct().singleOrNull() ?: return null
            return ExamStatisticsParser.DetailAverage(average, candidates.all { it.computed })
        }
        val average = read(examId, examScoped)
        val otherCount = listOf(PublishedExam.MIDTERM, PublishedExam.FINAL, PublishedExam.MAKEUP, PublishedExam.EXCUSED_MAKEUP)
            .count { it != examId && read(it, false) != null }
        return DetailResult(average, document.select("table").size, otherCount + if (average == null) 0 else 1)
    }

    data class DetailResult(
        val average: ExamStatisticsParser.DetailAverage?,
        val tableCount: Int,
        val availableTypes: Int,
        val unpublished: Boolean = false,
    )

    fun parse(html: String): ProlizTermPage<ProlizGrade> {
        val document = Jsoup.parse(html)
        val table = markup.required(document, "table")
        val credits = selectors["creditsHeader"]?.let(table::selectFirst)?.elementSiblingIndex()
        val ects = selectors["ectsHeader"]?.let(table::selectFirst)?.elementSiblingIndex()
        val averageColumns = statistics.columns(table, selectors["average"])
        val rows = table.select(markup.selector("rows"))
        return ProlizTermPage(markup.term(document), rows.map { row ->
            val exams = statistics.exams(row, markup.selector("exams"), averageColumns)
            val scores = exams.associate { it.exam.id to it.exam.score }

            ProlizGrade(
                section = markup.requiredText(row, "section"),
                courseCode = markup.text(row, "code").orEmpty(),
                courseName = markup.requiredText(row, "course"),
                result = markup.text(row, "result"),
                midterm = scores[PublishedExam.MIDTERM],
                finalExam = scores[PublishedExam.FINAL],
                makeup = scores[PublishedExam.MAKEUP],
                average = markup.text(row, "average")?.obsNumber(),
                letterGrade = markup.text(row, "letter")
                    ?.takeUnless { selectors["pendingResult"]?.let(row::selectFirst) != null },
                status = markup.text(row, "status"),
                credits = markup.optionalNumber(row, "credits") ?: credits?.let { row.children().getOrNull(it)?.text()?.obsNumber() },
                ects = markup.optionalNumber(row, "ects") ?: ects?.let { row.children().getOrNull(it)?.text()?.obsNumber() },
                parsedExams = exams,
            )
        })
    }
}
