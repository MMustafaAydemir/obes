package com.obes.app.data.remote

import com.obes.app.BuildConfig
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.data.proliz.ProlizDocument
import com.obes.app.data.proliz.ProlizFormatException
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.profile.ObsMenuRoute
import com.obes.app.domain.profile.ObsPage
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import java.net.ProtocolException
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

class WebFormsPage internal constructor(
    val html: String,
    internal val url: HttpUrl,
    internal val definition: ObsPage,
    internal val responseStatus: Int = 200,
    internal val isDelta: Boolean = false,
)

internal sealed interface WebFormsAction {
    data class Url(val reference: String) : WebFormsAction {
        override fun toString() = "WebFormsAction.Url"
    }
    data class PostBack(val target: String, val argument: String) : WebFormsAction {
        override fun toString() = "WebFormsAction.PostBack"
    }
}

private val postBackTarget = Regex("""__doPostBack\s*\(\s*(?:'([^']+)'|"([^"]+)")\s*,\s*(?:'([^']*)'|"([^"]*)")\s*\)""")
private val detailPostBack = Regex(
    """(?:javascript:\s*)?(?:return\s+)?""" + postBackTarget.pattern + """\s*;?\s*(?:return\s+false\s*;?)?""",
    RegexOption.IGNORE_CASE,
)
private val detailPostBackOptions = Regex(
    """(?:javascript:\s*)?(?:return\s+)?WebForm_DoPostBackWithOptions\(\s*new\s+WebForm_PostBackOptions\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]*)['"]\s*,\s*(?:true|false)\s*,\s*['"][^'"]*['"]\s*,\s*['"]['"]\s*,\s*(?:true|false)\s*,\s*(?:true|false)\s*\)\s*\)\s*;?\s*(?:return\s+false\s*;?)?""",
    RegexOption.IGNORE_CASE,
)
private val detailPopup = Regex(
    """(?:javascript:\s*)?(?:return\s+)?(?:window\.)?open\(\s*(['"])([^'"\r\n]+)\1(?:\s*,\s*['"][^'"\r\n]*['"]){0,2}\s*\)\s*;?\s*(?:return\s+false\s*;?)?""",
    RegexOption.IGNORE_CASE,
)

internal fun webFormsAction(raw: String): WebFormsAction? {
    val reference = raw.trim()
    detailPostBack.matchEntire(reference)?.let { return it.postBack() }
    detailPostBackOptions.matchEntire(reference)?.let {
        return WebFormsAction.PostBack(it.groupValues[1], it.groupValues[2])
    }
    detailPopup.matchEntire(reference)?.let {
        return WebFormsAction.Url(it.groupValues[2])
    }
    if (reference.isEmpty() || reference.startsWith('#') ||
        reference.any { it.isWhitespace() || it in """()'"<>""" } ||
        (!reference.contains('/') && !reference.substringBefore('?').endsWith(".aspx", true) && !reference.startsWith('?'))
    ) return null
    return WebFormsAction.Url(reference)
}

private fun MatchResult.postBack() = WebFormsAction.PostBack(
    groups[1]?.value ?: groupValues[2], groups[3]?.value ?: groupValues[4],
)

