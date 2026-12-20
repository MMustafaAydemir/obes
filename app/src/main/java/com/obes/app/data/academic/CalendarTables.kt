package com.obes.app.data.academic

import com.obes.app.data.proliz.TranscriptText
import com.obes.app.domain.academic.*
import java.time.LocalDate
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal fun String.foldExam() = lowercase().replace("i̇", "i").replace('ı','i')
    .replace('ü','u').replace('ö','o').replace('ğ','g').replace('ş','s').replace('ç','c')
    .replace(Regex("[^a-z0-9]+"), " ").trim()

private fun String.key() = foldExam().replace(" ", "")
private val dayPattern = Regex("""\b(\d{1,2})[./-](\d{1,2})[./-](\d{4})\b""")
private val clockPattern = Regex("""\b([01]?\d|2[0-3])[:.]([0-5]\d)\b""")
private val coursePattern = Regex("""\b[A-Za-zÇĞİÖŞÜçğıöşü]{2,8}[- ]?\d{3,4}[A-Za-z]?\b""")

private fun day(value: String): LocalDate? {
    val number = value.toDoubleOrNull()
    if (number != null && number in 35000.0..70000.0) return LocalDate.of(1899,12,30).plusDays(number.toLong())
    val (_, d, m, y) = dayPattern.find(value)?.groupValues ?: return null
    return runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }.getOrNull()
}

private fun minutes(value: String): Int? {
    val number = value.toDoubleOrNull()
    if (number != null && number >= 0 && number < 1) return (number * 1440).roundToInt().takeIf { it < 1440 }
    val (_, h, m) = clockPattern.find(value)?.groupValues ?: return null
    return h.toInt() * 60 + m.toInt()
}

internal class CalendarTable(private val period: AcademicPeriod, private val courses: List<Course>) {
    var recognized = false
        private set
    var ambiguous = false
        private set

    fun parse(rows: List<List<String>>, kind: String): List<ScheduledExam> {
        // Some timetables put the dates across the top, with one row per start time.
        if (rows.any { it.firstOrNull()?.key() == "saat" && it.drop(1).any { cell -> day(cell) != null } }) {
            var dates = emptyList<String>()
            val flat = mutableListOf(listOf("Kod", "Ders Adı", "Tarih", "Saat", "Derslik"))
            for (row in rows) {
                val first = row.firstOrNull() ?: continue
                if (first.key() == "saat") {
                    dates = row
                } else if (minutes(first) != null) {
                    for (index in 1 until minOf(dates.size, row.size)) {
                        val value = row[index]
                        val code = coursePattern.find(value)?.value ?: continue
                        flat += listOf(code, value.substringBefore("Derslik:"), dates[index], first,
                            value.substringAfter("Derslik:", "").trim())
                    }
                }
            }
            return parse(flat, kind)
        }
        var header = emptyList<String>()
        return rows.mapNotNull { row ->
            val labels = row.map { it.key() }
            if (labels.any { it == "tarih" || it.endsWith("tarihi") } && labels.any { "ders" in it || "kod" in it }) {
                header = labels
                return@mapNotNull null
            }
            fun field(vararg names: String) = row.getOrNull(header.indexOfFirst { label ->
                names.any { label.contains(it) }
            })?.trim().orEmpty()
            val line = row.joinToString(" ")
            val rawDate = field("tarih").ifEmpty { line }
            val date = day(rawDate) ?: return@mapNotNull null
            val year = period.yearStart ?: return@mapNotNull null
            val month = (date.year - year) * 12 + date.monthValue
            if (month !in when (period.season) {
                1 -> 9..14
                2 -> 14..19
                3 -> 19..21
                else -> IntRange.EMPTY
            }) return@mapNotNull null
            val time = minutes(if (header.isEmpty()) line.replace(dayPattern, "") else field("saat", "baslangic"))
            val name = field("dersinadi", "dersadi", "dersismi").ifEmpty {
                row.getOrNull(header.indexOf("ders")).orEmpty()
            }
            val code = field("kod").ifEmpty {
                coursePattern.find(if (header.isEmpty()) line else name)?.value.orEmpty()
            }
            val section = field("sube", "grup").key().trimStart('0')
            if (code.isEmpty() && name.isEmpty()) return@mapNotNull null
            recognized = true
            val keys = code.split(Regex("""[/,+]|(?<=\d)[-–](?=\p{L})""")).map { it.key() }
            val candidates = courses.filter {
                (if (code.isNotBlank()) it.id.code.key() in keys else it.name.key() == name.key()) &&
                    (section.isEmpty() || section == it.id.section.key().trimStart('0'))
            }
            if (candidates.size > 1) ambiguous = true
            val course = candidates.singleOrNull() ?: return@mapNotNull null
            val type = field("sinavtip", "sinavtur")
            if (type.foldExam() in setOf("odev", "proje")) return@mapNotNull null
            val times = clockPattern.findAll(field("saat", "baslangic")).mapNotNull { minutes(it.value) }.toList()
            val interval = if (times.size == 2) times.last() - times.first() else null
            val lab = Regex("""\blab(oratuvar|oratuar)?\w*\b""").containsMatchIn("$name $type".foldExam())
            ScheduledExam(course.id.code, course.name, if (lab) "$kind · Lab" else kind,
                date.toEpochDay(), time, field("derslik", "salon", "yer", "oda").takeIf { it.isNotBlank() },
                (field("sure").takeWhile(Char::isDigit).toIntOrNull() ?: interval)?.takeIf { it in 1..720 }, section = course.id.section)
        }
    }
}

