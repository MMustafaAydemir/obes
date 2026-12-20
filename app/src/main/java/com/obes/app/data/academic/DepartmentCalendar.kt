package com.obes.app.data.academic

import android.content.Context
import com.obes.app.data.proliz.transcriptText
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.*
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal fun interface DepartmentCalendar {
    suspend fun fetch(config: CalendarDirectory, previous: ExamCalendar, courses: List<Course>): ExamCalendar
}

private fun HttpUrl.safe() = isHttps && port == 443 && username.isEmpty() && password.isEmpty()
internal fun HttpUrl.university(domain: String) = safe() && (host == domain || host.endsWith(".$domain"))

internal fun HttpUrl.exportUrl(): HttpUrl? {
    if (!safe() || host != "docs.google.com") return null
    val (_, type, id) = Regex("""/(document|spreadsheets)/d/([\w-]+)(?:/.*)?""")
        .matchEntire(encodedPath)?.groupValues ?: return null
    val format = if (type == "document") "html" else "xlsx"
    return "https://docs.google.com/$type/d/$id/export?format=$format".toHttpUrl()
}

// Never share the authenticated OBS client, its cookie jar, or its interceptors.
internal object PublicUniversityHttp {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
    private val gate = Mutex()
    private var lastRequest = 0L

    suspend fun download(start: HttpUrl, domain: String, googleExport: Boolean = false): ByteArray = gate.withLock {
        var url = start
        val google = googleExport && start.host == "docs.google.com"
        repeat(5) {
            val target = url
            val allowed = if (google) target.safe() &&
                (target.host == "docs.google.com" || target.host.endsWith(".googleusercontent.com"))
                else target.university(domain)
            if (!allowed) throw IOException("Untrusted calendar redirect")
            delay(401 - (System.nanoTime() - lastRequest) / 1_000_000)
            lastRequest = System.nanoTime()
            client.newCall(Request.Builder().url(target).build()).execute().use { response ->
                if (response.isRedirect) {
                    url = response.header("Location")?.let(target::resolve) ?: throw IOException()
                } else {
                    val source = response.body?.source() ?: throw IOException()
                    if (!response.isSuccessful || source.request(4L * 1024 * 1024 + 1)) throw IOException()
                    return@withLock source.readByteArray()
                }
            }
        }
        throw IOException("Too many redirects")
    }

}

internal class PublicCalendar @Inject constructor(@ApplicationContext private val context: Context) : DepartmentCalendar {
    override suspend fun fetch(config: CalendarDirectory, previous: ExamCalendar, courses: List<Course>) =
        withContext(Dispatchers.IO) {
            val reader = CalendarReader(config, { PublicUniversityHttp.download(it, config.domain, googleExport = true) }) { bytes ->
                val markers = listOf(Regex("""\b[\p{L}]{2,8}[- ]?\d{3,4}\b|\b\d{1,2}[./-]\d{1,2}[./-]\d{4}\b|\b\d{1,2}[:.]\d{2}\b|\b(?i:ödev|şube)\b|\bLab\w*|\b(?:\d{1,2}|[A-Z])\b"""))
                val selected = config.departments.single { it.id == previous.departmentId }
                val siblings = config.departments.filter { it.site == selected.site }
                val headings = if (siblings.size > 1) siblings.map { it.name + " Programı" } else emptyList()
                val names = courses.map { it.name.trim() }.filter { it.length in 5..120 }.toSet()
                val namePatterns = (names + headings).map { Regex("(?iu)(?<![\\p{L}0-9])" + Regex.escape(it) + "(?![\\p{L}0-9])") }
                transcriptText(context, bytes, markers + namePatterns).map { page ->
                    val sections = page.filter { word -> headings.any { it.equals(word.text, true) } }.sortedBy { it.top }
                    val relevant = if (sections.isEmpty()) page else page.filter { word ->
                        sections.lastOrNull { it.midY <= word.midY }?.text.equals(selected.name + " Programı", true)
                    }
                    pdfRows(relevant, relevant.map { it.text }.filter { text -> names.any { it.equals(text, true) } }.toSet(),
                        allowMerged = selected.unit != null)
                }
            }
            withTimeoutOrNull(60000) { reader.read(previous, courses) } ?: throw IOException("Calendar timeout")
        }
}

internal fun kinds(text: String): List<String> {
    val t = text.foldExam()
    if ("mazeret" in t) return listOf("Mazeret")
    return buildList {
        if ("ara sinav" in t || "vize" in t) add("Vize")
        if ("final" in t || "donem sonu" in t || "yariyil sonu" in t) add("Final")
        if ("butunleme" in t) add("Bütünleme")
    }
}

private fun excluded(text: String) = listOf("yuksek lisans","lisansustu","doktora","basvuru","sonuc","tek ders")
    .any { it in text.foldExam() }

