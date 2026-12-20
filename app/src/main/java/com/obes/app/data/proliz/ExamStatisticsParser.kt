package com.obes.app.data.proliz

import com.obes.app.data.remote.WebFormsAction
import com.obes.app.data.remote.webFormsAction
import com.obes.app.domain.academic.PublishedExam
import com.obes.app.domain.academic.ExamPostBack
import com.obes.app.domain.profile.ObsExamStatistics
import java.util.Locale
import org.jsoup.nodes.Element

internal class ExamStatisticsParser(private val rules: ObsExamStatistics?) {
    private val courseTargetPattern = rules?.coursePostBackTargetPattern?.let(::Regex)
    private val sectionTypes = rules?.detailSectionTypes.orEmpty().mapValues { Regex(it.value, RegexOption.IGNORE_CASE) }
    private val labels = rules?.averageLabels.orEmpty().sortedByDescending(String::length)
    private val labeledValue = labels.takeIf { it.isNotEmpty() }?.let { names ->
        val alternatives = names.joinToString("|", transform = Regex::escape)
        Regex("""(?:^|[^\p{L}\d])(?:$alternatives)\s*[:=]\s*($number)(?![\p{L}\d.,]|\s+[.,\d])""",
            RegexOption.IGNORE_CASE)
    }

    fun exams(row: Element, examSelector: String, headers: List<AverageColumn>): List<ParsedExam> {
        val examElements = row.select(examSelector)
        val parsedEntries = examElements.mapNotNull { element -> exam(element)?.let { element to it } }
        val entries = parsedEntries.map { it.second }
        val coursePostBack = rules?.coursePostBackSelector?.let { selector ->
            row.select(selector).mapNotNull { webFormsAction(it.attr("href")) as? WebFormsAction.PostBack }
                .filter { courseTargetPattern?.matches(it.target) != false }
                .distinct().singleOrNull()
        }
        val persisted = coursePostBack?.takeIf { it.argument.isEmpty() && courseTargetPattern?.matches(it.target) == true }
            ?.let { ExamPostBack(it.target, it.argument) }
        val rowAction = if (entries.isEmpty()) null else action(row, excluded = examElements)
        val singleExamAverage = if (rules != null && parsedEntries.size == 1) {
            val entry = parsedEntries.single().first
            val cell = generateSequence(entry) { it.parent() }.firstOrNull { it.parent() === row }
            val rowAverage = if (rules.inlineAverageSelector?.let { row.`is`(it) } == true) averageAttributes(row) else null
            cell?.let { average(it, bare = false) } ?: rowAverage
        } else null
        return entries.groupBy { it.exam.id }.values.mapNotNull { matches ->
            val parsed = matches.singleOrNull() ?: return@mapNotNull null
            val columnAverage = headers.firstNotNullOfOrNull { (column, label) ->
                if (label == parsed.exam.id || (label == null && entries.size == 1)) {
                    row.childOrNull(column)?.let { average(it, bare = true) }
                } else null
            }
            val trigger = coursePostBack ?: parsed.action ?: rowAction
            ParsedExam(parsed.exam.copy(
                classAverage = parsed.exam.classAverage ?: columnAverage ?: singleExamAverage,
                hasDetail = trigger != null,
                postBack = persisted,
            ), trigger, (coursePostBack == null && parsed.action != null) || entries.size == 1)
        }
    }

    fun columns(table: Element, courseAverageSelector: String?): List<AverageColumn> =
        rules?.averageHeaderSelector?.let(table::select).orEmpty().mapNotNull { header ->
            val name = header.text().clean()
            val column = header.elementSiblingIndex()
            val row = header.parent()
            if (row == null || row.children().any { it.hasAttr("colspan") || it.hasAttr("rowspan") }) {
                return@mapNotNull null
            }
            val match = labels.firstOrNull { label ->
                name.equals(label, true) || name.endsWith(" $label", true) || name.startsWith("$label ", true)
            } ?: return@mapNotNull null
            if (name.equals(match, true)) {
                // The original grades table also has a course-wide "Ort" column.
                if (courseAverageSelector != null && table.select(courseAverageSelector)
                    .any { it.elementSiblingIndex() == column }
                ) return@mapNotNull null
                AverageColumn(column, null)
            } else {
                val label = if (name.endsWith(" $match", true)) name.dropLast(match.length) else name.drop(match.length)
                AverageColumn(column, examId(label.trim(' ', '-', '–', ':', '|')))
            }
        }

