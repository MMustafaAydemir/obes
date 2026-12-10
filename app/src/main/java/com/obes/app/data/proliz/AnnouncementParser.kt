package com.obes.app.data.proliz

import com.obes.app.data.remote.WebFormsAction
import com.obes.app.data.remote.hasSameOrigin
import com.obes.app.data.remote.webFormsAction
import com.obes.app.domain.academic.Announcement
import com.obes.app.domain.academic.AnnouncementLink
import com.obes.app.domain.profile.ObsAnnouncements
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

internal data class ListedAnnouncement(val value: Announcement, val action: WebFormsAction?)

internal data class ParsedAnnouncements(
    val items: List<ListedAnnouncement>,
    val recognized: Boolean,
    val tableCount: Int,
    val categoryLabels: List<String>,
)

internal data class AnnouncementText(val content: String, val links: List<AnnouncementLink>) {
    override fun toString() = "AnnouncementText(redacted)"
}

internal class AnnouncementParser(private val config: ObsAnnouncements) {
    private val locale = Locale.forLanguageTag("tr-TR")
    private val zone = ZoneId.of(config.zoneId)
    private val formats = config.datePatterns.map {
        DateTimeFormatter.ofPattern(it, locale).withResolverStyle(ResolverStyle.STRICT)
    }
    private val stableQueryKeys = config.stableDetailQueryKeys.map { it.lowercase(Locale.ROOT) }.toSet()
    private val privateQueryKeys = config.privateQueryKeys.map { it.lowercase(Locale.ROOT) }.toSet()
    private val emptyNotice = config.emptyNoticePattern?.let(::Regex)

    fun parse(html: String, base: HttpUrl, shell: Boolean = false, panelId: String? = null): ParsedAnnouncements {
        val doc = Jsoup.parse(html, base.toString())
        val listSelector = if (shell) config.selectors["shellList"] ?: selector("list") else selector("list")
        val panel = panelId?.let(doc::getElementById)
        if (panelId != null && panel == null) return ParsedAnnouncements(emptyList(), false, 0, emptyList())
        val root = panel ?: doc
        val lists = root.select(listSelector)
        val rows = lists.select(selector("row")).distinct()
        val items = rows.mapNotNull { row -> readRow(doc, row, base, listSelector) }
        val empty = config.selectors["empty"]?.let { lists.select(it).isNotEmpty() } == true ||
            rows.any(::isEmptyNotice)
        val labels = lists.select("caption,th,h1,h2,h3,h4").map { it.text() } +
            rows.filter(::isEmptyNotice).map { it.text() }
        return ParsedAnnouncements(coalesceAnnouncements(items), items.isNotEmpty() || empty, root.select("table").size, labels)
    }

    fun detail(html: String, base: HttpUrl): AnnouncementText? {
        val doc = Jsoup.parse(html, base.toString())
        return doc.select(selector("detail")).mapNotNull(::content)
            .distinct().singleOrNull()
    }

    private fun readRow(doc: Document, row: Element, base: HttpUrl, listSelector: String): ListedAnnouncement? {
        val container = row.parents().firstOrNull { it.`is`(listSelector) } ?: return null
        val parentRow = row.parents().takeWhile { it !== container }.any { it.`is`(selector("row")) }
        if (parentRow || config.selectors["empty"]?.let { row.`is`(it) || row.selectFirst(it) != null } == true) return null
        val titleNode = row.selectFirst(selector("title")) ?: return null
        val title = cleanField(titleNode.attr("data-title").ifBlank { titleNode.text() })?.let(::maskSessionUrls) ?: return null
        if (emptyNotice?.matches(title) == true) return null
        val dateNode = node(row, "date")
        val date = cleanField(dateNode?.text().orEmpty()) ?: cleanField(dateNode?.attr("datetime").orEmpty())
        val dateMillis = dateNode?.attr("datetime")?.takeIf(String::isNotBlank)?.let(::dateMillis)
            ?: date?.let(::dateMillis)
        val category = field(row, "category")
        val sender = field(row, "sender")
        val linkNodes = config.selectors["action"]?.let(row::select).orEmpty()
        val modal = linkNodes.asSequence().flatMap { node ->
            sequenceOf(node.attr("data-bs-target"), node.attr("data-target"), node.attr("href"))
        }.mapNotNull { it.takeIf { ref -> ref.startsWith('#') && ref.length > 1 } }.distinct().singleOrNull()
            ?.drop(1)?.let(doc::getElementById)
        val body = (node(row, "inline") ?: modal?.let { node(it, "inline") ?: it })?.let(::content)
        val action = if (body != null) null else linkNodes.firstNotNullOfOrNull { link ->
            config.actionAttributes.firstNotNullOfOrNull { attr ->
                when (val parsed = webFormsAction(link.attr(attr))) {
                    is WebFormsAction.Url -> base.resolve(parsed.reference)
                        ?.takeIf { it.isHttps && it.hasSameOrigin(base) && it.username.isEmpty() && it.password.isEmpty() }
                        ?.let { WebFormsAction.Url(it.toString()) }
                    else -> parsed
                }
            }
        }
        val stableId = config.itemIdAttributes.firstNotNullOfOrNull { cleanField(row.attr(it)) }
            ?: config.itemIdAttributes.firstNotNullOfOrNull { cleanField(titleNode.attr(it)) }
        val stableUrl = (action as? WebFormsAction.Url)?.reference?.toHttpUrlOrNull()?.let(::stableIdentity)
        val identityDate = dateMillis?.let {
            java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString()
        } ?: date?.lowercase(locale)
        val normalizedTitle = title.lowercase(locale)
        val matchKey = identityDate?.let { digest("$normalizedTitle\u0000$it") }
        val externalKey = when {
            stableId != null -> "id:" + digest(stableId)
            stableUrl != null -> "url:" + digest(stableUrl)
            else -> "fallback:" + (matchKey ?: digest("$normalizedTitle\u0000${sender.orEmpty()}\u0000${category.orEmpty()}"))
        }
        return ListedAnnouncement(Announcement(externalKey, title, date, dateMillis, sender, category,
            field(row, "summary"), body?.content, body?.links.orEmpty(), hasDetail = action != null, matchKey = matchKey), action)
    }

