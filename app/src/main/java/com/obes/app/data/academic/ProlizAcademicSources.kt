package com.obes.app.data.academic

import android.content.Context
import com.obes.app.data.proliz.*
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.ObsRequestTrace
import com.obes.app.data.remote.WebFormsPage
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.UniversityProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.select.Selector

internal class ProlizObsAcademicSource @Inject constructor(private val clients: ObsClientFactory) : ObsAcademicSource {
    override suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot =
        withContext(Dispatchers.IO) {
            val client = clients.create(profile, account.localId)
            val attendanceParser = AttendanceParser(profile.pages.getValue("attendance"))
            val grades = client.gradeTerms(profile)
            val attendance = client.terms("attendance") { term, first ->
                val firstPage = first.parse { attendanceParser.parse(html).expectTerm(term) }
                var current = first
                val items = firstPage.items.toMutableList()
                val pageOptions = current.control("pageControl")
                for (option in pageOptions?.remaining.orEmpty()) {
                    val next = client.choose(current, "pageControl", option)
                    if (next.control("pageControl")?.selected != option) {
                        throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(next.url, status = 200))
                    }
                    items += next.parse { attendanceParser.parse(html).expectTerm(firstPage.term.key) }.items
                    current = next
                }
                firstPage.copy(items = items.distinctBy { it.courseCode to it.section })
            }
            val schedule = client.open("schedule").parse {
                ScheduleParser(profile.pages.getValue("schedule")).parse(html)
            }
            assembleSnapshot(grades, schedule, attendance)
        }

    override suspend fun fetchGrades(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot =
        withContext(Dispatchers.IO) {
            val client = clients.create(profile, account.localId)
            val grades = client.gradeTerms(profile)
            assembleSnapshot(grades, schedule = null, attendance = emptyList()).copy(gradesOnly = true)
        }

    private suspend fun WebFormsPostBackClient.gradeTerms(profile: UniversityProfile): List<ProlizTermPage<ProlizGrade>> {
        val parser = GradeParser(profile.pages.getValue("grades"))
        return terms("grades") { term, page -> page.parse { parser.parse(html).expectTerm(term) } }
    }

    private suspend fun <T> WebFormsPostBackClient.terms(
        pageKey: String,
        read: suspend (String?, WebFormsPage) -> ProlizTermPage<T>,
    ): List<ProlizTermPage<T>> {
        var current = open(pageKey)
        val terms = current.control("termControl")
        val results = mutableListOf(read(terms?.selected, current))
        for (term in terms?.remaining.orEmpty()) {
            current = choose(current, "termControl", term)
            results += read(term, current)
        }
        return results
    }
}

private inline fun <T> WebFormsPage.parse(read: WebFormsPage.() -> T): T = try {
    read()
} catch (failure: ProlizFormatException) {
    throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(url, status = 200), failure)
} catch (_: Selector.SelectorParseException) {
    throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(url, status = 200))
}

internal class BundledDemoAcademicSource @Inject constructor(
    @ApplicationContext context: Context,
    private val profiles: com.obes.app.domain.profile.UniversityProfiles,
) : DemoAcademicSource {
    private val assets = context.assets

    override suspend fun load(profile: UniversityProfile): AcademicSnapshot {
        val fixtureProfile = profiles.load().first { it.id == "samsun-universitesi" }
        return withContext(Dispatchers.IO) { readDemoSnapshot(fixtureProfile) { name ->
            assets.open("demo/$name.html").bufferedReader().use { it.readText() }
        } }
    }
}

internal fun readDemoSnapshot(profile: UniversityProfile, read: (String) -> String): AcademicSnapshot =
    assembleSnapshot(
        listOf("not_listesi_20241", "not_listesi_20251", "not_listesi_20252", "not_listesi").map { name ->
            GradeParser(profile.pages.getValue("grades")).parse(read(name))
        },
        ScheduleParser(profile.pages.getValue("schedule")).parse(read("ders_programi")),
        listOf(AttendanceParser(profile.pages.getValue("attendance")).parse(read("devamsizlik"))),
    )

private fun <T> ProlizTermPage<T>.expectTerm(expected: String?): ProlizTermPage<T> {
    if (expected != null && expected != term.key) throw ProlizFormatException("Unexpected OBS term.")
    return this
}

private data class SelectControl(val name: String, val selected: String, val remaining: List<String>)

private fun WebFormsPage.control(key: String): SelectControl? {
    val selector = definition.selectors[key] ?: return null
    val select = Jsoup.parse(html).selectFirst(selector) ?: return null
    val name = select.attr("name")
    val options = select.getElementsByTag("option")
        .filter { it.attr("value").isNotBlank() && !it.hasAttr("disabled") }
    if (name.isBlank() || options.isEmpty()) return null
    val selected = (options.firstOrNull { it.hasAttr("selected") } ?: options.first()).attr("value")
    return SelectControl(name, selected, options.map { it.attr("value") }.distinct().filterNot { it == selected })
}

private suspend fun WebFormsPostBackClient.choose(page: WebFormsPage, key: String, option: String): WebFormsPage {
    val control = page.parse { control(key) } ?: throw ProlizFormatException("Missing OBS selection control.")
    if (option !in control.remaining) throw ProlizFormatException("Missing OBS selection option.")
    return postBack(page, control.name, fieldOverrides = mapOf(control.name to option))
}

private fun assembleSnapshot(
    grades: List<ProlizTermPage<ProlizGrade>>,
    schedule: ProlizTermPage<ProlizScheduleSlot>?,
    attendance: List<ProlizTermPage<ProlizAttendance>>,
): AcademicSnapshot {
    val courses = linkedMapOf<CourseId, Course>()
    for (page in grades) for (row in page.items) {
        val id = CourseId.from(page.term.key, row.courseCode, row.section, row.courseName)
        courses[id] = Course(id, row.courseName, row.credits, row.ects, PublishedGrade(
            row.midterm, row.finalExam, row.makeup, row.letterGrade, row.average,
        ))
    }
    val records = attendance.flatMap { page -> page.items.flatMap { row ->
        val id = CourseId(page.term.key, row.courseCode, row.section)
        val item = courses[id] ?: Course(id, row.courseName)
        courses[id] = item.copy(localCredits = row.credits ?: item.localCredits)
        listOf(AttendanceComponent.THEORY to row.theory, AttendanceComponent.PRACTICE to row.practice).map {
            (component, hours) ->
            AttendanceRecord(
                id, component, hours.absentHours, hours.allowedHours, hours.totalHours, hours.allowedPercent,
                hours.markedOverLimit, row.failedForAttendance,
            )
        }
    } }
    val slots = schedule?.items?.map { row ->
        val section = row.section ?: courses.keys.singleOrNull {
            it.term == schedule.term.key && it.code == row.courseCode
        }?.section.orEmpty()
        val id = CourseId(schedule.term.key, row.courseCode, section)
        courses.putIfAbsent(id, Course(id, row.courseName))
        ClassSlot(id, row.day, row.startsAt, row.endsAt, row.classroom, row.instructor)
    }.orEmpty()
    val terms = (grades.map { it.term } + attendance.map { it.term } + listOfNotNull(schedule?.term))
        .associate { it.key to it.label }
    return AcademicSnapshot(courses.values.toList(), slots, records, terms, schedule?.term?.key, attendance.map { it.term.key }.toSet())
}