    fun detail(document: Element, examId: String, examScoped: Boolean): DetailAverage? {
        val config = rules ?: return null
        val tableAverages = summaryAverages(document, examId, config)
        if (tableAverages.isNotEmpty()) return tableAverages.distinct().singleOrNull()?.let { DetailAverage(it) }

        val scopes = config.detailExamSelector?.let(document::select).orEmpty()
        val matching = scopes.filter { scope ->
            val label = config.detailExamLabelSelector?.let(scope::selectFirst)?.text()
            val id = config.examIdAttribute?.let(scope::attr)?.takeIf(String::isNotBlank)
            id == examId || label?.let { sameExam(examId(it), examId) } == true ||
                id?.let { sameExam(examId(it), examId) } == true
        }
        val scope = if (matching.isNotEmpty()) matching.singleOrNull()
            else document.takeIf { examScoped && scopes.isEmpty() }
        if (scope == null && scopes.isNotEmpty()) return null
        val publishedAverage = scope?.let(::detailAverage)
        return publishedAverage?.let { DetailAverage(it) }
            ?: participantAverage(scope ?: document, examId, scope != null, config)?.let { DetailAverage(it, computed = true) }
    }

    // Only statistics use these keys. The grade list and Room keep the original exam id.
    private data class SectionKey(val type: String, val ordinal: Int?, val excused: Boolean)

    private fun sectionKey(label: String): SectionKey? {
        val title = label.clean().substringBefore('(').substringBefore("İlan Edildi").trim()
        val mazeret = sectionTypes[PublishedExam.EXCUSED_MAKEUP]
        val base = mazeret?.replace(title, " ")?.clean() ?: title
        val excused = base != title
        val ordinal = ordinalPattern.find(base)?.value?.toIntOrNull()
        val type = sectionTypes.keys.firstOrNull { it == base }
            ?: sectionTypes.filter { (key, pattern) ->
                key != PublishedExam.EXCUSED_MAKEUP && pattern.containsMatchIn(base)
            }.keys.singleOrNull()
            ?: if (excused) PublishedExam.EXCUSED_MAKEUP else return null
        return SectionKey(type, ordinal, excused)
    }

    private fun sameExam(first: String, second: String): Boolean {
        if (first == second) return true
        val key = sectionKey(first) ?: return false
        return key == sectionKey(second)
    }

    private data class SectionCell(val number: Double?, val empty: Boolean)
    data class SectionResult(val average: DetailAverage?, val availableTypes: Int, val unpublished: Boolean)

    fun sectionResult(document: Element, requested: String): SectionResult? {
        val config = rules ?: return null
        val averageSelector = config.detailKeyValueAverageSelector ?: return null
        val values = mutableMapOf<SectionKey, MutableList<SectionCell>>()
        for (table in config.detailSummaryTableSelector?.let(document::select).orEmpty()) {
            var current: SectionKey? = null
            for (row in tableRows(table, allowSpans = true)) {
                val label = row.childOrNull(0) ?: continue
                if (row.childrenSize() > 2 || label.selectFirst("table") != null) continue
                val value = row.childOrNull(1)
                if (label.`is`(averageSelector)) {
                    val key = current ?: continue
                    if (value != null && value.selectFirst("table") == null) {
                        val number = average(value, bare = true)
                        values.getValue(key).add(SectionCell(number, number == null && value.text().clean() in emptyMarkers))
                    }
                } else if (value == null || value.text().isBlank()) {
                    current = sectionKey(label.text())
                    // Count the heading even when OBS omitted its entire average row.
                    current?.let { values.getOrPut(it) { mutableListOf() } }
                }
            }
        }
        if (values.values.all { it.isEmpty() }) return null
        val target = sectionKey(requested)
        // An unnumbered label may refer to one numbered section, never to one of several.
        val key = if (target in values.keys) target else values.keys.singleOrNull { candidate ->
            target != null && target.excused == candidate.excused &&
                (target.type == candidate.type || target.type == PublishedExam.EXCUSED_MAKEUP) &&
                (target.ordinal == null || target.ordinal == candidate.ordinal)
        }
        val cells = values[key].orEmpty()
        val average = cells.mapNotNull { it.number }.distinct().singleOrNull()
        val unpublished = cells.isNotEmpty() && cells.all { it.empty }
        val available = values.values.count { group -> group.any { it.number != null } }
        return SectionResult(average?.let { DetailAverage(it) }, available, unpublished)
    }

