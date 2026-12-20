package com.obes.app.data.academic

import android.content.Context
import com.obes.app.data.proliz.*
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.ObsRequestTrace
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.data.remote.WebFormsAction
import com.obes.app.data.remote.WebFormsPage
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.remote.examTransportException
import com.obes.app.data.remote.reportSyncDiagnostic
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.UniversityProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.io.EOFException
import java.net.SocketException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.select.Selector
import okhttp3.HttpUrl.Companion.toHttpUrl

internal class ProlizObsAcademicSource @Inject constructor(
    private val clients: ObsClientFactory,
    @ApplicationContext private val context: Context? = null,
) : ObsAcademicSource {
    override suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot =
        withContext(Dispatchers.IO) {
            val client = clients.createWithSession(profile, account.localId)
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
            val snapshot = assembleSnapshot(grades, schedule, attendance)
            val gradedTerms = snapshot.courses.asSequence()
                .filter { profile.grading.points(it.grade?.letter) != null }.map { it.id.term }.toSet()
            snapshot.copy(
                officialAgno = client.readOfficialAgno(account, profile),
                officialTermAverages = client.readOfficialTermAverages(account, profile, snapshot.termLabels.filterKeys {
                    it in gradedTerms
                }),
            )
        }

    private suspend fun WebFormsPostBackClient.readOfficialTermAverages(
        account: StudyAccount.Real, profile: UniversityProfile, terms: Map<String, String>,
    ): Map<String, Double> {
        val app = context ?: return emptyMap()
        if (terms.isEmpty() || "transcript" !in profile.pages || !supportsTranscriptText()) return emptyMap()
        val values = try {
            parseTranscriptTermAverages(transcriptText(app, openTranscript()), terms)
        } catch (expired: SessionExpiredException) {
            throw expired
        } catch (failure: IOException) {
            reportSyncDiagnostic(SyncDiagnostic(
                SyncErrorCode.OFFICIAL_DNO_REQUEST_FAILED, failure.javaClass.simpleName, null, null, null, account.slot,
            ))
            return emptyMap()
        }
        val code = if (values.isEmpty()) SyncErrorCode.OFFICIAL_DNO_NOT_FOUND else SyncErrorCode.OFFICIAL_DNO_UPDATED
        reportSyncDiagnostic(SyncDiagnostic(code, "-", null, null, null, account.slot))
        return values
    }

    private suspend fun WebFormsPostBackClient.readOfficialAgno(
        account: StudyAccount.Real, profile: UniversityProfile,
    ): Double? {
        if ("officialAgno" !in profile.pages) return null
        val value = try {
            open("officialAgno").parse { parseOfficialAgno(html, definition) }
        } catch (expired: SessionExpiredException) {
            throw expired
        } catch (failure: IOException) {
            reportSyncDiagnostic(SyncDiagnostic(
                SyncErrorCode.OFFICIAL_AGNO_REQUEST_FAILED, failure.javaClass.simpleName, null, null, null, account.slot,
            ))
            return null
        }
        val code = if (value != null) SyncErrorCode.OFFICIAL_AGNO_UPDATED else SyncErrorCode.OFFICIAL_AGNO_NOT_FOUND
        reportSyncDiagnostic(SyncDiagnostic(code, "-", null, null, null, account.slot))
        return value
    }

    override suspend fun hasProtectedAccess(account: StudyAccount.Real, profile: UniversityProfile): Boolean =
        withContext(Dispatchers.IO) {
            val page = clients.createWithSession(profile, account.localId).open("grades")
            page.parse { GradeParser(definition).parse(html) }
            true
        }

    override suspend fun fetchGrades(account: StudyAccount.Real, profile: UniversityProfile): AcademicSnapshot =
        withContext(Dispatchers.IO) {
            val client = clients.createWithSession(profile, account.localId)
            val grades = client.gradeTerms(profile)
            assembleSnapshot(grades, schedule = null, attendance = emptyList()).copy(gradesOnly = true)
        }

    override suspend fun fetchExamAverages(
        account: StudyAccount.Real, profile: UniversityProfile, course: CourseId, examIds: Set<String>,
        savePostBack: suspend (List<String>, ExamPostBack) -> Unit,
    ): Map<String, ExamAverageLookup> = withContext(Dispatchers.IO) {
        val client = clients.createExamStatistics(profile, account.localId)
        try {
            client.readExamAverages(profile, course, examIds, savePostBack)
        } catch (failure: IOException) {
            val transport = examTransportException(failure)
            if ((failure as? ObsAccessException)?.trace?.status != null ||
                (transport !is SocketException && transport !is EOFException)
            ) throw failure
            kotlinx.coroutines.delay(400)
            client.readExamAverages(profile, course, examIds, savePostBack)
        }
    }

    private suspend fun WebFormsPostBackClient.readExamAverages(
        profile: UniversityProfile, course: CourseId, examIds: Set<String>,
        savePostBack: suspend (List<String>, ExamPostBack) -> Unit,
    ): Map<String, ExamAverageLookup> {
        val definition = profile.pages["grades"] ?: return emptyMap()
        if (definition.examStatistics == null) return emptyMap()
        val parser = GradeParser(definition)
        val initial = open("grades")
        val control = initial.parse { control("termControl") }
        val page = if (control != null && control.selected != course.term) {
            if (course.term !in control.remaining) return emptyMap()
            choose(initial, "termControl", course.term)
        } else initial
        val row = page.parse { parser.parse(html).expectTerm(course.term) }.items.singleOrNull {
            CourseId.from(course.term, it.courseCode, it.section, it.courseName) == course
        }
        val exams = row?.parsedExams.orEmpty()
        exams.mapNotNull { it.exam.postBack }.distinct().singleOrNull()?.let { postBack ->
            savePostBack(exams.filter { it.exam.postBack == postBack }.map { it.exam.id }, postBack)
        }
        val courseHasTrigger = exams.any { it.action != null }
        // A single course popup often contains every exam, including the excused session.
        val details = mutableMapOf<WebFormsAction, WebFormsPage>()
        return examIds.associateWith { id ->
            val exam = exams.singleOrNull { it.exam.id == id }
                ?: return@associateWith ExamAverageLookup.NoTrigger(courseHasTrigger)
            val inline = exam.exam.classAverage?.let { FetchedExamAverage(it, inline = true) }
            val action = exam.action ?: return@associateWith inline ?: ExamAverageLookup.NoTrigger(courseHasTrigger)
            val detail = details.getOrPut(action) { openDetail(page, action) }
            val parsed = detail.parse { parser.inspectDetail(html, id, exam.examScoped) }
            reportDetailResponse(detail.responseStatus, detail.isDelta, false, parsed.tableCount, parsed.availableTypes)
            when {
                parsed.average != null -> FetchedExamAverage(parsed.average.value, inline = false, computed = parsed.average.computed)
                inline != null -> inline
                parsed.unpublished -> ExamAverageLookup.Unpublished
                else -> {
                    reportUnparsedDetail(detail)
                    ExamAverageLookup.ParseMiss(parsed.availableTypes)
                }
            }
        }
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

    override suspend fun loadCalendar(profile: UniversityProfile): ExamCalendar = withContext(Dispatchers.IO) {
        val page = profiles.load().first { it.id == "samsun-universitesi" }.pages.getValue("demoCalendar")
        val parsed = ExamCalendarParser(page).parse(
            assets.open("demo/sinav_takvimi.html").bufferedReader().use { it.readText() },
        )
        ExamCalendar(parsed.term.key, parsed.term.label, page.selectors.getValue("zoneId"), parsed.items, 0L)
    }

    override suspend fun loadAnnouncements(profile: UniversityProfile): List<Announcement> {
        val fixtureProfile = profiles.load().first { it.id == "samsun-universitesi" }
        val config = checkNotNull(fixtureProfile.announcements)
        return withContext(Dispatchers.IO) {
            val html = assets.open("demo/duyurular.html").bufferedReader().use { it.readText() }
            AnnouncementParser(config).parse(html, fixtureProfile.baseUrl.toHttpUrl()).items.map { it.value }
        }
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
        ), exams = row.parsedExams.map { it.exam })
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
