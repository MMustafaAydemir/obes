package com.obes.app.data.remote

import com.obes.app.domain.academic.AccountSlot
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.util.Locale

internal fun reportExamResponseShape(slot: AccountSlot, html: String) {
    val document = Jsoup.parse(html)
    val body = document.body()
    val text = body.text()
    val scriptText = document.select("script").joinToString(" ") { it.data() }
    val markers = mapOf(
        "average" to "ortalama", "exam" to "sınav", "participant" to "öğrenci",
        "midterm" to "ara\\s*sınav|vize", "final" to "final|yarıyıl sonu", "makeup" to "bütünleme",
        "excused" to "mazeret", "distribution" to "dağılım|frekans", "score" to "puan",
        "denied" to "yetkiniz yok|erişim.{0,15}(?:izin|yetki)|işlem yetki",
        "empty" to "kayıt (?:yok|bulunamadı)|veri (?:yok|bulunamadı)",
    ).filterValues { Regex(it, RegexOption.IGNORE_CASE).containsMatchIn(text) }.keys
    val chart = Regex("highcharts|chart\\s*\\(|google\\.visualization|plotly|apexcharts", RegexOption.IGNORE_CASE)
        .containsMatchIn(scriptText)
    val tables = document.select("table").take(10)
    val layouts = tables.map { table ->
        val rows = table.select("tr").filter { row -> row.closest("table") === table }
        val columns = rows.maxOfOrNull { it.childrenSize() } ?: 0
        "${rows.size}x$columns"
    }
    val selectSizes = document.select("select").take(10).map { it.select("option").size }
    val titleStats = Regex("istatistik", RegexOption.IGNORE_CASE).containsMatchIn(document.title())
    reportExamStatistics("EXAM_AVG_SHAPE slot=${slot.name} tables=${layouts.joinToString(",").ifEmpty { "-" }} " +
        "th=${document.select("th").size} selectSizes=${selectSizes.joinToString(",").ifEmpty { "-" }} " +
        "forms=${document.select("form").size} frames=${document.select("iframe,frame").size} " +
        "scripts=${document.select("script").size} chart=$chart statsTitle=$titleStats " +
        "markers=${markers.joinToString(",").ifEmpty { "-" }}")
    tables.forEachIndexed { index, table ->
        val rows = table.select("tr").filter { it.closest("table") === table }
        val shape = rows.take(6).joinToString("/") { row -> row.children().take(8).joinToString(",", transform = ::cellShape) }
        if (shape.isNotEmpty()) reportExamStatistics("EXAM_AVG_TABLE slot=${slot.name} table=${index + 1} shape=$shape")
        val markers = rows.asSequence().filter { it.childrenSize() == 2 }.mapNotNull { row ->
            val label = row.child(0)
            val labelShape = cellShape(label)
            val value = cellShape(row.child(1))
            if (labelShape.contains("-AVG") || (value == "D-BLANK" && ("-EXAM" in labelShape || '%' in label.text()))) {
                vocabulary(label.text()) + "-" + value
            } else null
        }.take(12).joinToString("/")
        if (markers.isNotEmpty()) reportExamStatistics("EXAM_AVG_KEYS slot=${slot.name} table=${index + 1} shape=$markers")
    }
}

private val vocabularyTokens = Regex("[\\p{L}]+|\\d+(?:[.,]\\d+)?")
private val vocabularyLabels = mapOf(
    "ara" to "ARA", "arasınav" to "ARASINAV", "vize" to "VIZE", "final" to "FINAL", "bütünleme" to "BUT",
    "ödev" to "ODEV", "odev" to "ODEV", "proje" to "PROJE", "quiz" to "QUIZ", "uygulama" to "UYGULAMA",
    "kısa" to "KISA", "laboratuvar" to "LAB", "sunum" to "SUNUM", "ilan" to "ILAN",
    "mazeret" to "MAZERET", "sınav" to "SINAV", "sınavı" to "SINAVI", "sınava" to "SINAVA", "sınavın" to "SINAVIN",
    "giren" to "GIREN", "girenlerin" to "GIRENLERIN", "öğrenci" to "OGRENCI", "öğrencilerin" to "OGRENCILERIN",
    "not" to "NOT", "notu" to "NOTU", "ortalama" to "ORTALAMA", "ortalaması" to "ORTALAMASI", "ort" to "ORT",
)

private fun vocabulary(text: String): String = vocabularyTokens.findAll(text.lowercase(Locale.forLanguageTag("tr-TR")))
    .take(10).map { token -> if (token.value.first().isDigit()) "N" else vocabularyLabels[token.value] ?: "X" }.joinToString("-")

private val technicalLabels = linkedMapOf(
    "AVG" to Regex("ortalama|\\b(?:s\\.)?ort\\b|aritmetik|\\bmean\\b"),
    "MID" to Regex("ara\\s*s[ıi]nav|vize"), "FINAL" to Regex("final|yarıyıl sonu"),
    "MAKEUP" to Regex("bütünleme|\\bbüt\\b"), "EXCUSED" to Regex("mazeret"),
    "EXAM" to Regex("s[ıi]nav|değerlendirme"), "SCORE" to Regex("puan|notu"),
    "COUNT" to Regex("sayı|sayısı|kişi|frekans|adet|giren"), "RANGE" to Regex("dağılım|aralık|aralığı"),
    "MIN" to Regex("düşük|minimum|\\bmin\\b"), "MAX" to Regex("yüksek|maksimum|\\bmax\\b"),
    "STD" to Regex("sapma"), "MEDIAN" to Regex("medyan|ortanca"), "CREDIT" to Regex("akts|kredi"),
    "CLASS" to Regex("sınıf|şube"), "DATE" to Regex("tarih"), "COURSE" to Regex("ders"),
    "STATUS" to Regex("durum|koşul"), "LETTER" to Regex("harf"), "PERCENT" to Regex("yüzde|oran"),
    "OTHER" to Regex("diğer"),
)

private fun cellShape(cell: Element): String {
    val label = cell.text().trim().lowercase(Locale.forLanguageTag("tr-TR"))
    val type = when {
        cell.selectFirst("table") != null -> "TABLE"
        label.isBlank() -> "BLANK"
        label.matches(Regex("[+-]?\\d+(?:[.,]\\d+)?%?")) -> "NUMBER"
        label.matches(Regex("[0-9]+\\s*[-–]\\s*[0-9]+")) -> "BIN"
        else -> technicalLabels.filterValues { it.containsMatchIn(label) }.keys.joinToString("-").ifEmpty { "TEXT" }
    }
    val tag = if (cell.normalName() == "th") "H" else "D"
    return "$tag-$type"
}