class WebFormsPostBackClient internal constructor(
    private val profile: UniversityProfile,
    private val calls: Call.Factory,
    private val examSlot: AccountSlot? = null,
) {
    private val origin = profile.baseUrl.toHttpUrl()

    suspend fun open(key: String): WebFormsPage {
        val definition = profile.pages[key] ?: throw ProlizFormatException("Missing OBS page: $key")
        val direct = profile.pageUrl(key)?.toHttpUrl()
        val menu = definition.menu
        val result = when {
            direct == null -> resolveMenu(definition, checkNotNull(menu))
            menu == null -> openPage(direct, definition)
            else -> try {
                openPage(direct, definition)
            } catch (_: SessionExpiredException) {
                // Some inner pages redirect to login before the authenticated shell has been visited.
                resolveMenu(definition, menu)
            } catch (failure: ObsAccessException) {
                if (failure.code != SyncErrorCode.PARSE_FAILED && failure.trace?.status !in menuFallbackStatuses) {
                    throw failure
                }
                resolveMenu(definition, menu)
            }
        }
        return WebFormsPage(result.html, result.url, definition)
    }

    private suspend fun openPage(url: HttpUrl, definition: ObsPage): HtmlResponse {
        val result = get(url)
        if (!result.matches(definition)) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED, result.trace)
        }
        return result
    }

    suspend fun postBack(
        page: WebFormsPage,
        eventTarget: String,
        eventArgument: String = "",
        fieldOverrides: Map<String, String> = emptyMap(),
        usePageReferer: Boolean = false,
        useObservedAjax: Boolean = false,
    ): WebFormsPage {
        require(fieldOverrides.keys.none { it.startsWith("__") }) {
            "WebForms state fields come from the current page."
        }
        val markup = ProlizDocument(page.definition)
        val document = Jsoup.parse(page.html)
        val form = try {
            markup.required(document, "form")
        } catch (failure: ProlizFormatException) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(page.url), failure)
        }
        if (!form.attr("method").equals("POST", ignoreCase = true)) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(page.url))
        }
        val destination = page.url.resolveObsUrl(form.attr("action").ifBlank { page.url.toString() })
        val controls = form.select(markup.selector("fields"))
        val fields = if (examSlot != null || usePageReferer) statisticsFormFields(controls, page.url)
            else controls.flatMap(::controlValues)
        val overrides = fieldOverrides + mapOf(
            "__EVENTTARGET" to eventTarget,
            "__EVENTARGUMENT" to eventArgument,
        )
        val popupPaths = page.definition.examStatistics?.popupPaths.orEmpty()
        val async = if (useObservedAjax || page.definition.examStatistics != null) webFormsAsyncPostBack(form, eventTarget) else null
        val asyncFields = if (async == null) emptyMap() else
            mapOf(async.manager to "${async.panel}|$eventTarget", "__ASYNCPOST" to "true")
        val request = Request.Builder().url(destination).post(webFormsBody(fields, overrides + asyncFields))
        if (usePageReferer || async != null || examSlot != null) request.header("Referer", page.url.toString())
        if (async != null) request.header("X-MicrosoftAjax", "Delta=true")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "*/*")

        val result = exchange(request.build(), documentNavigation = usePageReferer, detailRequest = usePageReferer)
        val delta = try {
            parseWebFormsDelta(result.html)
        } catch (failure: ProtocolException) {
            throw ObsAccessException(SyncErrorCode.NETWORK_PROTOCOL, result.trace, failure)
        }
        val redirect = delta?.redirect?.let(result.url::resolveObsUrl)
        if (redirect != null) {
            if (redirect.encodedPath.equals(profile.loginUrl.toHttpUrl().encodedPath, ignoreCase = true)) {
                throw SessionExpiredException(result.trace.copy(redirect = redirect))
            }
            if (usePageReferer && popupPaths.isNotEmpty() && popupPaths.none { it.equals(redirect.encodedPath, true) }) {
                throw ObsAccessException(SyncErrorCode.NETWORK_PROTOCOL, result.trace)
            }
            if (usePageReferer) reportDetailResponse(result.code, true, true)
            return openDocument(page.definition, result.url, redirect, detailRequest = usePageReferer)
        }
        val html = delta?.applyTo(document, markup.selector("form")) ?: result.html
        val resultDocument = Jsoup.parse(html)
        if (isObsLoginDocument(profile, resultDocument)) throw SessionExpiredException(result.trace)
        if (usePageReferer && popupPaths.isNotEmpty()) {
            val scripts = delta?.popupScripts() ?: resultDocument.getElementsByTag("script").map(Element::data)
            val popup = popupUrl(result.url, resultDocument, scripts, page.definition)
            if (popup != null) {
                reportDetailResponse(result.code, delta != null, true, resultDocument.select("table").size)
                return openDocument(page.definition, result.url, popup)
            }
        }
        return WebFormsPage(html, result.url, page.definition, result.code, delta != null)
    }

    internal suspend fun openDetail(page: WebFormsPage, action: WebFormsAction): WebFormsPage = when (action) {
        is WebFormsAction.PostBack -> postBack(page, action.target, action.argument, usePageReferer = true)
        is WebFormsAction.Url -> openDocument(page.definition, page.url, page.url.resolveObsUrl(action.reference))
    }

    internal suspend fun openAnnouncementPage(definition: ObsPage, reference: String, parent: WebFormsPage? = null): WebFormsPage {
        val base = parent?.url ?: origin
        val target = base.resolveObsUrl(reference)
        val request = Request.Builder().url(target)
        parent?.let { request.header("Referer", base.toString()) }
        val result = exchange(request.build(), documentNavigation = true)
        if (isObsLoginDocument(profile, Jsoup.parse(result.html))) throw SessionExpiredException(result.trace)
        return WebFormsPage(result.html, result.url, definition, result.code)
    }

    internal suspend fun followAnnouncement(page: WebFormsPage, action: WebFormsAction): WebFormsPage = when (action) {
        is WebFormsAction.Url -> openAnnouncementPage(page.definition, action.reference, page)
        is WebFormsAction.PostBack -> postBack(page, action.target, action.argument, usePageReferer = true, useObservedAjax = true)
    }

    private suspend fun openDocument(
        definition: ObsPage, referer: HttpUrl, target: HttpUrl, detailRequest: Boolean = true,
    ): WebFormsPage {
        val allowed = definition.examStatistics?.popupPaths.orEmpty().takeIf { paths ->
            paths.any { it.equals(target.encodedPath, true) }
        }.orEmpty()
        var next = target
        var previous = referer
        val visited = mutableSetOf(referer, target)
        repeat(5) {
            val result = exchange(Request.Builder().url(next).header("Referer", previous.toString()).build(),
                documentNavigation = true, allowedRedirectPaths = allowed, detailRequest = detailRequest)
            val document = Jsoup.parse(result.html)
            if (isObsLoginDocument(profile, document)) throw SessionExpiredException(result.trace)
            visited.add(result.url)
            val popup = popupUrl(result.url, document, document.getElementsByTag("script").map(Element::data), definition)
            if (popup == null || !visited.add(popup)) return WebFormsPage(result.html, result.url, definition, result.code)
            if (detailRequest) reportDetailResponse(result.code, false, true, document.select("table").size)
            previous = result.url
            next = popup
        }
        throw ObsAccessException(SyncErrorCode.NETWORK_PROTOCOL, ObsRequestTrace(next))
    }

    private fun popupUrl(base: HttpUrl, document: Document, scripts: List<String>, definition: ObsPage): HttpUrl? {
        val config = definition.examStatistics ?: return null
        val frames = config.detailIframeSelector?.let(document::select).orEmpty().asSequence().map { it.attr("src") }
        val references = scripts.asSequence().flatMap { script ->
            quotedPage.findAll(script).map { match ->
                match.groupValues[1].replace("\\/", "/").replace("\\u0026", "&", ignoreCase = true)
                    .replace("\\x26", "&", ignoreCase = true).replace("&amp;", "&")
            }
        } + frames
        return references.mapNotNull(base::resolve).filter { target ->
            target.scheme == "https" && target.hasSameOrigin(origin) &&
                target.username.isEmpty() && target.password.isEmpty() &&
                target != base && config.popupPaths.any { it.equals(target.encodedPath, ignoreCase = true) }
        }.distinct().singleOrNull()
    }

    internal fun reportDetailResponse(
        status: Int, delta: Boolean, popup: Boolean, tables: Int = 0, parsedExams: Int = 0,
    ) {
        if (!BuildConfig.DEBUG) return
        val slot = examSlot ?: return
        reportExamStatistics("EXAM_AVG_RESP slot=${slot.name} httpCode=$status isDelta=$delta hasPopupUrl=$popup " +
            "tableCount=$tables matchedTable=${tables > 0 && parsedExams > 0} parsedExams=$parsedExams")
    }

    internal fun reportUnparsedDetail(detail: WebFormsPage) {
        if (BuildConfig.DEBUG && examSlot != null) reportExamResponseShape(examSlot, detail.html)
    }

    internal suspend fun openTranscript(): ByteArray {
        val definition = profile.pages["transcript"] ?: throw ObsAccessException(SyncErrorCode.PARSE_FAILED)
        val menu = definition.menu ?: throw ObsAccessException(SyncErrorCode.PARSE_FAILED)
        val page = resolveMenu(definition, menu, readPdf = true)
        return page.pdf ?: throw ObsAccessException(SyncErrorCode.PARSE_FAILED, page.trace)
    }

    private suspend fun resolveMenu(definition: ObsPage, menu: ObsMenuRoute, readPdf: Boolean = false): HtmlResponse {
        val url = profile.resolvePath(menu.shellPath).toHttpUrl()
        val shell = get(url)
        val document = Jsoup.parse(shell.html)
        if (definition.hasContentSignature && shell.matches(definition, document)) return shell
        val attributes = (listOf(menu.linkAttribute) + menu.linkAttributes).distinct()
        val targets = document.select(menu.linkSelector).flatMap { item ->
            attributes.mapNotNull { menuTarget(item.attr(it)) }
        }
        val destination = targets.firstOrNull { it is MenuTarget.Url } ?: targets.firstOrNull()
            ?: throw menuFailure(shell)

        var page = when (destination) {
            is MenuTarget.Url -> get(resolveMenuUrl(shell, destination.reference), readPdf)
            is MenuTarget.PostBack -> {
                if (menu.formSelectors.isEmpty()) {
                    throw menuFailure(shell)
                }
                val form = ObsPage(path = menu.shellPath, selectors = menu.formSelectors)
                val result = postBack(WebFormsPage(shell.html, shell.url, form), destination.target, destination.argument)
                HtmlResponse(200, null, result.url, result.html)
            }
        }

        val visited = hashSetOf(page.url)
        repeat(4) { hop ->
            if (page.pdf != null) return page
            val content = Jsoup.parse(page.html)
            if (!readPdf && (definition.hasContentSignature || menu.iframeSelector == null || hop > 0) &&
                page.matches(definition, content)
            ) return page
            val frame = menu.iframeSelector?.let(content::select)?.firstNotNullOfOrNull { element ->
                sequenceOf(element.attr("src"), element.attr("data-src"))
                    .map(String::trim).firstOrNull { it.isNotEmpty() && !it.equals("about:blank", true) }
            }
            val reference = frame ?: content.wrapperRedirect() ?: throw menuFailure(page)
            val next = resolveMenuUrl(page, reference)
            if (hop == 3 || !visited.add(next)) throw menuFailure(page, next)
            page = get(next, readPdf)
        }
        error("Unreachable OBS wrapper limit.")
    }

    private val ObsPage.hasContentSignature: Boolean get() = "contentSignature" in selectors

    private fun HtmlResponse.matches(definition: ObsPage, document: Document = Jsoup.parse(html)): Boolean =
        definition.selectors["contentSignature"]?.let { document.selectFirst(it) != null } ?: true

    private fun resolveMenuUrl(page: HtmlResponse, reference: String): HttpUrl = try {
        page.url.resolveObsUrl(reference)
    } catch (failure: IOException) {
        if (failure is ObsAccessException) throw failure
        throw menuFailure(page, page.url.resolve(reference), failure)
    }

    private fun menuFailure(
        page: HtmlResponse,
        redirect: HttpUrl? = null,
        cause: IOException? = null,
    ) = ObsAccessException(SyncErrorCode.MENU_RESOLVE_FAILED, page.trace.copy(redirect = redirect), cause)

    private fun Document.wrapperRedirect(): String? {
        val refresh = select("meta[http-equiv=refresh][content]").firstNotNullOfOrNull {
            refreshTarget.matchEntire(it.attr("content").trim())?.groupValues?.get(1)?.trim(' ', '\'', '"')
        }
        return refresh ?: select("script:not([src])").mapNotNull {
            wrapperLocation.matchEntire(it.data().trim())?.groupValues?.get(2)
        }.distinct().singleOrNull()
    }

    private fun menuTarget(value: String): MenuTarget? {
        val reference = value.trim()
        if (reference.isEmpty() || reference.startsWith('#')) return null
        if (!reference.startsWith("javascript:", ignoreCase = true) && !reference.contains('(')) {
            return MenuTarget.Url(reference)
        }
        postBackTarget.find(reference)?.let {
            val action = it.postBack()
            return MenuTarget.PostBack(action.target, action.argument)
        }
        val url = quotedPage.find(reference)?.groupValues?.get(1) ?: return null
        return MenuTarget.Url(url)
    }

    private suspend fun get(url: HttpUrl, readPdf: Boolean = false) =
        exchange(Request.Builder().url(url).build(), readPdf = readPdf)

    private fun controlValues(field: Element): List<Pair<String, String>> {
        val name = field.attr("name")
        if (name.isBlank() || field.hasAttr("disabled")) return emptyList()
        return when {
            field.normalName() == "input" && field.attr("type").equals("hidden", ignoreCase = true) ->
                listOf(name to field.attr("value"))
            field.normalName() == "select" -> {
                val options = field.getElementsByTag("option")
                    .filterNot { it.hasAttr("disabled") || it.parent()?.hasAttr("disabled") == true }
                val selected = options.filter { it.hasAttr("selected") }
                val values = if (field.hasAttr("multiple")) selected
                else listOfNotNull(selected.firstOrNull() ?: options.firstOrNull())
                values.map { name to if (it.hasAttr("value")) it.attr("value") else it.text() }
            }
            else -> emptyList()
        }
    }

    private fun statisticsFormFields(controls: List<Element>, url: HttpUrl): List<Pair<String, String>> {
        val eventFields = setOf("__EVENTTARGET", "__EVENTARGUMENT", "__ASYNCPOST")
        val hidden = controls.filter { it.normalName() == "input" }.flatMap(::controlValues)
            .filterNot { it.first in eventFields }
        val deduplicated = hidden.groupBy({ it.first }, { it.second }).map { (name, values) ->
            val candidates = values.filter(String::isNotBlank).distinct()
            if (candidates.size > 1) throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(url))
            name to candidates.singleOrNull().orEmpty()
        }
        val state = deduplicated.toMap()
        if (state["__VIEWSTATE"].isNullOrBlank() || state["__EVENTVALIDATION"]?.isBlank() == true) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(url))
        }
        return deduplicated + controls.filter { it.normalName() == "select" }.flatMap(::controlValues)
            .filterNot { it.first in state || it.first in eventFields }
    }

    private suspend fun exchange(
        initial: Request, documentNavigation: Boolean = false, allowedRedirectPaths: Set<String> = emptySet(),
        detailRequest: Boolean = false, readPdf: Boolean = false,
    ): HtmlResponse {
        var request = initial
        repeat(6) {
            if (!origin.hasSameOrigin(request.url)) throw IOException("Invalid OBS destination.")
            val diagnosticSlot = examSlot.takeIf { BuildConfig.DEBUG }
            val started = diagnosticSlot?.let { System.nanoTime() }
            if (diagnosticSlot != null) reportExamStatistics(examRequestLine(profile, diagnosticSlot, request, detailRequest))
            val response = try {
                fetch(request, readPdf)
            } catch (failure: IOException) {
                if (diagnosticSlot != null && started != null) {
                    reportExamStatistics(examFailureLine(diagnosticSlot, failure, (System.nanoTime() - started) / 1_000_000))
                }
                if (failure is ObsAccessException || failure is SessionExpiredException) throw failure
                throw ObsAccessException(classifySyncError(failure), ObsRequestTrace(request.url), failure)
            }
            if (response.code in 200..299) return response
            val location = response.location
            if (response.code !in setOf(301, 302, 303, 307, 308) || location.isNullOrBlank()) {
                throw ObsAccessException(SyncErrorCode.http(response.code), response.trace)
            }
            val target = try {
                response.url.resolveObsUrl(location)
            } catch (failure: IOException) {
                val code = (failure as? ObsAccessException)?.code ?: SyncErrorCode.http(response.code)
                throw ObsAccessException(code, response.trace, failure)
            }
            if (target.encodedPath.equals(profile.loginUrl.toHttpUrl().encodedPath, ignoreCase = true)) {
                throw SessionExpiredException(response.trace)
            }
            if (detailRequest) reportDetailResponse(response.code, false, true)
            if (allowedRedirectPaths.isNotEmpty() && allowedRedirectPaths.none { it.equals(target.encodedPath, true) }) {
                throw ObsAccessException(SyncErrorCode.NETWORK_PROTOCOL, response.trace)
            }
            request = request.newBuilder().url(target).apply {
                if (response.code in setOf(301, 302, 303)) {
                    get()
                    if (request.header("X-MicrosoftAjax") != null) {
                        removeHeader("X-MicrosoftAjax")
                        removeHeader("X-Requested-With")
                        removeHeader("Accept")
                    }
                }
                if (documentNavigation) header("Referer", response.url.toString())
            }.build()
        }
        throw ObsAccessException(SyncErrorCode.NETWORK_IO, ObsRequestTrace(initial.url, request.url))
    }

    private suspend fun fetch(request: Request, readPdf: Boolean): HtmlResponse = calls.readResponse(request) {
        val body = it.body?.takeIf { _ -> it.isSuccessful }
        val pdf = if (readPdf && body != null && body.source().rangeEquals(0, pdfHeader)) {
            if (body.source().request(maxTranscriptBytes + 1)) {
                throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(it.request.url, status = it.code))
            }
            body.bytes()
        } else null
        HtmlResponse(
            code = it.code,
            location = it.header("Location"),
            url = it.request.url,
            html = if (pdf == null) body?.string().orEmpty() else "",
            pdf = pdf,
        )
    }

    private class HtmlResponse(
        val code: Int,
        val location: String?,
        val url: HttpUrl,
        val html: String,
        val pdf: ByteArray? = null,
    ) {
        val trace: ObsRequestTrace
            get() = ObsRequestTrace(url, location?.let(url::resolve), code)
    }

    private sealed interface MenuTarget {
        data class Url(val reference: String) : MenuTarget
        data class PostBack(val target: String, val argument: String) : MenuTarget
    }

    private companion object {
        val pdfHeader = okio.ByteString.of(0x25, 0x50, 0x44, 0x46, 0x2d)
        const val maxTranscriptBytes = 4L * 1024 * 1024
        val refreshTarget = Regex("""(?:0|1)\s*;\s*url\s*=\s*(.+)""", RegexOption.IGNORE_CASE)
        val wrapperLocation = Regex("""(?:window\.)?location(?:\.href)?\s*=\s*(['"])([^'"\r\n]+)\1\s*;?""")
        val menuFallbackStatuses = setOf(400, 401, 403, 404, 405, 409, 500)
        val quotedPage = Regex("""['"]([^'"\s]+\.aspx(?:\?[^'"]*)?)['"]""", RegexOption.IGNORE_CASE)
    }
}
