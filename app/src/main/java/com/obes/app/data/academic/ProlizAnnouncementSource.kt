package com.obes.app.data.academic

import com.obes.app.data.proliz.AnnouncementParser
import com.obes.app.data.proliz.AnnouncementText
import com.obes.app.data.proliz.ListedAnnouncement
import com.obes.app.data.proliz.coalesceAnnouncements
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.ObsRequestTrace
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.WebFormsAction
import com.obes.app.data.remote.WebFormsPage
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.remote.reportAnnouncementDiagnostic
import com.obes.app.data.remote.webFormsAction
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.Announcement
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.profile.ObsAnnouncements
import com.obes.app.domain.profile.ObsPage
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Selector

internal interface AnnouncementSource {
    suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile): List<Announcement>
    suspend fun detail(account: StudyAccount.Real, profile: UniversityProfile, announcement: Announcement): AnnouncementText
}

internal class ProlizAnnouncementSource(
    private val client: (UniversityProfile, String) -> WebFormsPostBackClient,
    private val report: (AnnouncementDiagnostic) -> Unit = {},
) : AnnouncementSource {
    @Inject constructor(clients: ObsClientFactory) : this(clients::createAnnouncements, ::reportAnnouncementDiagnostic)

    override suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile): List<Announcement> =
        read(account, profile) { session ->
            val items = session.pages().map { it.item.value }
            report(AnnouncementDiagnostic.Parsed(account.slot, items.size, items.count(Announcement::hasDetail)))
            items
        }

    override suspend fun detail(
        account: StudyAccount.Real, profile: UniversityProfile, announcement: Announcement,
    ): AnnouncementText = read(account, profile) { session ->
        val entries = session.pages()
        val selected = entries.firstOrNull { it.item.value.externalKey == announcement.externalKey }
            ?: entries.singleOrNull {
                announcement.matchKey != null && it.item.value.matchKey == announcement.matchKey &&
                    (announcement.externalKey.startsWith("fallback:") || it.item.value.externalKey.startsWith("fallback:"))
            }
            ?: throw ObsAccessException(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
        selected.item.value.content?.let { return@read AnnouncementText(it, selected.item.value.links) }
        val action = selected.item.action ?: throw ObsAccessException(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
        val page = session.follow(selected.page, action)
        session.parser.parse(page.html, page.url).items.firstOrNull {
            it.value.externalKey == selected.item.value.externalKey
        }?.value?.let { item -> item.content?.let { return@read AnnouncementText(it, item.links) } }
        session.parser.detail(page.html, page.url)
            ?: throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(page.url, status = page.responseStatus))
    }

    private suspend fun <T> read(
        account: StudyAccount.Real, profile: UniversityProfile, block: suspend (FeedSession) -> T,
    ): T = withContext(Dispatchers.IO) {
        val config = profile.announcements ?: throw ObsAccessException(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND)
        try {
            block(FeedSession(client(profile, account.localId), config, account.slot))
        } catch (_: Selector.SelectorParseException) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED)
        }
    }

    private inner class FeedSession(
        private val client: WebFormsPostBackClient,
        private val config: ObsAnnouncements,
        private val slot: AccountSlot,
    ) {
        val parser = AnnouncementParser(config)
        private val definition = ObsPage(path = config.shellPath, selectors = config.selectors)

        private val categories = config.categoryLabels.mapKeys { (key, _) ->
            AnnouncementCategory.valueOf(key.uppercase(Locale.ROOT))
        }.mapValues { (_, pattern) -> Regex(pattern) }

        private val menuFunctions = config.menuUrlFunctions.takeIf { it.isNotEmpty() }?.let { functions ->
            val names = functions.joinToString("|", transform = Regex::escape)
            Regex("""(?:^|[;\s])(?:$names)\s*\(([^()]*)\)""")
        }

        private fun category(label: String): AnnouncementCategory? =
            categories.entries.singleOrNull { (_, pattern) -> pattern.containsMatchIn(label) }?.key

        private fun category(node: Element): AnnouncementCategory? =
            sequenceOf(node.text(), node.attr("title"), node.attr("aria-label")).firstNotNullOfOrNull(::category)

        private fun menuAction(raw: String): WebFormsAction? {
            webFormsAction(raw)?.let { return it }
            val arguments = menuFunctions?.find(raw.removePrefix("javascript:"))?.groupValues?.get(1) ?: return null
            val urls = Regex("""['"]([^'"]+\.aspx(?:\?[^'"]*)?)['"]""", RegexOption.IGNORE_CASE)
                .findAll(arguments).map { it.groupValues[1] }.distinct().toList()
            return urls.singleOrNull()?.let { WebFormsAction.Url(it) }
        }

        suspend fun pages(): List<LocatedAnnouncement> {
            val shell = client.openAnnouncementPage(definition, config.shellPath)
            val visited = hashSetOf<Pair<String, AnnouncementCategory?>>()
            val attempted = hashSetOf<AnnouncementCategory>()
            val confirmed = hashSetOf<AnnouncementCategory>()
            val errors = hashSetOf<AnnouncementCategory>()
            val counts = mutableMapOf<AnnouncementCategory, MutableSet<String>>()
            val result = mutableListOf<LocatedAnnouncement>()
            var recognized = false
            var routed = 0
            var firstFailure: IOException? = null
            var missed = AnnouncementDiagnostic.NotFound(slot, shell.responseStatus, 0)

            fun collect(page: WebFormsPage, source: AnnouncementRoute, hint: AnnouncementCategory?, panelId: String?) {
                val parsed = parser.parse(page.html, page.url, source == AnnouncementRoute.SHELL && panelId == null, panelId)
                val scope = if (source == AnnouncementRoute.SHELL) config.selectors["shellList"] else config.selectors["list"]
                if (!parsed.recognized || parsed.items.any { it.value.content == null && it.action == null }) {
                    report(AnnouncementDiagnostic.Layout(slot, page.html, scope, config.selectors.getValue("row")))
                }
                if (!parsed.recognized) {
                    missed = AnnouncementDiagnostic.NotFound(slot, page.responseStatus, parsed.tableCount)
                    return
                }
                val labels = parsed.categoryLabels.mapNotNull(::category).toSet()
                val inferred = labels.singleOrNull() ?: hint.takeIf { labels.isEmpty() }
                confirmed += labels
                inferred?.let(confirmed::add)
                parsed.items.forEach { item ->
                    val sourceCategory = item.value.category?.let(::category) ?: inferred
                    if (sourceCategory != null) {
                        confirmed += sourceCategory
                        counts.getOrPut(sourceCategory, ::hashSetOf).add(item.value.externalKey)
                    }
                    val tagged = if (item.value.category == null && sourceCategory != null) {
                        item.copy(value = item.value.copy(category = sourceCategory.label))
                    } else item
                    result += LocatedAnnouncement(tagged, page)
                }
                report(AnnouncementDiagnostic.Resolved(slot, source))
                recognized = true
            }

            data class Location(
                val page: WebFormsPage, val source: AnnouncementRoute, val hint: AnnouncementCategory?, val depth: Int,
            )
            val queue = ArrayDeque<Location>()
            queue.add(Location(shell, AnnouncementRoute.SHELL, null, 0))

            suspend fun open(location: Location, action: WebFormsAction, source: AnnouncementRoute, hint: AnnouncementCategory?) {
                hint?.let(attempted::add)
                val dedupKey = when (action) {
                    is WebFormsAction.Url -> location.page.url.resolve(action.reference)?.toString() ?: return
                    is WebFormsAction.PostBack -> "${location.page.url}||${action.target}||${action.argument}"
                }
                if (routed >= 12 || !visited.add(dedupKey to hint)) return
                try {
                    routed++
                    val page = client.followAnnouncement(location.page, action)
                    queue.add(Location(page, source, hint, location.depth + 1))
                } catch (failure: SessionExpiredException) {
                    throw failure
                } catch (failure: IOException) {
                    if ((failure as? ObsAccessException)?.code == SyncErrorCode.COOKIE_MISSING) throw failure
                    hint?.let(errors::add)
                    if (firstFailure == null) firstFailure = failure
                }
            }

            suspend fun walk() {
                while (queue.isNotEmpty()) {
                    val location = queue.removeFirst()
                    val page = location.page
                    val doc = Jsoup.parse(page.html)
                    collect(page, location.source, location.hint, null)
                    if (location.depth >= 3) continue
                    val controls = doc.select(config.menuSelector).sortedBy { category(it)?.priority ?: 3 }.take(10)
                    for (link in controls) {
                        val label = category(link)
                        if (label == null && location.depth > 0) continue
                        val hint = label ?: location.hint
                        val attrs = config.menuAttributes.map(link::attr)
                        val action = attrs.firstNotNullOfOrNull(::menuAction)
                        if (action != null) {
                            open(location, action, AnnouncementRoute.MENU, hint)
                        } else {
                            val fragment = (attrs + listOf(link.attr("data-bs-target"), link.attr("data-target")))
                                .firstOrNull { it.startsWith('#') && it.length > 1 }
                            if (fragment != null) {
                                hint?.let(attempted::add)
                                collect(page, AnnouncementRoute.MENU, hint, fragment.removePrefix("#"))
                            } else if (hint != null) attempted.add(hint)
                        }
                    }
                    for (frame in doc.select(config.frameSelector)) {
                        val reference = frameReference(frame) ?: continue
                        open(location, WebFormsAction.Url(reference), AnnouncementRoute.SHELL, category(frame) ?: location.hint)
                    }
                }
            }

            walk()
            if (!recognized) {
                val location = Location(shell, AnnouncementRoute.SHELL, null, 0)
                for (path in config.candidatePaths) open(location, WebFormsAction.Url(path), AnnouncementRoute.FALLBACK, null)
                walk()
            }
            for (key in categories.keys) {
                val count = counts[key]?.size ?: 0
                val status = when {
                    count > 0 -> CategoryStatus.FOUND
                    key in confirmed -> CategoryStatus.EMPTY
                    key in errors -> CategoryStatus.ERROR
                    key in attempted -> CategoryStatus.UNRECOGNIZED
                    else -> CategoryStatus.NOT_OFFERED
                }
                report(AnnouncementDiagnostic.CategoryChecked(slot, key, status, count))
            }
            if (!recognized) {
                report(missed)
                throw firstFailure ?: ObsAccessException(SyncErrorCode.ANNOUNCEMENTS_NOT_FOUND,
                    ObsRequestTrace(shell.url, status = missed.status))
            }
            val merged = coalesceAnnouncements(result.map(LocatedAnnouncement::item))
            return merged.map { item ->
                val page = if (item.action != null) {
                    result.first { it.item.action == item.action &&
                        (it.item.value.externalKey == item.value.externalKey || it.item.value.matchKey == item.value.matchKey) }.page
                } else {
                    result.first { it.item.value.externalKey == item.value.externalKey }.page
                }
                LocatedAnnouncement(item, page)
            }
        }

        private fun frameReference(frame: Element) =
            sequenceOf(frame.attr("src"), frame.attr("data-src")).firstOrNull { it.isNotBlank() && it != "about:blank" }

        suspend fun follow(origin: WebFormsPage, action: WebFormsAction): WebFormsPage {
            var page = client.followAnnouncement(origin, action)
            val visited = hashSetOf(page.url)
            repeat(4) {
                if (parser.detail(page.html, page.url) != null) return page
                val next = frameTargets(Jsoup.parse(page.html)).singleOrNull() ?: return page
                val candidate = client.openAnnouncementPage(definition, next, page)
                if (!visited.add(candidate.url)) return page
                page = candidate
            }
            return page
        }

        private fun frameTargets(doc: org.jsoup.nodes.Document): List<String> =
            doc.select(config.frameSelector).mapNotNull { frame ->
                frameReference(frame)
            }.distinct()
    }

    private data class LocatedAnnouncement(val item: ListedAnnouncement, val page: WebFormsPage)
}

