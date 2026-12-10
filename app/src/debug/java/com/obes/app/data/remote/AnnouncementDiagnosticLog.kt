package com.obes.app.data.remote

import android.util.Log
import com.obes.app.BuildConfig
import com.obes.app.data.academic.AnnouncementDiagnostic
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

internal fun reportAnnouncementDiagnostic(diagnostic: AnnouncementDiagnostic) {
    if (!BuildConfig.DEBUG) return
    val slot = "slot=${diagnostic.slot.name}"
    val line = when (diagnostic) {
        is AnnouncementDiagnostic.Start -> "ANNOUNCEMENTS_SYNC_START $slot"
        is AnnouncementDiagnostic.Resolved -> "ANNOUNCEMENTS_MENU_RESOLVED $slot source=${diagnostic.source.name.lowercase(Locale.ROOT)}"
        is AnnouncementDiagnostic.Parsed -> "ANNOUNCEMENTS_PARSED $slot count=${diagnostic.count} withDetailTrigger=${diagnostic.withDetailTrigger}"
        is AnnouncementDiagnostic.CategoryChecked -> "ANNOUNCEMENTS_CATEGORY $slot category=${diagnostic.category.name} status=${diagnostic.status.name} count=${diagnostic.count}"
        is AnnouncementDiagnostic.DetailFetched -> "ANNOUNCEMENTS_DETAIL_FETCHED $slot"
        is AnnouncementDiagnostic.NotFound -> "ANNOUNCEMENTS_NOT_FOUND $slot httpCode=${diagnostic.status} tableCount=${diagnostic.tableCount}"
        is AnnouncementDiagnostic.Failed -> "ANNOUNCEMENTS_SYNC_FAILED $slot code=${diagnostic.code.value}"
        is AnnouncementDiagnostic.Layout -> {
            val document = Jsoup.parse(diagnostic.html)
            val tables = document.select("table").take(12).joinToString(",") { table ->
                val rows = table.select("tr").filter { it.closest("table") === table }
                "${rows.size}x${rows.maxOfOrNull { it.childrenSize() } ?: 0}"
            }
            val markers = document.select("[id*=duyuru],[id*=announcement],[class*=duyuru],[class*=announcement]")
                .groupingBy { it.normalName() }.eachCount()
            val counts = listOf("a", "div", "span", "ul", "li", "table", "section").joinToString(",") { "${markers[it] ?: 0}" }
            val headings = document.select("th,h1,h2,h3,h4").count { node ->
                Regex("duyuru|tarih|başlık", RegexOption.IGNORE_CASE).containsMatchIn(node.text())
            }
            val containers = diagnostic.scopeSelector?.let(document::select).orEmpty()
            val rows = containers.flatMap { it.select(diagnostic.rowSelector) }.distinct().take(6)
            val rowShapes = rows.joinToString(",", transform = ::rowShape).ifEmpty { "-" }
            val emptyShape = rows.asSequence().filter { labelShape(it).contains("empty") }.map { emptyVocabulary(it.text()) }
                .filter(String::isNotBlank).distinct().joinToString(",").ifEmpty { "-" }
            val paragraphs = document.select("article,p,div[role=alert],td,h1,h2,h3,h4")
                .filter { it.children().none { child -> child.isBlock } }.take(16)
                .map(::labelShape).filter { it != "text" && it != "empty" }.distinct().joinToString(",").ifEmpty { "-" }
            "ANNOUNCEMENTS_LAYOUT $slot tables=${tables.ifEmpty { "-" }} markers=$counts headings=$headings " +
                "iframes=${document.select("iframe,frame").size} links=${document.select("a[href]").size} " +
                "containers=${containers.size} rows=$rowShapes headingsShape=$paragraphs emptyShape=$emptyShape"
        }
    }
    Log.w("ObesSync", line)
}

private val knownTags = setOf("tr", "td", "a", "div", "span", "p", "strong", "article", "time", "li", "ul", "button", "h2", "h3", "h4", "br")

private val emptyTokens = Regex("\\p{L}+")
private val emptyWords = mapOf("henüz" to "YET", "şu" to "NOW", "anda" to "NOW", "sistemde" to "SYSTEM",
    "genel" to "GENERAL", "fakülte" to "FACULTY", "bölüm" to "DEPARTMENT", "herhangi" to "ANY", "bir" to "ONE",
    "duyuru" to "NOTICE", "duyurusu" to "NOTICE_OF", "duyuruları" to "NOTICES", "duyurular" to "NOTICES",
    "bulunmamaktadır" to "NONE", "bulunamadı" to "NOT_FOUND", "bulunmuyor" to "NONE", "yok" to "NO", "yoktur" to "NONE",
    "ait" to "FOR", "kayıt" to "RECORD", "mevcut" to "EXISTS", "değil" to "NOT")

private fun emptyVocabulary(text: String): String = emptyTokens.findAll(text.lowercase(Locale.forLanguageTag("tr-TR")))
    .take(12).joinToString("-") { emptyWords[it.value] ?: "X" }

private val knownLabels = mapOf(
    "empty" to Regex("bulunma(?:dı|maktadır|yor)|\\byok\\b|mevcut değil|kayıt yok|no record", RegexOption.IGNORE_CASE),
    "announcement" to Regex("duyuru|announcement", RegexOption.IGNORE_CASE),
    "date" to Regex("\\b\\d{1,2}[./-]\\d{1,2}[./-]\\d{4}\\b|tarih", RegexOption.IGNORE_CASE),
    "title" to Regex("başlık|konu", RegexOption.IGNORE_CASE),
    "scope" to Regex("genel|fakülte|bölüm", RegexOption.IGNORE_CASE),
    "system" to Regex("bilgi sistemi|obs|sistem", RegexOption.IGNORE_CASE),
    "error" to Regex("yetki|erişim|hata|giriş|güvenlik", RegexOption.IGNORE_CASE),
    "detail" to Regex("ayrıntı|detay|içerik", RegexOption.IGNORE_CASE),
)

private fun labelShape(element: Element): String {
    val value = element.text()
    if (value.isBlank()) return "empty"
    return knownLabels.filterValues { it.containsMatchIn(value) }.keys.joinToString("-").ifEmpty { "text" }
}

private fun rowShape(row: Element): String = row.normalName().takeIf { it in knownTags }.orEmpty() + "." +
    row.children().take(8).joinToString(".") { child ->
        val tag = child.normalName().takeIf { it in knownTags } ?: "tag"
        val structure = child.children().take(6).joinToString("-") { it.normalName().takeIf { tag -> tag in knownTags } ?: "tag" }
        val anchors = child.select("a[href]")
        val inline = child.select("[onclick],[data-target],[data-bs-target]").size
        val postbacks = anchors.count { it.attr("href").contains("__doPostBack") }
        val aspx = anchors.count { it.attr("href").contains(".aspx", ignoreCase = true) }
        "$tag-${labelShape(child)}-a${anchors.size}-p$postbacks-u$aspx-c$inline-${structure.ifEmpty { "leaf" }}"
    }
