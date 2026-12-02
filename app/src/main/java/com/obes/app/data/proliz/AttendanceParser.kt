package com.obes.app.data.proliz

import com.obes.app.domain.profile.ObsPage
import org.jsoup.Jsoup

data class ProlizAttendanceHours(
    val absentHours: Double?,
    val allowedHours: Double?,
    val markedOverLimit: Boolean,
    val totalHours: Double? = null,
    val allowedPercent: Double? = null,
)

data class ProlizAttendance(
    val section: String,
    val courseCode: String,
    val courseName: String,
    val credits: Double?,
    val theory: ProlizAttendanceHours,
    val practice: ProlizAttendanceHours,
    val failedForAttendance: Boolean,
)

class AttendanceParser(page: ObsPage) {
    private val markup = ProlizDocument(page)

    fun parse(html: String): ProlizTermPage<ProlizAttendance> {
        val document = Jsoup.parse(html)
        val rows = markup.required(document, "table").select(markup.selector("rows"))
        return ProlizTermPage(markup.term(document), rows.map { row ->
            val totals = markup.text(row, "totals").orEmpty()
            val details = row.selectFirst(markup.selector("details"))?.attr("title")
                .orEmpty().replace("\\n", "\n")
            ProlizAttendance(
                section = markup.requiredText(row, "section"),
                courseCode = markup.requiredText(row, "code"),
                courseName = markup.requiredText(row, "course"),
                credits = markup.text(row, "credits")?.obsNumber(),
                theory = parseHours("Teorik", totals, details),
                practice = parseHours("Uygulama", totals, details),
                failedForAttendance = failed.containsMatchIn(totals),
            )
        })
    }

    private fun parseHours(component: String, totals: String, details: String): ProlizAttendanceHours {
        val count = Regex("""\(\s*$component\s*:\s*($number)\s*\)(\s*\(!\))?""", ignoreCase)
            .find(totals)
        val summary = Regex("""$component\s+Toplamı\s+($number)\s+Saat([^\n]*)""", ignoreCase).find(details)
        val limits = summary?.groupValues?.get(2).orEmpty()
        val limit = Regex("""/\s*($number)\s+Saat""", ignoreCase).find(limits)
        val percent = Regex("""%\s*($number)""").find(limits)
        return ProlizAttendanceHours(
            absentHours = count?.groupValues?.get(1)?.obsNumber(),
            allowedHours = limit?.groupValues?.get(1)?.obsNumber(),
            markedOverLimit = count?.groups?.get(2) != null,
            totalHours = summary?.groupValues?.get(1)?.obsNumber(),
            allowedPercent = percent?.groupValues?.get(1)?.obsNumber(),
        )
    }

    private companion object {
        const val number = """\d+(?:[.,]\d+)?"""
        val ignoreCase = RegexOption.IGNORE_CASE
        val failed = Regex("""\bDz\.\s*Kaldı\b""", ignoreCase)
    }
}
