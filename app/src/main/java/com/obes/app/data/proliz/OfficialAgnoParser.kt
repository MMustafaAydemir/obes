package com.obes.app.data.proliz

import com.obes.app.domain.academic.AcademicPeriod
import com.obes.app.domain.profile.ObsPage
import org.jsoup.Jsoup

internal fun parseOfficialAgno(html: String, page: ObsPage): Double? {
    val doc = Jsoup.parse(html)
    val selectors = page.selectors
    val summary = doc.select(selectors.getValue("summaryValue")).mapNotNull { agnoNumber(it.text()) }.distinct()
    if (summary.isNotEmpty()) return summary.singleOrNull()

    val values = doc.select(selectors.getValue("summaryTable")).mapNotNull { table ->
        val rows = table.select("> tr, > :is(thead,tbody,tfoot) > tr")
        val headings = selectors.getValue("agnoHeader")
        val headerIndex = rows.indexOfFirst { row -> row.children().any { it.`is`(headings) } }
        val header = rows.getOrNull(headerIndex) ?: return@mapNotNull null
        val agnoIndex = header.children().withIndex().singleOrNull { it.value.`is`(headings) }?.index
            ?: return@mapNotNull null
        val termIndex = header.children().indexOfFirst { it.`is`(selectors.getValue("termHeader")) }
            .takeIf { it >= 0 } ?: 0
        val terms = rows.drop(headerIndex + 1).mapNotNull term@{ row ->
            val cells = row.children()
            val term = cells.getOrNull(termIndex)?.text() ?: return@term null
            val period = AcademicPeriod.parse("", term)
            val average = cells.getOrNull(agnoIndex)?.text()?.let(::agnoNumber) ?: return@term null
            if (period.season == 0) return@term null
            period to average
        }
        if (terms.any { it.first.yearStart == null }) {
            // Some Proliz tables publish the semester name and omit the year.
            return@mapNotNull when (page.agnoRowsOldestFirst) {
                true -> terms.lastOrNull()?.second
                false -> terms.firstOrNull()?.second
                null -> null
            }
        }
        val newest = terms.maxWithOrNull(compareBy(AcademicPeriod.chronological) { it.first })?.first
        terms.filter { it.first == newest }.map { it.second }.distinct().singleOrNull()
    }
    return values.distinct().singleOrNull()
}

private val agnoValue = Regex("""(?iu)^(?:(?:AGNO|GANO|GNO|(?:Ağırlıklı )?Genel(?: Not)? Ortalama(?:s[ıi])?)\s*[:=]?\s*)?([0-4](?:[.,]\d{1,3})?)$""")

private fun agnoNumber(text: String): Double? = agnoValue.matchEntire(text.trim())
    ?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in 0.0..4.0 }