internal fun workbook(bytes: ByteArray): List<List<List<String>>> {
    val parts = mutableMapOf<String, ByteArray>()
    var remaining = 8 * 1024 * 1024
    ZipInputStream(bytes.inputStream()).use { zip ->
        repeat(128) {
            val entry = zip.nextEntry ?: return@use
            val data = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = zip.read(buffer)
                if (n < 0) break
                remaining -= n
                require(remaining >= 0)
                data.write(buffer, 0, n)
            }
            if (entry.name == "xl/sharedStrings.xml" || entry.name.matches(Regex("""xl/worksheets/sheet\d+\.xml""")))
                parts[entry.name] = data.toByteArray()
        }
        error("Too many workbook parts")
    }
    fun xml(data: ByteArray) = Jsoup.parse(data.toString(Charsets.UTF_8), "", Parser.xmlParser())
    val strings = parts.remove("xl/sharedStrings.xml")?.let { xml(it).getElementsByTag("si").map { it.text() } }.orEmpty()
    return parts.values.map { sheet ->
        xml(sheet).getElementsByTag("row").map { row ->
            val cells = mutableListOf<String>()
            for (cell in row.getElementsByTag("c")) {
                val col = cell.attr("r").takeWhile(Char::isLetter).fold(0) { i, c -> i * 26 + (c - 'A') + 1 }
                if (col !in 1..80) continue
                while (cells.size < col) cells.add("")
                val value = cell.getElementsByTag("v").text()
                cells[col - 1] = when (cell.attr("t")) {
                    "s" -> strings[value.toInt()]
                    "inlineStr" -> cell.getElementsByTag("t").text()
                    else -> value
                }
            }
            cells
        }
    }
}

// In a timetable a date cell can be centred vertically across a whole day's exams.
// Only fill it within an increasing run of times containing exactly one date.
private fun mergedDates(rows: List<List<TranscriptText>>): Map<Int, String> {
    val result = mutableMapOf<Int, String>()
    val timed = rows.mapIndexedNotNull { index, row ->
        val clock = row.filter { clockPattern.matches(it.text) }.minByOrNull { it.left }
            ?: return@mapIndexedNotNull null
        index to (minutes(clock.text) ?: return@mapIndexedNotNull null)
    }
    val starts = timed.filterIndexed { i, entry -> i == 0 || entry.second <= timed[i - 1].second }
        .map { it.first }
    for ((i, start) in starts.withIndex()) {
        val end = starts.getOrNull(i + 1) ?: rows.size
        val dates = rows.subList(start, end).flatten().filter { dayPattern.matches(it.text) }
        val date = dates.singleOrNull() ?: continue
        val clocks = rows.subList(start, end).flatten().filter { clockPattern.matches(it.text) }
        if (clocks.any { it.left <= date.right }) continue
        for (index in start until end) result[index] = date.text
    }
    return result
}

internal fun pdfRows(page: List<TranscriptText>, names: Set<String> = emptySet(), allowMerged: Boolean = false): List<List<String>> {
    val rows = mutableListOf<MutableList<TranscriptText>>()
    val dates = page.filter { dayPattern.matches(it.text) }
    val words = page.distinctBy { Triple(it.text, it.left, it.top) }.filterNot { word ->
        clockPattern.matches(word.text) && dates.any { date ->
            kotlin.math.abs(date.midY - word.midY) < 4 && word.left >= date.left - 1 && word.right <= date.right + 1
        }
    }
    for (word in words.sortedBy { it.midY }) {
        if (rows.isEmpty() || word.midY - rows.last().first().midY > 4f) rows.add(mutableListOf())
        rows.last().add(word)
    }
    val sectionColumn = page.firstOrNull { it.text.foldExam() == "sube" }
    val merged = if (allowMerged) mergedDates(rows) else emptyMap()
    return buildList {
        add(listOf("Kod", "Tarih", "Saat", "Şube", "Dersin Adı"))
        for ((index, row) in rows.withIndex()) {
            if (row.any { it.text.foldExam() == "odev" }) continue
            val codes = row.filter { coursePattern.matches(it.text) }.distinctBy { it.text.key() }
            val date = row.singleOrNull { dayPattern.matches(it.text) }?.text ?: merged[index] ?: continue
            val time = row.filter { clockPattern.matches(it.text) }.minByOrNull { it.left }
            if (time == null && row.none { dayPattern.matches(it.text) }) continue
            val section = if (sectionColumn == null) null else {
                val column = sectionColumn
                val cells = row.filter { it.left >= column.left - 4 && it.right <= column.right + 4 &&
                    it.text.matches(Regex("""[A-Z]|\d{1,2}""")) }
                if (cells.size > 1) continue
                cells.singleOrNull()?.text
            }
            val lab = row.firstOrNull { it.text.foldExam().startsWith("lab") }?.text.orEmpty()
            if (codes.isNotEmpty()) {
                for (code in codes) add(listOf(code.text, date, time?.text.orEmpty(), section.orEmpty(), lab))
            } else {
                for (name in row.filter { it.text in names }) {
                    add(listOf("", date, time?.text.orEmpty(), section.orEmpty(), name.text))
                }
            }
        }
    }
}
