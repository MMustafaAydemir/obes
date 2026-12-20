package com.obes.app.data.proliz

import com.obes.app.domain.academic.ScheduledExam
import com.obes.app.domain.profile.ObsPage
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import org.jsoup.Jsoup

internal class ExamCalendarParser(page: ObsPage) {
    private val fields = ProlizDocument(page)
    private val dateFormat = DateTimeFormatter.ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT)
    private val timeFormat = DateTimeFormatter.ofPattern("H:mm").withResolverStyle(ResolverStyle.STRICT)
    private val pending = Regex(fields.selector("pendingPattern"))

    fun parse(html: String): ProlizTermPage<ScheduledExam> {
        val document = Jsoup.parse(html)
        val term = fields.term(document)
        val table = fields.required(document, "table")
        val rows = table.select(fields.selector("rows"))
        if (rows.isEmpty() && document.selectFirst(fields.selector("empty")) != null) {
            return ProlizTermPage(term, emptyList())
        }
        fields.required(table, "header")
        if (rows.isEmpty()) throw ProlizFormatException("Unrecognized exam calendar.")
        val exams = rows.map { row ->
            val value = fields.text(row, "date")?.takeUnless(pending::matches)
            val parts = value?.split(' ', limit = 2)
            try {
                val date = parts?.first()?.let { LocalDate.parse(it, dateFormat) }
                val time = parts?.getOrNull(1)?.let { LocalTime.parse(it, timeFormat) }
                ScheduledExam(
                    fields.requiredText(row, "code"), fields.requiredText(row, "course"),
                    fields.requiredText(row, "exam"), date?.toEpochDay(),
                    time?.let { it.hour * 60 + it.minute }, fields.text(row, "room"),
                )
            } catch (_: DateTimeException) {
                throw ProlizFormatException("Invalid exam date or time.")
            }
        }
        return ProlizTermPage(term, exams)
    }
}