    private fun stableIdentity(url: HttpUrl): String? {
        val keys = url.queryParameterNames.filter { it.lowercase(Locale.ROOT) in stableQueryKeys }
        if (keys.isEmpty()) return null
        return url.newBuilder().query(null).fragment(null).apply {
            for (key in keys.sorted()) for (value in url.queryParameterValues(key)) addQueryParameter(key, value)
        }.build().toString()
    }

    private fun dateMillis(value: String): Long? {
        val text = cleanField(value) ?: return null
        val timestamp = runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
        if (timestamp != null) return timestamp
        for (format in formats) {
            try {
                val parsed = format.parseBest(text, LocalDateTime::from, LocalDate::from)
                val time = if (parsed is LocalDateTime) parsed else (parsed as LocalDate).atStartOfDay()
                return time.atZone(zone).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                // Try the next configured format.
            }
        }
        return null
    }

    private fun content(element: Element): AnnouncementText? {
        val safe = element.clone()
        safe.select("script,style,noscript,iframe,svg,template,input,button").remove()
        val links = safe.select("a[href]").mapNotNull { anchor ->
            safeLink(anchor.attr("href").trim(), cleanField(anchor.text()))
        }
        val buffer = StringBuilder()
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: org.jsoup.nodes.Node, depth: Int) {
                if (node is Element && (node.isBlock || node.normalName() == "br")) buffer.append('\n')
                if (node is TextNode) buffer.append(node.wholeText.replace(whitespace, " "))
            }

            override fun tail(node: org.jsoup.nodes.Node, depth: Int) {
                if (node is Element && node.isBlock) buffer.append('\n')
            }
        }, safe)
        val plain = buffer.lineSequence().mapNotNull(::cleanField).joinToString("\n")
        if (plain.isBlank()) return null
        val plainLinks = plainHttps.findAll(plain).mapNotNull { safeLink(it.value.trimEnd('.', ',', ';', ')'), null) }.toList()
        return AnnouncementText(maskSessionUrls(plain), (links + plainLinks).distinctBy(AnnouncementLink::url))
    }

    private fun safeLink(raw: String, label: String?): AnnouncementLink? {
        if (!raw.startsWith("https://", ignoreCase = true)) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        if (privateUrl(url)) return null
        return AnnouncementLink(label?.let(::maskSessionUrls) ?: url.toString(), url.toString())
    }

    private fun privateUrl(url: HttpUrl): Boolean = url.username.isNotBlank() || url.password.isNotBlank() ||
        url.queryParameterNames.any { it.lowercase(Locale.ROOT) in privateQueryKeys }

    private fun maskSessionUrls(text: String): String = webUrls.replace(text) { match ->
        if (match.value.toHttpUrlOrNull()?.let(::privateUrl) == true) "[bağlantı]" else match.value
    }

    private fun field(row: Element, name: String) = node(row, name)?.let {
        cleanField(it.attr("data-$name").ifBlank { it.text() })?.let(::maskSessionUrls)
    }

    private fun node(root: Element, name: String) = config.selectors[name]?.let(root::selectFirst)
    private fun selector(name: String) = config.selectors.getValue(name)

    private fun isEmptyNotice(row: Element) = cleanField(row.text())?.let { emptyNotice?.matches(it) } == true

    private companion object {
        val whitespace = Regex("[\\s\\p{Z}]+")
        val plainHttps = Regex("https://[^\\s<>\"]+", RegexOption.IGNORE_CASE)
        val webUrls = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)
        fun cleanField(text: String): String? = text.replace(whitespace, " ").trim().takeIf(String::isNotEmpty)
        fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

internal fun coalesceAnnouncements(items: List<ListedAnnouncement>): List<ListedAnnouncement> {
    val exact = items.groupBy { it.value.externalKey }.values.map { group -> group.reduce(::mergeAnnouncement) }
    val byMatch = exact.filter { it.value.matchKey != null }.groupBy { it.value.matchKey }
    val consumed = hashSetOf<String>()
    return exact.mapNotNull { current ->
        val key = current.value.externalKey
        if (!consumed.add(key)) return@mapNotNull null
        val matches = byMatch[current.value.matchKey].orEmpty()
        if (matches.size != 2 || matches.count { it.value.externalKey.startsWith("fallback:") } != 1 ||
            matches.mapNotNull { it.value.category }.distinct().size > 1) return@mapNotNull current
        val other = matches.single { it.value.externalKey != key }
        consumed.add(other.value.externalKey)
        if (key.startsWith("fallback:")) mergeAnnouncement(other, current) else mergeAnnouncement(current, other)
    }
}

private fun mergeAnnouncement(first: ListedAnnouncement, second: ListedAnnouncement): ListedAnnouncement {
    val left = first.value
    val right = second.value
    val content = left.content ?: right.content
    val action = if (content == null) first.action ?: second.action else null
    return ListedAnnouncement(left.copy(
        content = content,
        links = if (left.content != null) left.links else right.links,
        summary = left.summary ?: right.summary,
        sender = left.sender ?: right.sender,
        category = left.category ?: right.category,
        hasDetail = action != null,
    ), action)
}
