package com.obes.app.data.remote

import java.net.ProtocolException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class WebFormsAsyncPostBack(val manager: String, val panel: String)

private val managerInitialization = Regex(
    """Sys\.WebForms\.PageRequestManager\._initialize\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]+)['"]\s*,\s*\[([^]]*)]\s*,\s*\[([^]]*)]\s*,\s*\[([^]]*)]""",
)
private val quotedValue = Regex("""['"]([^'"\r\n]*)['"]""")
private val deltaPrefix = Regex("""^\d+\|""")

internal fun webFormsAsyncPostBack(form: Element, eventTarget: String): WebFormsAsyncPostBack? {
    val doc = form.ownerDocument() ?: return null
    val init = doc.getElementsByTag("script").mapNotNull { managerInitialization.find(it.data()) }
        .singleOrNull { it.groupValues[2] == form.id() } ?: return null
    fun identifiers(group: Int) =
        quotedValue.findAll(init.groupValues[group]).map { it.groupValues[1] }.toList().chunked(2)
    val manager = init.groupValues[1]
    val panels = identifiers(3).filter { it.first().startsWith('t') || it.first().startsWith('f') }
    val target = doc.getElementById(eventTarget.replace('$', '_')) ?: form.getAllElements().firstOrNull { element ->
        sequenceOf(element.attr("href"), element.attr("onclick")).any {
            (webFormsAction(it) as? WebFormsAction.PostBack)?.target == eventTarget
        }
    }
    val ancestry = generateSequence(target) { it.parent() }.map(Element::id).filter(String::isNotBlank).toSet()
    fun List<String>.matches(uniqueId: String = first()): Boolean =
        uniqueId == eventTarget || getOrNull(1).orEmpty().ifEmpty { uniqueId.replace('$', '_') } in ancestry
    if (identifiers(5).any { it.matches() }) return null
    val panel = panels.firstOrNull { it.matches(it.first().drop(1)) }
    return when {
        panel != null -> WebFormsAsyncPostBack(manager, if (panel.first().startsWith('t')) panel.first().drop(1) else manager)
        identifiers(4).any { it.matches() } -> WebFormsAsyncPostBack(manager, manager)
        else -> null
    }
}

internal class WebFormsDelta(
    private val panels: Map<String, String>,
    private val hiddenFields: Map<String, String>,
    val scripts: List<String>,
    val redirect: String?,
    private val formAction: String?,
) {
    fun popupScripts(): List<String> = scripts + panels.values.flatMap { panel ->
        Jsoup.parseBodyFragment(panel).getElementsByTag("script").map(Element::data)
    }

    fun applyTo(original: Document, formSelector: String): String {
        val form = original.selectFirst(formSelector)
        if (formAction != null) form?.attr("action", formAction)
        for ((id, html) in panels) {
            val panel = original.getElementById(id) ?: original.getElementById(id.replace('$', '_'))
            if (panel != null) panel.html(html)
            else (form ?: original.body()).append(html)
        }
        if (form != null && "__VIEWSTATE" in hiddenFields) {
            form.getElementsByTag("input").filter {
                it.attr("type").equals("hidden", true) &&
                    it.attr("name").matches(Regex("""__VIEWSTATE(?:\d+|FIELDCOUNT|ENCRYPTED)""")) &&
                    it.attr("name") !in hiddenFields
            }.forEach(Element::remove)
        }
        if (form != null) for ((name, value) in hiddenFields) {
            val field = form.getElementsByTag("input").firstOrNull {
                it.attr("name") == name && it.attr("type").equals("hidden", ignoreCase = true)
            } ?: form.appendElement("input").attr("type", "hidden").attr("name", name)
            field.attr("value", value)
        }
        return original.outerHtml()
    }
}

internal fun parseWebFormsDelta(raw: String): WebFormsDelta? {
    val text = raw.trimStart('\uFEFF')
    if (!deltaPrefix.containsMatchIn(text)) return null
    var position = 0
    val panels = linkedMapOf<String, String>()
    val hiddenFields = linkedMapOf<String, String>()
    val scripts = mutableListOf<String>()
    var redirect: String? = null
    var formAction: String? = null

    fun readField(): String {
        val end = text.indexOf('|', position)
        if (end < 0) throw ProtocolException("Malformed WebForms delta.")
        return text.substring(position, end).also { position = end + 1 }
    }

    while (position < text.length) {
        val length = readField().toIntOrNull()?.takeIf { it >= 0 } ?: throw ProtocolException("Invalid WebForms delta length.")
        val type = readField()
        val id = readField()
        if (length >= text.length - position || text[position + length] != '|') {
            throw ProtocolException("Incomplete WebForms delta.")
        }
        val content = text.substring(position, position + length)
        position += length + 1
        when (type) {
            "updatePanel" -> panels[id] = content
            "hiddenField" -> hiddenFields[id] = content
            "scriptBlock", "scriptStartupBlock", "scriptDispose" -> scripts += content
            "pageRedirect" -> redirect = content
            "formAction" -> formAction = content
            "error" -> throw ProtocolException("WebForms returned an AJAX error.")
        }
    }
    return WebFormsDelta(panels, hiddenFields, scripts, redirect, formAction)
}