internal enum class AnnouncementCategory(val label: String, val priority: Int) {
    GENERAL("Genel Duyurular", 2), FACULTY("Fakülte Duyuruları", 1), DEPARTMENT("Bölüm Duyuruları", 0),
}

internal enum class CategoryStatus { FOUND, EMPTY, ERROR, UNRECOGNIZED, NOT_OFFERED }

internal enum class AnnouncementRoute { MENU, FALLBACK, SHELL }

internal sealed interface AnnouncementDiagnostic {
    val slot: AccountSlot
    data class Start(override val slot: AccountSlot) : AnnouncementDiagnostic
    data class Resolved(override val slot: AccountSlot, val source: AnnouncementRoute) : AnnouncementDiagnostic
    data class Parsed(override val slot: AccountSlot, val count: Int, val withDetailTrigger: Int) : AnnouncementDiagnostic
    data class CategoryChecked(override val slot: AccountSlot, val category: AnnouncementCategory, val status: CategoryStatus, val count: Int) : AnnouncementDiagnostic
    data class DetailFetched(override val slot: AccountSlot) : AnnouncementDiagnostic
    data class NotFound(override val slot: AccountSlot, val status: Int, val tableCount: Int) : AnnouncementDiagnostic
    data class Failed(override val slot: AccountSlot, val code: SyncErrorCode) : AnnouncementDiagnostic

    class Layout(override val slot: AccountSlot, val html: String, val scopeSelector: String?, val rowSelector: String) : AnnouncementDiagnostic {
        override fun toString() = "AnnouncementDiagnostic.Layout(redacted)"
    }
}
