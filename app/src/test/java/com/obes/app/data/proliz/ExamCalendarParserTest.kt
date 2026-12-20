package com.obes.app.data.proliz

import com.obes.app.data.fixture
import com.obes.app.data.samsunProfile
import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ExamCalendarParserTest {
    private val html = fixture("sinav_takvimi")
    private val parser = ExamCalendarParser(samsunProfile().pages.getValue("demoCalendar"))

    @Test
    fun `multiple assessments and missing time or room retain their independent values`() {
        val result = parser.parse(html)
        assertEquals("20261", result.term.key)
        assertEquals(4, result.items.size)
        assertEquals(2, result.items.count { it.code == "DEMO101" })
        assertEquals(LocalDate.of(2027, 1, 11), result.items[1].date)
        assertEquals(LocalTime.of(14, 30), result.items[1].time)
        assertEquals("B-112", result.items[1].room)
        assertNull(result.items[2].room)
        assertNull(result.items.last().date)
        val dateOnly = parser.parse(html.replace(" 14:30", "")).items[1]
        assertNotNull(dateOnly.date)
        assertNull(dateOnly.time)
    }

    @Test
    fun `unexpected page or invalid dates never look like an empty calendar`() {
        for (broken in listOf(html.replace("11.01.2027", "31.02.2027"), html.replace("14:30", "25:00"),
            html.replace("Sınav Adı", "Değişti"), "<html></html>")) {
            assertThrows(ProlizFormatException::class.java) { parser.parse(broken) }
        }
        val empty = html.substringBefore("<table") +
            """<table id="grdGenel"><tr><td colspan="9">Kayıt bulunamadı.</td></tr></table>"""
        assertTrue(parser.parse(empty).items.isEmpty())
    }
}
