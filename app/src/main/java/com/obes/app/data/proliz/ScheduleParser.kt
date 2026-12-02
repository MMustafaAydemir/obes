package com.obes.app.data.proliz

import com.obes.app.domain.profile.ObsPage
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.Locale
import org.jsoup.Jsoup

data class ProlizScheduleSlot(
    val day: DayOfWeek,
    val startsAt: LocalTime,
    val endsAt: LocalTime,
    val courseCode: String,
    val section: String?,
    val courseName: String,
    val classroom: String?,
    val instructor: String?,
)

class ScheduleParser(page: ObsPage) {
    private val markup = ProlizDocument(page)

    fun parse(html: String): ProlizTermPage<ProlizScheduleSlot> {
        val document = Jsoup.parse(html)
        val table = markup.required(document, "table")
        val days = table.select(markup.selector("days")).map { header ->
            weekdays[header.text().lowercase(Locale.forLanguageTag("tr"))]
                ?: throw ProlizFormatException("Unknown OBS weekday.")
        }
        if (days.isEmpty() || days.distinct().size != days.size) {
            throw ProlizFormatException("Invalid OBS schedule headers.")
        }
        val slots = table.select(markup.selector("rows")).flatMap { row ->
            val range = clockRange.matchEntire(markup.requiredText(row, "time"))
                ?: throw ProlizFormatException("Invalid OBS schedule time range.")
            val start = range.timeAt(1)
            val end = range.timeAt(3)
            if (end <= start) throw ProlizFormatException("Invalid OBS schedule order.")
            val cells = row.select(markup.selector("cells"))
            if (cells.size != days.size) throw ProlizFormatException("Invalid OBS schedule columns.")

            cells.zip(days).flatMap { (cell, day) ->
                cell.select(markup.selector("courses")).map { course ->
                    val rawCode = markup.requiredText(course, "code")
                    val parts = courseSection.matchEntire(rawCode)
                    ProlizScheduleSlot(
                        day = day,
                        startsAt = start,
                        endsAt = end,
                        courseCode = parts?.groupValues?.get(1)?.trim() ?: rawCode,
                        section = parts?.groupValues?.get(2),
                        courseName = markup.requiredText(course, "course"),
                        classroom = markup.text(course, "room"),
                        instructor = markup.text(course, "instructor"),
                    )
                }
            }
        }
        return ProlizTermPage(markup.term(document), slots.sortedWith(
            compareBy(ProlizScheduleSlot::day, ProlizScheduleSlot::startsAt),
        ))
    }

    private fun MatchResult.timeAt(index: Int): LocalTime {
        val hour = groupValues[index].toInt()
        val minute = groupValues[index + 1].toInt()
        if (hour !in 0..23 || minute !in 0..59) {
            throw ProlizFormatException("Invalid OBS schedule time.")
        }
        return LocalTime.of(hour, minute)
    }

    private companion object {
        val clockRange = Regex("""(\d{1,2}):(\d{2})\s*[-–]\s*(\d{1,2}):(\d{2})""")
        val courseSection = Regex("""(.+)\(([^()]+)\)""")
        val weekdays = mapOf(
            "pazartesi" to DayOfWeek.MONDAY, "salı" to DayOfWeek.TUESDAY,
            "çarşamba" to DayOfWeek.WEDNESDAY, "perşembe" to DayOfWeek.THURSDAY,
            "cuma" to DayOfWeek.FRIDAY, "cumartesi" to DayOfWeek.SATURDAY,
            "pazar" to DayOfWeek.SUNDAY,
        )
    }
}
