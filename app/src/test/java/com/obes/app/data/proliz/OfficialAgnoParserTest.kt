package com.obes.app.data.proliz

import com.obes.app.data.samsunProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OfficialAgnoParserTest {
    private val page = samsunProfile().pages.getValue("officialAgno")

    @Test
    fun `uses the newest published cumulative value when semesters omit years`() {
        val html = """
            <table id="grdOrtalamasi">
              <tr><th><span>Dönem Adı</span></th><th>Ders Sayısı</th><th>Toplam Kredi</th><th>Toplam AKTS</th>
                  <th>Dönem Ortalaması</th><th><a href="#">Genel Not Ortalaması</a></th></tr>
              <tr><td>Güz</td><td>2</td><td>8</td><td>12</td><td>3,10</td><td>3,10</td></tr>
              <tr><td>Bahar</td><td>3</td><td>9</td><td>16</td><td>3,90</td><td>3,42</td></tr>
              <tr><td>Güz</td><td>0</td><td>0</td><td>0</td><td>0,00</td><td>—</td></tr>
              <tr><td colspan="6">1 2 3</td></tr>
            </table>
        """.trimIndent()
        assertEquals(3.42, parseOfficialAgno(html, page))
        assertNull(parseOfficialAgno(html, page.copy(agnoRowsOldestFirst = null)))
    }
}