internal class CalendarReader(
    private val config: CalendarDirectory,
    private val get: suspend (HttpUrl) -> ByteArray,
    private val pdf: (ByteArray) -> List<List<List<String>>> = { emptyList() },
) {
    private suspend fun page(url: HttpUrl) = Jsoup.parse(get(url).toString(Charsets.UTF_8), url.toString())

    private fun tables(doc: Document) = doc.select(config.rows).map { row -> row.children().map { it.text() } }

    private fun documents(doc: Document, kind: String, combined: Boolean, unit: String? = null): List<HttpUrl> =
        doc.select(config.files).mapNotNull { element ->
            val link = listOf("href","src","data").firstNotNullOfOrNull { element.absUrl(it).toHttpUrlOrNull() }
                ?: return@mapNotNull null
            val origin = doc.location().toHttpUrlOrNull()
            if (link.host == origin?.host && link.encodedPath == origin.encodedPath) return@mapNotNull null
            val title = element.closest("p,li")?.text().orEmpty().ifBlank { element.text() }
            if (unit != null && "bolumu" in title.foldExam() && unit.foldExam() !in title.foldExam())
                return@mapNotNull null
            val labels = kinds(element.text()).ifEmpty { kinds(title) }
            if (excluded(title) || "kurallari" in title.foldExam() ||
                (combined && labels.singleOrNull() != kind) || (labels.isNotEmpty() && kind !in labels))
                return@mapNotNull null
            link.exportUrl() ?: link.takeIf { it.university(config.domain) &&
                (it.encodedPath.substringAfterLast('.').lowercase() in setOf("xlsx","pdf","html","htm") ||
                    it.encodedPath.endsWith("/") && "sinav" in it.encodedPath) }
        }.distinct().take(6)

    suspend fun read(previous: ExamCalendar, courses: List<Course>): ExamCalendar {
        val period = AcademicPeriod.parse(previous.term, previous.label)
        val department = config.departments.single { it.id == previous.departmentId }
        val home = department.site.toHttpUrl()
        val archive = requireNotNull(home.resolve(department.archive ?: config.archive))
        val index = try { page(archive) } catch (_: IOException) { page(home) }
        val sources = linkedMapOf<String, String>()
        for (a in index.select(config.links)) {
            val title = a.text()
            val expanded = Regex("""\b(\d{2})[-–/](\d{2})\b""").replace(title) {
                "20" + it.groupValues[1] + "-20" + it.groupValues[2]
            }
            val term = AcademicPeriod.parse("", expanded)
            if (excluded(title) || period.yearStart == null || term.yearStart != period.yearStart ||
                term.season != period.season || period.season == 0) continue
            val url = a.absUrl("href").toHttpUrlOrNull() ?: continue
            if (url.university(config.domain)) kinds(title).forEach { sources.putIfAbsent(it, url.toString()) }
        }
        val found = mutableListOf<ScheduledExam>()
        var incomplete = sources.isEmpty()
        for ((kind, address) in sources) {
            val old = previous.exams.filter { it.exam.substringBefore(" ·") == kind }
            val fresh = mutableListOf<ScheduledExam>()
            var failed = false
            try {
                val doc = page(address.toHttpUrl())
                val combined = sources.values.count { it == address } > 1
                val downloaded = mutableMapOf<HttpUrl, ByteArray>()
                val files = documents(doc, kind, combined, department.unit).flatMap { link ->
                    if (link.encodedPath.endsWith("/")) {
                        val data = get(link)
                        downloaded[link] = data
                        if (data.firstOrNull() == 37.toByte() || data.firstOrNull() == 80.toByte())
                            return@flatMap listOf(link)
                        val detail = Jsoup.parse(data.decodeToString(), link.toString())
                        val nested = documents(detail, kind, false).filterNot { it.encodedPath.endsWith("/") }
                        nested.ifEmpty { listOf(link) }
                    } else listOf(link)
                }.distinct().take(6)
                val table = CalendarTable(period, courses)
                if (!combined) fresh += table.parse(tables(doc), kind)
                for (url in files) {
                    val bytes = downloaded[url] ?: get(url)
                    val sheets = when {
                        bytes.take(2) == listOf(80.toByte(), 75.toByte()) -> workbook(bytes)
                        bytes.take(4).toByteArray().decodeToString() == "%PDF" -> pdf(bytes)
                        else -> listOf(tables(Jsoup.parse(bytes.toString(Charsets.UTF_8))))
                    }
                    val fileTable = CalendarTable(period, courses)
                    sheets.forEach { sheet ->
                        val heading = sheet.firstOrNull()?.joinToString(" ").orEmpty()
                        val declared = kinds(heading)
                        if (declared.isEmpty() || declared.singleOrNull() == kind)
                            fresh += fileTable.parse(sheet, kind)
                    }
                    if (!fileTable.recognized || fileTable.ambiguous) failed = true
                }
                if (table.ambiguous || files.isEmpty() && !table.recognized) failed = true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            }
            if (failed) {
                incomplete = true
                found += old.filter { saved ->
                    fresh.none { it.code == saved.code && it.section == saved.section && it.exam == saved.exam }
                }
            }
            for ((_, group) in fresh.distinct().groupBy { Triple(it.code.ifEmpty { it.course }, it.section, it.exam) }) {
                val exam = group.singleOrNull()
                if (exam == null) {
                    incomplete = true
                    continue
                }
                val last = old.singleOrNull { it.code == exam.code && it.course == exam.course && it.section == exam.section && it.exam == exam.exam }
                found += exam.copy(changed = last != null &&
                    (last.epochDay != exam.epochDay || last.startMinute != exam.startMinute))
            }
        }
        val missing = previous.sources.filterKeys { it !in sources }
        if (missing.isNotEmpty()) {
            incomplete = true
            found += previous.exams.filter { it.exam.substringBefore(" ·") in missing }
        }
        return previous.copy(exams = found.distinct(), sources = missing + sources, incomplete = incomplete)
    }
}
