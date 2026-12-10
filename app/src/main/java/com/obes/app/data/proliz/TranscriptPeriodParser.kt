package com.obes.app.data.proliz

import com.obes.app.domain.academic.AcademicPeriod
import kotlin.math.abs

internal val transcriptPeriodTitle = Regex(
    """[12]\d{3}\s*[-‐‑–—/]\s*[12]\d{3}\s+(?:Güz|Bahar|Yaz)""",
    RegexOption.IGNORE_CASE,
)
internal val transcriptGpaValue = Regex("""(?<![\d.,])[0-4][.,]\d{2}(?![\d.,])""")
internal val transcriptFields = Regex("""\b(?:GANO|Yarıyıl)\b""", RegexOption.IGNORE_CASE)

internal class TranscriptText(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val midY: Float get() = (top + bottom) / 2
}

internal fun parseTranscriptTermAverages(
    pages: List<List<TranscriptText>>,
    termLabels: Map<String, String>,
): Map<String, Double> {
    val averages = mutableMapOf<Pair<Int?, Int>, MutableSet<Double>>()
    for (page in pages) {
        val titles = page.filter { transcriptPeriodTitle.matches(it.text) }
        val gpaColumns = page.filter { it.text.equals("GANO", ignoreCase = true) }
        val values = page.filter { transcriptGpaValue.matches(it.text) }
        for (row in page.filter { it.text.equals("Yarıyıl", ignoreCase = true) }) {
            val lineHeight = row.bottom - row.top
            // Each summary belongs to the closest heading above it in the same semester column.
            val title = titles.filter { it.bottom < row.top && abs(it.left - row.left) <= 8 * lineHeight }
                .maxByOrNull(TranscriptText::top) ?: continue
            val nextColumn = titles.filter { it.left > row.left && abs(it.midY - title.midY) <= lineHeight }
                .minOfOrNull(TranscriptText::left) ?: Float.POSITIVE_INFINITY
            val gano = gpaColumns.singleOrNull {
                it.left in row.right..<nextColumn && row.midY - it.midY in lineHeight..(3 * lineHeight)
            } ?: continue
            // The last numeric cell before GANO on the Yarıyıl row is the term GPA (YANO).
            val dno = values.filter {
                it.left > row.right && gano.left - it.right in 0f..(5 * lineHeight) &&
                    abs(it.midY - row.midY) <= lineHeight / 2
            }.maxByOrNull(TranscriptText::right)?.text?.replace(',', '.')?.toDoubleOrNull() ?: continue
            if (dno !in 0.0..4.0) continue
            val period = AcademicPeriod.parse("", title.text)
            if (period.yearStart != null && period.season != 0) {
                averages.getOrPut(period.yearStart to period.season, ::mutableSetOf).add(dno)
            }
        }
    }
    return termLabels.mapNotNull { (key, label) ->
        val period = AcademicPeriod.parse(key, label)
        averages[period.yearStart to period.season]?.singleOrNull()?.let { key to it }
    }.toMap()
}
