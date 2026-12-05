package com.obes.app.domain.academic

private val yearRange = Regex("""\b([12]\d{3})\s*[-‐‑–—/]\s*([12]\d{3})\b""")
private val singleYear = Regex("""\b[12]\d{3}\b""")
private val encodedTerm = Regex("""([12]\d{3})([123])""")
private val termSeason = Regex("""\b(güz|guz|bahar|yaz)\b""", RegexOption.IGNORE_CASE)

internal data class AcademicPeriod(val key: String, val yearStart: Int?, val season: Int) {
    val academicYear: String? get() = yearStart?.let { "$it-${it + 1}" }
    val fallbackLabel: String get() {
        val year = academicYear ?: return key
        val seasonLabel = when (season) {
            1 -> "Güz"
            2 -> "Bahar"
            3 -> "Yaz"
            else -> return year
        }
        return "$year $seasonLabel"
    }

    companion object {
        val chronological = compareBy<AcademicPeriod>({ it.yearStart }, { it.season }, { it.key.toLongOrNull() }, { it.key })

        fun parse(key: String, label: String): AcademicPeriod {
            val range = yearRange.find(label)?.groupValues?.drop(1)?.map(String::toInt)
            val year = range?.first()?.takeIf { range.last() == it + 1 }
            val encoded = encodedTerm.matchEntire(key)?.groupValues
            val season = when (termSeason.find(label)?.value?.lowercase()) {
                "güz", "guz" -> 1
                "bahar" -> 2
                "yaz" -> 3
                else -> encoded?.get(2)?.toInt() ?: 0
            }
            return AcademicPeriod(key, year ?: encoded?.get(1)?.toInt() ?: singleYear.find(label)?.value?.toInt(), season)
        }
    }
}
