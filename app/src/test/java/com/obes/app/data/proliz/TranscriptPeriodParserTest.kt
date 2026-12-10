package com.obes.app.data.proliz

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TranscriptPeriodParserTest {
    private val terms = mapOf("20231" to "Güz", "20232" to "Bahar", "20241" to "Güz")

    @Test
    fun `side by side semester summaries use the term value and exclude GANO and unnamed rows`() {
        val page = listOf(
            text("Yarıyıl", 70, 110),
            text("GANO", 270, 98),
            text("3,99", 250, 110),
            text("2023-2024 Güz", 45, 140),
            text("2023–2024 Bahar", 300, 140),
            text("Yarıyıl", 70, 300),
            text("Yarıyıl", 325, 300),
            text("GANO", 270, 288),
            text("GANO", 525, 288),
            text("3,42", 250, 300),
            text("3.67", 505, 300),
            text("3,53", 273, 311),
            text("3,55", 528, 311),
        )

        assertEquals(mapOf("20231" to 3.42, "20232" to 3.67), parseTranscriptTermAverages(listOf(page), terms))
    }

    @Test
    fun `conflicting summaries and missing term values are omitted`() {
        fun page(value: String) = listOf(
            text("2023-2024 Güz", 45, 140),
            text("Yarıyıl", 70, 300),
            text("GANO", 270, 288),
            text(value, 250, 300),
            text("3,53", 273, 311),
        )

        assertEquals(emptyMap<String, Double>(), parseTranscriptTermAverages(listOf(page("3,99"), page("2,00")), terms))
        assertEquals(emptyMap<String, Double>(), parseTranscriptTermAverages(listOf(page("—")), terms))
        assertEquals(mapOf("20231" to 0.0), parseTranscriptTermAverages(listOf(page("0,00")), terms))
    }

    private fun text(value: String, x: Int, y: Int) = TranscriptText(value, x.toFloat(), y.toFloat(), x + 13f, y + 6f)
}