    private fun summaryAverages(document: Element, exam: String, config: ObsExamStatistics): List<Double> {
        val examHeader = config.detailSummaryExamHeaderSelector ?: return emptyList()
        val averageHeader = config.detailSummaryAverageHeaderSelector ?: return emptyList()
        return config.detailSummaryTableSelector?.let(document::select).orEmpty().flatMap { table ->
            val rows = tableRows(table)
            val header = rows.firstOrNull { row -> row.column(examHeader) != null && row.column(averageHeader) != null }
            if (header == null) return@flatMap rows.mapNotNull { row ->
                val label = row.childOrNull(0)?.text() ?: return@mapNotNull null
                val summary = summaryExamId(label)
                if (row.childrenSize() == 2 && examId(label) != summary && sameExam(summary, exam)) {
                    row.childOrNull(1)?.let { average(it, bare = true) }
                } else null
            }
            val examColumn = checkNotNull(header.column(examHeader))
            val averageColumn = checkNotNull(header.column(averageHeader))
            rows.dropWhile { it !== header }.drop(1).mapNotNull { row ->
                val label = row.childOrNull(examColumn)?.text()?.let(::summaryExamId)
                row.childOrNull(averageColumn)?.takeIf { label != null && sameExam(label, exam) }?.let { average(it, bare = true) }
            }
        }
    }

    private fun participantAverage(document: Element, exam: String, examScoped: Boolean, config: ObsExamStatistics): Double? {
        val tables = config.detailParticipantTableSelector?.let(document::select).orEmpty()
        val averages = tables.mapNotNull { table ->
            val rows = tableRows(table)
            val header = rows.firstNotNullOfOrNull { row ->
                val namedColumn = row.children().filter { it.normalName() == "th" }
                    .singleOrNull { sameExam(summaryExamId(it.text()), exam) }?.elementSiblingIndex()
                val scoreColumn = config.detailParticipantScoreHeaderSelector?.takeIf { examScoped }?.let { row.column(it) }
                (namedColumn ?: scoreColumn)?.let { row to it }
            } ?: return@mapNotNull null
            val (headerRow, scoreColumn) = header
            val frequencyColumn = config.detailFrequencyHeaderSelector?.let { headerRow.column(it) }
            var total = 0.0
            var count = 0L
            for (row in rows.dropWhile { it !== headerRow }.drop(1)) {
                val isSummary = config.detailSummaryAverageHeaderSelector?.let { row.column(it) } != null
                if (isSummary || row.childrenSize() != headerRow.childrenSize()) continue
                val score = row.childOrNull(scoreColumn)?.text()?.examNumber() ?: continue
                val frequency = if (frequencyColumn == null) 1 else
                    row.childOrNull(frequencyColumn)?.text()?.clean()?.toIntOrNull()?.takeIf { it > 0 } ?: continue
                total += score * frequency
                count += frequency
            }
            count.takeIf { it > 0 }?.let { total / it }
        }
        return averages.singleOrNull()
    }

    private fun tableRows(table: Element, allowSpans: Boolean = false): List<Element> =
        table.children().flatMap { child ->
            when (child.normalName()) {
                "thead", "tbody" -> child.children().toList()
                "tr" -> listOf(child)
                else -> emptyList()
            }
        }.filter { row -> row.normalName() == "tr" && (allowSpans || row.children().none { it.hasAttr("colspan") || it.hasAttr("rowspan") }) }

    private fun Element.column(selector: String): Int? =
        children().singleOrNull { it.`is`(selector) }?.elementSiblingIndex()

    private fun summaryExamId(label: String): String {
        val text = label.clean().trimEnd(':').trim()
        val suffix = labels.firstOrNull { text.endsWith(" $it", ignoreCase = true) }
        return examId(if (suffix == null) text else text.dropLast(suffix.length).trim(' ', '-', ':'))
    }

    fun detailContainers(document: Element): List<Element> =
        rules?.detailContainerSelector?.let(document::select).orEmpty()

    private fun exam(entry: Element): ParsedExam? {
        val text = entry.text().clean()
        val heading = text.substringBefore(':').trim()
        val title = heading.replace(weight, "").trim()
        if (title.isEmpty() || title.none(Char::isLetter) || labels.any { title.equals(it, true) }) return null
        val id = examId(title, rules?.examIdAttribute?.let(entry::attr))
        val score = scoreAtStart.find(text.substringAfter(':', ""))?.groupValues?.get(1)?.examNumber()
        val weightPercent = rules?.weightAttribute?.let(entry::attr)?.examNumber()
            ?: weight.find(heading)?.groupValues?.get(1)?.examNumber()
        val average = if (rules == null) null else average(entry, bare = false)
        val trigger = action(entry)
        if (':' !in text && score == null && weightPercent == null && average == null && trigger == null) return null
        return ParsedExam(PublishedExam(id, examLabel(id, title), score, weightPercent, average), trigger, true)
    }

