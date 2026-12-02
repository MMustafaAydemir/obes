package com.obes.app.data.proliz

import com.obes.app.domain.profile.ObsPage
import java.io.IOException
import org.jsoup.nodes.Element

class ProlizFormatException(message: String) : IOException(message)

data class ProlizTerm(val key: String, val label: String)
data class ProlizTermPage<T>(val term: ProlizTerm, val items: List<T>)

internal class ProlizDocument(private val page: ObsPage) {
    fun selector(key: String): String = page.selectors[key]
        ?: throw ProlizFormatException("Missing OBS selector: $key")

    fun required(parent: Element, key: String): Element = parent.selectFirst(selector(key))
        ?: throw ProlizFormatException("Missing OBS element: $key")

    fun term(document: Element): ProlizTerm {
        val option = required(document, "term")
        val key = option.attr("value").takeIf(String::isNotBlank)
            ?: throw ProlizFormatException("Missing OBS term identifier.")
        return ProlizTerm(key, option.text())
    }

    fun text(parent: Element, key: String): String? =
        required(parent, key).text().replace('\u00a0', ' ').trim()
            .takeUnless { it.isEmpty() || it in setOf("-", "--", "—") }

    fun requiredText(parent: Element, key: String): String =
        text(parent, key) ?: throw ProlizFormatException("Missing OBS value: $key")

    fun optionalNumber(parent: Element, key: String): Double? =
        page.selectors[key]?.let(parent::selectFirst)?.text()?.obsNumber()
}

internal fun String.obsNumber(): Double? = trim().replace(',', '.').toDoubleOrNull()