    private fun detailAverage(scope: Element): Double? {
        val selected = rules?.detailAverageSelector?.let(scope::select).orEmpty()
        val values = selected.mapNotNull { average(it, bare = true) }.distinct()
        return if (values.isEmpty()) labeledAverage(scope.text()) else values.singleOrNull()
    }

    private fun average(scope: Element, bare: Boolean): Double? {
        val candidates = rules?.inlineAverageSelector?.let(scope::select).orEmpty()
        for (node in candidates) {
            averageAttributes(node)?.let { return it }
            if (node !== scope) {
                val parsed = labeledAverage(node.text()) ?: rules?.detailAverageSelector
                    ?.takeIf { node.`is`(it) }?.let { node.text().examNumber() }
                if (parsed != null) return parsed
            }
        }
        return labeledAverage(scope.text()) ?: scope.text().takeIf { bare }?.examNumber()
    }

    private fun averageAttributes(node: Element): Double? =
        rules?.inlineAverageAttributes.orEmpty().firstNotNullOfOrNull { attribute ->
            val value = node.attr(attribute)
            labeledAverage(value) ?: value.examNumber()
        }

    private fun labeledAverage(text: String): Double? =
        labeledValue?.findAll(text.clean())?.mapNotNull { it.groupValues[1].examNumber() }?.distinct()?.singleOrNull()

    private fun action(scope: Element, excluded: List<Element> = emptyList()): WebFormsAction? {
        val config = rules ?: return null
        val actions = config.detailTriggerSelector?.let(scope::select).orEmpty()
            .filter { trigger -> excluded.none { it === trigger || it in trigger.parents() } }
            .mapNotNull { trigger -> config.detailTriggerAttributes.firstNotNullOfOrNull { webFormsAction(trigger.attr(it)) } }
        return actions.distinct().singleOrNull()
    }

    data class AverageColumn(val column: Int, val examId: String?)
    data class DetailAverage(val value: Double, val computed: Boolean = false)
    data class ParsedExam(val exam: PublishedExam, val action: WebFormsAction?, val examScoped: Boolean)

    private companion object {
        const val number = """[+-]?\d(?:[ \d]*\d)?(?:\s*[.,]\s*\d(?:[ \d]*\d)?)?"""
        val locale = Locale.forLanguageTag("tr-TR")
        val scoreAtStart = Regex("""^\s*($number)(?![\p{L}\d.,]|\s+[.,\d])""")
        val weight = Regex("""\s*\(\s*%?\s*($number)\s*%?\s*\)\s*$""")
        val whitespace = Regex("""[\s\p{Z}]+""")
        val ordinalPattern = Regex("""\b\d{1,2}\b""")
        val emptyMarkers = setOf("", "-", "—", "–")
        val normalizedNumber = Regex("""[+-]?\d+(?:\.\d+)?""")

        fun String.clean(): String = replace(whitespace, " ").trim()
        fun String.examNumber(): Double? =
            replace(whitespace, "").replace(',', '.').takeIf(normalizedNumber::matches)
                ?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 }

        fun examId(label: String, explicitId: String? = null): String = when (val key = label.clean().trimEnd('.').lowercase(locale)) {
            "vize", "ara sınav", "arasınav", "ara sınavı", "arasınavı" -> PublishedExam.MIDTERM
            "final", "final sınavı", "yarıyıl sonu" -> PublishedExam.FINAL
            "büt", "bütünleme", "bütünleme sınavı" -> PublishedExam.MAKEUP
            "mazeret", "mazeret sınavı" -> PublishedExam.EXCUSED_MAKEUP
            else -> explicitId?.trim()?.takeIf(String::isNotEmpty) ?: key
        }

        fun examLabel(id: String, label: String): String = when (id) {
            PublishedExam.MIDTERM -> "Vize"
            PublishedExam.FINAL -> "Final"
            PublishedExam.MAKEUP -> "Bütünleme"
            PublishedExam.EXCUSED_MAKEUP -> "Mazeret"
            else -> label
        }

        fun Element.childOrNull(index: Int): Element? = children().getOrNull(index)
    }
}
